package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.function.IntPredicate;

import am.ik.wasm.WasmCodeModel.Body;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * Language-independent inlining of a defined function that the whole module calls from
 * exactly ONE place: the callee's body is moved to that call site and the callee is left
 * unreferenced, so {@link WasmTreeShaker} -- which this pass must run in front of --
 * deletes its code entry, its function-section entry and any type only it named. Nothing
 * is renumbered here, so a claim made in the module's own indices (an
 * {@link WasmTreeShaker.OwnedDataSegment}, a size-dump name map) still reads correctly
 * afterwards.
 * <p>
 * <strong>The move alone is a LOSS.</strong> Handing the arguments over through fresh
 * locals costs a {@code local.set}/{@code local.get} pair the caller never had, plus a
 * second byte on every local index past 127 -- which is how {@code wasm-opt --inlining}
 * makes a large module bigger. The pass is therefore the move PLUS its arithmetic:
 * <ul>
 * <li><strong>Stack hand-over.</strong> A callee that reads each parameter exactly once,
 * in order, as the first instructions of its body -- every forwarder and every thin
 * wrapper -- needs no locals at all: the arguments are already on the stack in that
 * order, so those leading {@code local.get}s are simply dropped.</li>
 * <li><strong>Argument substitution.</strong> When the instructions that push the
 * arguments are re-materializable ({@code local.get} of a local the moved body never
 * writes, or a constant), each parameter read becomes that instruction again and the push
 * is deleted -- no local, no {@code local.set}. Chosen per parameter, by byte count
 * against the local it replaces.</li>
 * <li><strong>A measured decision.</strong> Whatever the modes produce, the rewritten
 * caller is encoded and compared against the caller plus the callee it would replace; an
 * inline that does not come out strictly smaller is abandoned. So the pass cannot grow
 * the code or function section of any module, whatever its local numbering does.</li>
 * </ul>
 * Two things that per-pair arithmetic cannot see, and both made the first version of this
 * pass a net LOSS on {@code zlib}: a body {@link WasmBodyFolder} was going to reclaim
 * anyway (a byte-identical twin exists, so moving it removes nothing and leaves the
 * caller carrying the bytes for good) is declined outright, and the body that IS moved is
 * capped at {@link #MAX_MOVED_BODY} because relocating bytes costs the artifact's
 * compressor the repetition it lives on. Both are measured, in
 * {@code .kb/optimize-dead-code-elimination.md}, "The single-call-site move".
 * <p>
 * Out of scope: a callee that is exported, named by the start section, pinned by the
 * caller, recursive or its own caller; and one its place would change -- a tail call to
 * it out of a {@code try_table} of the caller, or a tail call out of one of its own where
 * the site is no tail call, either of which leaves the handler the moved code would run
 * under, and a local it reads before writing it, at a site in a loop: that local is the
 * type's default at every entry of the function, not at every pass of the loop. A callee
 * reached through {@code ref.func} would be too -- {@link WasmCodeModel} refuses to
 * decode one, which takes the whole module out.
 * <p>
 * Chains are handled bottom-up: the candidate set is computed ONCE, from the untouched
 * module, and ordered so that a callee is filled in before it is itself moved. The stale
 * bodies left behind may still name functions the live module no longer calls; that costs
 * nothing, because the shaker counts reachability from the roots rather than call sites.
 */
public final class WasmInliner {

	private WasmInliner() {
	}

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_TABLE = 4;

	private static final int SEC_START = 8;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int OP_LOCAL_GET = 0x20;

	private static final int OP_LOCAL_SET = 0x21;

	private static final int OP_LOCAL_TEE = 0x22;

	private static final int OP_BLOCK = 0x02;

	private static final int OP_LOOP = 0x03;

	private static final int OP_IF = 0x04;

	private static final int OP_ELSE = 0x05;

	private static final int OP_END = 0x0B;

	private static final int OP_BR = 0x0C;

	private static final int OP_BR_IF = 0x0D;

	private static final int OP_BR_TABLE = 0x0E;

	private static final int OP_RETURN = 0x0F;

	private static final int OP_CALL = 0x10;

	private static final int OP_RETURN_CALL = 0x12;

	private static final int OP_CALL_REF = Instruction.CALL_REF;

	private static final int OP_RETURN_CALL_REF = Instruction.RETURN_CALL_REF;

	private static final int OP_TRY_TABLE = 0x1F;

	private static final int OP_GC = 0xFB;

	/**
	 * The largest code entry this pass will relocate, in bytes. What a move RECLAIMS is
	 * the per-function overhead -- a code-entry size prefix, the locals-vector byte, the
	 * terminating {@code end}, the {@code call} itself and a function-section entry, 6 to
	 * 12 bytes -- plus whatever the argument arithmetic saves; it is never a function of
	 * how big the body is. Relocating a body, on the other hand, costs REPETITION, and
	 * repetition is what the artifact's compressor lives on. Measured over the
	 * size-report corpus, the Cloudflare Worker family and the {@code --no-gc} browser
	 * reactor (23 artifacts, 2026-09-13, the table in
	 * {@code .kb/optimize-dead-code-elimination.md}): at this budget every family
	 * improves on BOTH axes (-911 B raw, -95 B gzipped in total, worst case +0.26%
	 * gzipped); lifting it to 256 buys 4,143 raw bytes for 3,670 gzipped ones, and
	 * lifting it entirely buys 50,722 raw for 16,064 gzipped -- a trade the Worker
	 * family, whose platform limit counts compressed bytes, does not want. The
	 * host-facing {@code --no-gc} modules this pass exists for reach their full win here.
	 */
	private static final int MAX_MOVED_BODY = 64;

	/**
	 * The most bytes the code entries of a caller and of the body {@link #inlineLast}
	 * relocates there are together: an engine compiles a function whole at its first
	 * call, whichever of its arms the call takes.
	 */
	private static final int MAX_CALLER = 2048;

	/** The code entry of a function whose body is gone for good. */
	private static final byte[] GONE = { 0, Instruction.UNREACHABLE, OP_END };

	/**
	 * Inlines every single-call-site function the module's shape allows.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module with those bodies moved to their call sites; the input itself
	 * when nothing paid
	 */
	public static byte[] inline(byte[] module) {
		return inline(module, new int[0]);
	}

	/**
	 * Inlines every single-call-site function the module's shape allows, except the ones
	 * the caller pins.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param pinnedFuncIndices function indices that must keep their own body -- a
	 * function some out-of-band claim addresses by index, such as the owner of an
	 * {@link WasmTreeShaker.OwnedDataSegment} (moving the body would leave the claim
	 * pointing at a function the shake then kills, dropping data the caller still reads)
	 * @return the module with those bodies moved to their call sites; the input itself
	 * when nothing paid
	 */
	public static byte[] inline(byte[] module, int[] pinnedFuncIndices) {
		return inline(module, pinnedFuncIndices, f -> false);
	}

	/**
	 * Inlines as {@link #inline(byte[], int[])} does, and some functions whatever their
	 * size.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param pinnedFuncIndices function indices that must keep their own body
	 * @param shared functions that are what each of their call sites would hold itself,
	 * made one because there are several: the last site left takes it back
	 * @return the module with those bodies moved to their call sites; the input itself
	 * when nothing paid
	 */
	public static byte[] inline(byte[] module, int[] pinnedFuncIndices, IntPredicate shared) {
		return inline(module, pinnedFuncIndices, shared, null, null);
	}

	/**
	 * Inlines as {@link #inline(byte[], int[])} does, in front of the passes of the size
	 * levels: the functions the same but for their integer constants are made one behind
	 * this one ({@link WasmConstantParams}), and a function that is fewer bytes as a call
	 * of such a body than moved stays a function. The functions the shake's fold makes
	 * one are one callee in every call here already, so that two functions calling them
	 * are the same.
	 * @param module a core WASM module
	 * @param pinnedFuncIndices function indices that must keep their own body
	 * @param dispatchers the functions whose callees a table holds in the finished
	 * module, for that pass
	 * @return the module with those bodies moved to their call sites
	 */
	public static byte[] inlineForSize(byte[] module, int[] pinnedFuncIndices, int[] dispatchers) {
		BitSet pinned = new BitSet();
		for (int f : pinnedFuncIndices) {
			pinned.set(f);
		}
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (codeSec == null) {
			return module;
		}
		boolean[] reachable = WasmTreeShaker.reachableBodies(sections,
				WasmSections.parseCodeEntries(codeSec.payload()));
		return inline(WasmBodyFolder.redirectCalls(module, reachable, pinned::get), pinnedFuncIndices, f -> false,
				(called, moved) -> WasmConstantParams.members(called, pinned::get, dispatchers, moved,
						2 * MAX_MOVED_BODY),
				null);
	}

	/**
	 * Inlines as {@link #inline(byte[], int[])} does over the finished module, in front
	 * of the passes that make tables of it: nothing behind this makes one body of two any
	 * more, so a body is moved whatever its size, up to {@link #MAX_CALLER} bytes with
	 * its caller. It leaves a function of one {@code unreachable} nothing names, which
	 * {@link WasmOperandParams#merge} drops.
	 * @param module a core WASM module with no table
	 * @param dispatchers functions that neither move nor take a body: the ones
	 * {@link WasmKeyedCallees} reads
	 * @param whole functions that take no body: hot ones, which an engine optimizes with
	 * whatever they hold
	 * @param tests functions whose body those take too: a test of a few instructions
	 * @param shared functions moved whatever their caller's size, as
	 * {@link #inline(byte[], int[], IntPredicate)} has them
	 * @return the module with those bodies moved to their call sites; the input itself
	 * when nothing paid
	 */
	public static byte[] inlineLast(byte[] module, int[] dispatchers, IntPredicate whole, IntPredicate tests,
			IntPredicate shared) {
		BitSet dispatching = new BitSet();
		for (int f : dispatchers) {
			dispatching.set(f);
		}
		return inline(module, dispatchers, shared, null,
				(caller, callee) -> dispatching.get(caller) || whole.test(caller) && !tests.test(callee));
	}

	/**
	 * What {@link #inlineLast} would save by moving each function, every move weighed
	 * alone over the bodies as they are: what a pass in front of it gives away that names
	 * a function a second time.
	 * @param module a core WASM module with no table
	 * @param dispatchers functions that neither move nor take a body
	 * @param whole functions that take no body
	 * @param threads the threads the per-function work may use
	 * @return the bytes, by function; 0 for one that stays
	 */
	static int[] savingByFunction(byte[] module, int[] dispatchers, IntPredicate whole, int threads) {
		int[] saved = new int[WasmSections.functionCount(module)];
		@Nullable Moves moves = Moves.of(module, dispatchers, null, true);
		if (moves != null) {
			WasmParallel.forEach(moves.order().size(), threads, i -> {
				int callee = moves.order().get(i);
				int caller = moves.callerOf()[callee];
				if (!whole.test(caller) && moves.entry(caller).length + moves.entry(callee).length <= MAX_CALLER) {
					@Nullable Moved moved = moves.moved(callee, false, true);
					saved[callee] = moved == null ? 0 : moved.saved();
				}
			});
		}
		return saved;
	}

	/** Whether a function takes no body of another. */
	private interface Refusal {

		boolean of(int caller, int callee);

	}

	/** The functions to leave although they would be moved. */
	private interface Left {

		BitSet of(byte[] module, IntPredicate moved);

	}

	/**
	 * A caller's code entry with the body of a function at its call.
	 *
	 * @param saved the bytes the two entries were more than it
	 */
	private record Moved(byte[] entry, int saved) {
	}

	/**
	 * A module as the moves read it.
	 *
	 * @param entries the code entries of the functions it defines
	 * @param imported how many it imports
	 * @param callerOf the function that holds the last call of each
	 * @param order the functions called once that may move, each behind the ones that
	 * move into it
	 */
	private record Moves(List<Section> sections, TypeSection types, int[] functionTypes, List<byte[]> entries,
			int imported, int[] callerOf, List<Integer> order) {

		// null where nothing of the module moves. `last`: whether this is the move over
		// the finished module.
		static @Nullable Moves of(byte[] module, int[] pinnedFuncIndices, @Nullable Left left, boolean last) {
			List<Section> sections = WasmSections.parseSections(module);
			@Nullable Section typeSec = null;
			@Nullable Section functionSec = null;
			@Nullable Section codeSec = null;
			@Nullable Section exportSec = null;
			@Nullable Section startSec = null;
			@Nullable Section globalSec = null;
			for (Section s : sections) {
				if (s.id() == SEC_TABLE || s.id() == SEC_ELEMENT && !last) {
					// A function reachable other than by a direct call: this pass cannot
					// see that call site, so it cannot know a callee has only one. A
					// finished module without a table declares what its `ref.func`s
					// name there.
					return null;
				}
				switch (s.id()) {
					case SEC_TYPE -> typeSec = s;
					case SEC_FUNCTION -> functionSec = s;
					case SEC_CODE -> codeSec = s;
					case SEC_EXPORT -> exportSec = s;
					case SEC_START -> startSec = s;
					case SEC_GLOBAL -> globalSec = s;
					default -> {
					}
				}
			}
			if (typeSec == null || functionSec == null || codeSec == null) {
				return null;
			}
			int numImports = WasmSections.importedFunctionCount(module);
			int[] defTypeIdx = WasmSections.parseFunctionSection(functionSec.payload());
			List<byte[]> entries = new ArrayList<>(WasmSections.parseCodeEntries(codeSec.payload()));
			TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
			int total = numImports + entries.size();
			if (defTypeIdx.length != entries.size()) {
				return null;
			}
			int[] functionTypes = WasmSections.functionTypes(sections);

			// One call-site census over the untouched module: how many `call f` it holds,
			// and -- when that is one -- which defined function holds it. A function a
			// `ref.func` names is not gone when no call names it: it keeps its body, and
			// a direct call site that is not there is nothing to move into. Where this
			// is the only move the module gets, the calls of a body nothing reaches are
			// none: the shake drops them with it. At the size levels they count: the
			// merges behind this one take the functions they leave there, and the last
			// move what the merges leave.
			boolean only = left == null && !last;
			boolean @Nullable [] reachable = only ? WasmTreeShaker.reachableBodies(sections, entries) : null;
			int[] callCount = new int[total];
			int[] callerOf = new int[total];
			java.util.Arrays.fill(callerOf, -1);
			boolean[] refFuncNamed = new boolean[total];
			for (int d = 0; d < entries.size(); d++) {
				if (reachable != null && !reachable[d]) {
					continue;
				}
				byte[] entry = entries.get(d);
				for (Ref r : last ? WasmSections.scanFinishedBody(entry) : WasmSections.scanBody(entry)) {
					if (r.kind() != RefKind.FUNC || r.index() < 0 || r.index() >= total) {
						continue;
					}
					int op = entry[r.start() - 1] & 0xff;
					if (op == OP_CALL || op == OP_RETURN_CALL) {
						callCount[r.index()]++;
						callerOf[r.index()] = numImports + d;
					}
					else {
						refFuncNamed[r.index()] = true;
					}
				}
			}

			if (globalSec != null) {
				for (Ref r : WasmSections.scanGlobalSection(globalSec.payload())) {
					if (r.kind() == RefKind.FUNC) {
						refFuncNamed[r.index()] = true;
					}
				}
			}

			boolean[] blocked = new boolean[total];
			for (int f = 0; f < total; f++) {
				if (refFuncNamed[f]) {
					blocked[f] = true;
				}
			}
			for (int root : exportedFunctions(exportSec)) {
				if (root >= 0 && root < total) {
					blocked[root] = true;
				}
			}
			if (startSec != null) {
				int[] p = { 0 };
				int root = WasmSections.readU(startSec.payload(), p);
				if (root >= 0 && root < total) {
					blocked[root] = true;
				}
			}
			for (int pinned : pinnedFuncIndices) {
				if (pinned >= 0 && pinned < total) {
					blocked[pinned] = true;
				}
			}

			// A body the shake's duplicate fold is going to reclaim anyway is worth
			// nothing here and costs the caller its whole size: see the note on
			// WasmBodyFolder above.
			boolean[] twinned = twinnedBodies(entries, reachable, defTypeIdx, typeSec.payload(), numImports, total);
			if (left != null) {
				boolean[] moved = new boolean[total];
				for (int f = numImports; f < total; f++) {
					moved[f] = !blocked[f] && !twinned[f] && callCount[f] == 1 && callerOf[f] >= numImports
							&& callerOf[f] != f && entries.get(f - numImports).length <= MAX_MOVED_BODY;
				}
				left.of(module, f -> moved[f]).stream().forEach(f -> twinned[f] = true);
			}

			List<Integer> candidates = new ArrayList<>();
			for (int f = numImports; f < total; f++) {
				if (!blocked[f] && !twinned[f] && callCount[f] == 1 && callerOf[f] >= numImports && callerOf[f] != f) {
					candidates.add(f);
				}
			}
			return candidates.isEmpty() ? null : new Moves(sections, types, functionTypes, entries, numImports,
					callerOf, bottomUp(candidates, callerOf, total));
		}

		byte[] entry(int function) {
			return this.entries.get(function - this.imported);
		}

		// The callee moved to its only call, or null where its place refuses it or no
		// byte is saved. `rewritten`: whether another moved into the caller before.
		@Nullable Moved moved(int callee, boolean rewritten, boolean last) {
			int caller = this.callerOf[callee];
			byte[] callerEntry = entry(caller);
			byte[] calleeEntry = entry(callee);
			byte @Nullable [] merged;
			try {
				merged = merge(callerEntry, rewritten, calleeEntry, this.functionTypes[caller],
						this.functionTypes[callee], this.types, this.functionTypes, callee, last);
			}
			catch (RuntimeException ex) {
				// An opcode outside the model's subset, in either body: leave the pair
				// alone rather than taking the whole module out of the pass.
				return null;
			}
			if (merged == null) {
				return null;
			}
			int was = lebLen(callerEntry.length) + callerEntry.length + lebLen(calleeEntry.length) + calleeEntry.length
					+ lebLen(this.functionTypes[callee]);
			int now = lebLen(merged.length) + merged.length;
			return now < was ? new Moved(merged, was - now) : null;
		}

	}

	// `last`: whether a function takes no body of another in the last move, null for the
	// one in front of the shake.
	private static byte[] inline(byte[] module, int[] pinnedFuncIndices, IntPredicate shared, @Nullable Left left,
			@Nullable Refusal last) {
		@Nullable Moves moves = Moves.of(module, pinnedFuncIndices, left, last != null);
		if (moves == null) {
			return module;
		}
		List<byte[]> entries = moves.entries();
		int numImports = moves.imported();
		boolean only = left == null && last == null;
		boolean changed = false;
		// What each body had of its own: where this is the only move, the budget is for
		// that, so a small body that took another is still moved.
		int[] own = entries.stream().mapToInt(entry -> entry.length).toArray();
		// The callers a move has rewritten: such a body is read off its instruction
		// boundaries alone (Caller.scanned), not decoded again for each callee it takes.
		boolean[] rewritten = new boolean[numImports + entries.size()];
		for (int callee : moves.order()) {
			int caller = moves.callerOf()[callee];
			int length = moves.entry(callee).length;
			boolean big = last == null ? (only ? own[callee - numImports] : length) > MAX_MOVED_BODY
					: moves.entry(caller).length + length > MAX_CALLER;
			if (big && !shared.test(callee) || last != null && last.of(caller, callee)) {
				// never moved, whatever the move would save: no merge, which decodes both
				// bodies, is made for it
				continue;
			}
			@Nullable Moved moved = moves.moved(callee, rewritten[caller], last != null);
			if (moved == null) {
				continue;
			}
			entries.set(caller - numImports, moved.entry());
			if (last != null) {
				entries.set(callee - numImports, GONE);
			}
			rewritten[caller] = true;
			changed = true;
		}
		if (!changed) {
			return module;
		}
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(body, entries.size());
		for (byte[] entry : entries) {
			WasmSections.writeU(body, entry.length);
			WasmSections.writeRaw(body, entry);
		}
		List<Section> rebuilt = new ArrayList<>(moves.sections().size());
		for (Section s : moves.sections()) {
			rebuilt.add(s.id() == SEC_CODE ? new Section(SEC_CODE, body.toByteArray()) : s);
		}
		return WasmSections.assemble(rebuilt);
	}

	// The functions whose (canonical type, code bytes) pair another defined function
	// repeats. {@link WasmBodyFolder}, which runs inside the shake behind this pass,
	// drops all but one of them and redirects every reference to the survivor -- so
	// moving such a body to its call site reclaims nothing the shake was not already
	// going to reclaim, and leaves the caller carrying the bytes for good. A CALLER
	// never has a twin (a byte-identical body repeats the same call immediate, which
	// would make its callee's call site count two), so only the callee side needs this.
	private static boolean[] twinnedBodies(List<byte[]> entries, boolean @Nullable [] reachable, int[] defTypeIdx,
			byte[] typePayload, int numImports, int total) {
		String[] typeKeys = WasmBodyFolder.typeEquivalenceKeys(typePayload);
		java.util.Map<String, Integer> firstOf = new java.util.HashMap<>();
		boolean[] twinned = new boolean[total];
		java.util.HexFormat hex = java.util.HexFormat.of();
		for (int d = 0; d < entries.size(); d++) {
			if (reachable != null && !reachable[d]) {
				continue;
			}
			int typeIndex = defTypeIdx[d];
			String key = (typeIndex >= 0 && typeIndex < typeKeys.length ? typeKeys[typeIndex]
					: String.valueOf(typeIndex)) + '#' + hex.formatHex(entries.get(d));
			Integer first = firstOf.putIfAbsent(key, d);
			if (first != null) {
				twinned[numImports + d] = true;
				twinned[numImports + first] = true;
			}
		}
		return twinned;
	}

	// Candidates ordered so that a function is filled in before it is itself moved: an
	// edge runs from a callee to the candidate that holds its call site. Each node has at
	// most one out-edge, so a cycle is a set of mutually recursive functions nothing else
	// calls -- dead by construction, and dropped from the order.
	private static List<Integer> bottomUp(List<Integer> candidates, int[] callerOf, int total) {
		boolean[] isCandidate = new boolean[total];
		for (int c : candidates) {
			isCandidate[c] = true;
		}
		int[] pending = new int[total];
		for (int c : candidates) {
			int up = callerOf[c];
			if (isCandidate[up]) {
				pending[up]++;
			}
		}
		List<Integer> order = new ArrayList<>(candidates.size());
		java.util.Deque<Integer> ready = new java.util.ArrayDeque<>();
		for (int c : candidates) {
			if (pending[c] == 0) {
				ready.add(c);
			}
		}
		while (!ready.isEmpty()) {
			int c = ready.removeFirst();
			order.add(c);
			int up = callerOf[c];
			if (isCandidate[up] && --pending[up] == 0) {
				ready.add(up);
			}
		}
		return order;
	}

	// --- The move itself ---

	// The caller's code entry with the callee's body moved to its one call site, or null
	// when the shape is one this pass declines. A caller a move has already rewritten is
	// read off its instruction boundaries (Caller.scanned): its body is the decoded
	// original's instructions with decoded callees' in place of their calls.
	private static byte @Nullable [] merge(byte[] callerEntry, boolean rewritten, byte[] calleeEntry, int callerTypeIdx,
			int calleeTypeIdx, TypeSection types, int[] functionTypes, int callee, boolean last) {
		Caller callerCode = rewritten ? Caller.scanned(callerEntry, types) : Caller.decoded(callerEntry, types);
		int at = -1;
		// What is open at the call site.
		boolean underHandler = false;
		boolean inLoop = false;
		int[] openers = new int[16];
		int depth = 0;
		int handlers = 0;
		int loops = 0;
		for (int i = 0; i < callerCode.size(); i++) {
			int op = callerCode.op(i);
			if (op == OP_BLOCK || op == OP_LOOP || op == OP_IF || op == OP_TRY_TABLE) {
				if (depth == openers.length) {
					openers = java.util.Arrays.copyOf(openers, depth * 2);
				}
				openers[depth++] = op;
				handlers += op == OP_TRY_TABLE ? 1 : 0;
				loops += op == OP_LOOP ? 1 : 0;
			}
			else if (op == OP_END && depth > 0) {
				int opener = openers[--depth];
				handlers -= opener == OP_TRY_TABLE ? 1 : 0;
				loops -= opener == OP_LOOP ? 1 : 0;
			}
			else if ((op == OP_CALL || op == OP_RETURN_CALL) && callerCode.immediate(i) == callee) {
				if (at >= 0) {
					return null; // not the single call site this pass was promised
				}
				at = i;
				underHandler = handlers > 0;
				inLoop = loops > 0;
			}
		}
		if (at < 0) {
			return null;
		}
		// A tail-call site (`return_call callee`) takes the moved body followed by a
		// `return`: what the callee answered is what the caller returns, whatever the
		// caller's code after the site was for -- the emitter's tail sites are followed
		// only by value-passing `end`s and `br`s, but a dispatcher case falls through
		// into the NEXT case's body, which the return keeps out of reach. There the
		// moved body's own exits keep their shape: a `return` returns from the caller and
		// a `return_call X` replaces the caller's frame, as the callee's had been
		// replaced
		// -- X answers the callee's results, which are the caller's. A plain call there
		// would leave a caller frame under X per link of a chain (a dispatcher arm
		// calling
		// back through the dispatcher).
		boolean tailSite = callerCode.op(at) == OP_RETURN_CALL;
		if (tailSite && underHandler) {
			// The tail call leaves the caller's frame, and its handler with it.
			return null;
		}
		Body calleeBody = WasmCodeModel.decode(calleeEntry, types);
		List<Instr> moved = calleeBody.code();
		FuncType calleeType = types.func(calleeTypeIdx);
		int params = calleeType.params().size();
		int falling = falling(moved, calleeType, types, functionTypes);
		Shape shape = shapeOf(moved, params, callee, tailSite, falling);
		if (shape == null || inLoop && readsADefault(moved, params)) {
			return null;
		}

		int callerParams = types.func(callerTypeIdx).params().size();
		int base = callerParams + callerCode.locals.size();
		// A parameter the callee never writes may take its argument's instruction back at
		// every read instead of a local -- when that instruction is one this pass can
		// re-materialize, and when doing so is not more bytes than the local would be.
		byte[][] substitute = new byte[params][];
		// The parameters from here on are pushed one instruction each, right in front of
		// the call. The move in front of the shake wants that of all of them: with some
		// of
		// them more bodies move than the passes behind it get back.
		int pushed = params;
		while (pushed > 0 && at - params + pushed > 0 && isPusher(callerCode.op(at - params + pushed - 1))) {
			pushed--;
		}
		if (pushed > 0 && !last) {
			pushed = params;
		}
		// The stack hand-over: the arguments are already in order under the call, so the
		// leading reads are simply dropped and no parameter needs anything at all.
		int skip = shape.stackHandOver() ? params : 0;
		if (!shape.stackHandOver()) {
			int width = lebLen(base + params + calleeBody.locals().size());
			for (int i = pushed; i < params; i++) {
				if (shape.writes()[i] > 0) {
					continue;
				}
				int arg = at - params + i;
				int argLen = callerCode.end(arg) - callerCode.start(arg);
				int asSubstitute = shape.reads()[i] * argLen;
				int asLocal = argLen + (1 + width) + shape.reads()[i] * (1 + width);
				if (asSubstitute <= asLocal) {
					substitute[i] = WasmSections.slice(callerEntry, callerCode.start(arg), callerCode.end(arg));
				}
			}
		}
		// Slots: first the parameters still needing one, then the callee's own locals.
		int[] slot = new int[params];
		List<ValType> added = new ArrayList<>();
		for (int i = 0; i < params; i++) {
			if (shape.stackHandOver() || substitute[i] != null) {
				slot[i] = -1;
				continue;
			}
			slot[i] = base + added.size();
			added.add(calleeType.params().get(i));
		}
		int localBase = base + added.size();
		added.addAll(calleeBody.locals());

		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(
				callerEntry.length + 2 * calleeEntry.length + 16);
		writeLocals(out, callerCode.locals, added);
		int instrStart = callerCode.start(0);
		boolean rewritesArgs = !shape.stackHandOver() && pushed < params;
		int cut = callerCode.start(rewritesArgs ? at - params + pushed : at);
		out.write(callerEntry, instrStart, cut - instrStart);
		if (rewritesArgs) {
			// The pushes whose parameter kept a local stay, in their original order; the
			// substituted ones go.
			for (int i = pushed; i < params; i++) {
				if (substitute[i] == null) {
					int arg = at - params + i;
					out.write(callerEntry, callerCode.start(arg), callerCode.end(arg) - callerCode.start(arg));
				}
			}
		}
		if (!shape.stackHandOver()) {
			// Top of stack is the last argument, so the hand-over runs backwards.
			for (int i = params - 1; i >= 0; i--) {
				if (slot[i] >= 0) {
					out.write(OP_LOCAL_SET);
					WasmSections.writeU(out, slot[i]);
				}
			}
		}
		if (shape.needsBlock()) {
			// The wrapper's own SIGNATURE is the callee's: under the stack hand-over the
			// arguments are still on the stack and only a block that declares them as
			// parameters may reach them, which is exactly what the callee's type index
			// says. Once they have gone into locals the block takes none, and the
			// one-byte inline form says it -- but only for a result list it can spell.
			if (shape.stackHandOver() && params > 0) {
				out.write(OP_BLOCK);
				WasmSections.writeS(out, calleeTypeIdx);
			}
			else if (calleeType.results().size() > 1) {
				return null;
			}
			else {
				out.write(OP_BLOCK);
				writeBlockType(out, calleeType.results());
			}
		}
		writeMovedBody(out, calleeEntry, moved, skip, params, slot, substitute, localBase, shape.needsBlock(), tailSite,
				falling);
		if (shape.needsBlock()) {
			out.write(OP_END);
		}
		// A body ending in a tail call kept as one has nothing left to fall off its end,
		// unless a branch out of it arrives there.
		if (tailSite && (shape.needsBlock() || !(moved.size() >= 2 && isTailCall(moved.get(moved.size() - 2).op)))) {
			out.write(OP_RETURN);
		}
		out.write(callerEntry, callerCode.end(at), callerEntry.length - callerCode.end(at));
		return out.toByteArray();
	}

	/**
	 * What a move reads of its caller: the locals it declares and, per instruction, the
	 * opcode, the call's callee and the bytes it spans. A body many single-call-site
	 * callees go into (a dispatcher) is not decoded again for each: decoding it was most
	 * of what this pass allocated.
	 */
	private static final class Caller {

		final byte[] entry;

		final List<ValType> locals;

		// where each instruction starts, then the entry's end
		final int[] starts;

		private Caller(byte[] entry, List<ValType> locals, int[] starts) {
			this.entry = entry;
			this.locals = locals;
			this.starts = starts;
		}

		// The caller as the decoder reads it: a body it refuses is a pair this pass
		// leaves alone (inline).
		static Caller decoded(byte[] entry, TypeSection types) {
			Body body = WasmCodeModel.decode(entry, types);
			List<Instr> code = body.code();
			int[] starts = new int[code.size() + 1];
			for (int k = 0; k < code.size(); k++) {
				starts[k] = code.get(k).start;
			}
			starts[code.size()] = code.isEmpty() ? entry.length : code.get(code.size() - 1).end;
			return new Caller(entry, body.locals(), starts);
		}

		// A caller a move has rewritten, whose instructions the decoder has read once
		// each (its own, or a moved callee's): their boundaries are all a move needs; the
		// decode stays the answer for a body the scan does not take.
		static Caller scanned(byte[] entry, TypeSection types) {
			List<ValType> locals = new ArrayList<>();
			int from = WasmCodeModel.readLocals(entry, locals);
			int[] starts;
			try {
				starts = WasmSections.instructionStarts(entry, from);
			}
			catch (RuntimeException ex) {
				return decoded(entry, types);
			}
			return new Caller(entry, locals, starts);
		}

		int size() {
			return this.starts.length - 1;
		}

		int op(int k) {
			return this.entry[this.starts[k]] & 0xff;
		}

		// the unsigned immediate after a one-byte opcode: a call's callee
		long immediate(int k) {
			int[] p = { this.starts[k] + 1 };
			return WasmSections.readU(this.entry, p);
		}

		int start(int k) {
			return this.starts[k];
		}

		int end(int k) {
			return this.starts[k + 1];
		}

	}

	// What the callee's body does with its parameters and how it leaves: the two facts
	// the move's cost and correctness hang on.
	private record Shape(int[] reads, int[] writes, boolean stackHandOver, boolean needsBlock) {
	}

	private static @Nullable Shape shapeOf(List<Instr> code, int params, int callee, boolean tailSite, int falling) {
		int[] reads = new int[params];
		int[] writes = new int[params];
		boolean needsBlock = false;
		int depth = 0;
		int handlers = 0;
		for (int k = 0; k < code.size(); k++) {
			Instr in = code.get(k);
			if (in.op == OP_END && in.match >= 0) {
				depth--;
				handlers -= code.get(in.match).op == OP_TRY_TABLE ? 1 : 0;
			}
			switch (in.op) {
				case OP_LOCAL_GET -> {
					if (in.a < params) {
						reads[(int) in.a]++;
					}
				}
				case OP_LOCAL_SET -> {
					if (in.a < params) {
						writes[(int) in.a]++;
					}
				}
				case OP_LOCAL_TEE -> {
					if (in.a < params) {
						reads[(int) in.a]++;
						writes[(int) in.a]++;
					}
				}
				// At a tail site a `return` stays one (merge), and the one the body ends
				// in falls off the end.
				case OP_RETURN -> needsBlock |= !tailSite && k != falling;
				// A tail call leaves the callee's frame as a `return` does; moved into
				// the caller at a plain call site it becomes a plain call and a branch
				// out of the wrapping block (writeMovedBody), which keeps the stack
				// exactly as deep as the tail call kept it: the callee's frame is gone
				// either way. At a tail site it stays a tail call (merge). Out of a
				// handler it stays where it is: the plain call would run under it.
				case OP_RETURN_CALL, OP_RETURN_CALL_REF -> {
					if (in.op == OP_RETURN_CALL && in.a == callee) {
						return null; // recursive: the moved body would call a dead entry
					}
					if (handlers > 0 && !tailSite) {
						return null;
					}
					// One the body ends in falls off the end as a plain call: no block.
					// Every forwarder is this shape, and the block would cost what the
					// move saves.
					needsBlock |= !tailSite && k != falling;
				}
				case OP_BR, OP_BR_IF, Instruction.BR_ON_NULL, Instruction.BR_ON_NON_NULL -> needsBlock |= in.a >= depth;
				// br_on_cast / br_on_cast_fail: a conditional branch like br_if.
				case OP_GC -> needsBlock |= in.isCastBranch() && in.a >= depth;
				case OP_BR_TABLE -> {
					for (int label : java.util.Objects.requireNonNull(in.labels)) {
						needsBlock |= label >= depth;
					}
				}
				// A catch's label counts from outside its try_table.
				case OP_TRY_TABLE -> {
					for (WasmCodeModel.Catch c : java.util.Objects.requireNonNull(in.catches)) {
						needsBlock |= c.label() >= depth;
					}
					handlers++;
				}
				case OP_CALL -> {
					if (in.a == callee) {
						return null; // recursive: the moved body would call a dead entry
					}
				}
				default -> {
				}
			}
			if (in.isOpener()) {
				depth++;
			}
		}
		boolean stackHandOver = params == 0 || code.size() > params;
		for (int i = 0; stackHandOver && i < params; i++) {
			Instr in = code.get(i);
			stackHandOver = in.op == OP_LOCAL_GET && in.a == i && reads[i] == 1 && writes[i] == 0;
		}
		return new Shape(reads, writes, stackHandOver, needsBlock);
	}

	// Whether the body may read a local of its own that nothing wrote since its entry,
	// so its type's default. A write counts for the reads behind it up to the end of the
	// construct it stands in, as it does for the validator where a type has no default.
	private static boolean readsADefault(List<Instr> code, int params) {
		java.util.BitSet written = new java.util.BitSet();
		java.util.Deque<java.util.BitSet> outer = new java.util.ArrayDeque<>();
		for (Instr in : code) {
			if (in.op == OP_ELSE || in.op == OP_END && in.match >= 0) {
				written = outer.pop();
			}
			if (in.op == OP_ELSE || in.isOpener()) {
				outer.push((java.util.BitSet) written.clone());
			}
			else if (in.op == OP_LOCAL_SET || in.op == OP_LOCAL_TEE) {
				written.set((int) in.a);
			}
			else if (in.op == OP_LOCAL_GET && in.a >= params && !written.get((int) in.a)) {
				return true;
			}
		}
		return false;
	}

	// The callee's instructions, renumbered into the caller: a parameter read becomes its
	// slot or its argument's own instruction, a local becomes its shifted index, and a
	// `return` becomes a branch to the wrapping block, a `return_call` a plain call (both
	// only off a tail site, see merge). Everything else is copied verbatim -- including a
	// `br` whose label already names the function body, which the wrapper block silently
	// takes over.
	private static void writeMovedBody(ByteArrayOutputStream out, byte[] entry, List<Instr> code, int skip, int params,
			int[] slot, byte[][] substitute, int localBase, boolean needsBlock, boolean tailSite, int falling) {
		int depth = 0;
		for (int k = 0; k < code.size() - 1; k++) {
			Instr in = code.get(k);
			if (in.op == OP_END && in.match >= 0) {
				depth--;
			}
			if (k >= skip) {
				if (in.op == OP_LOCAL_GET || in.op == OP_LOCAL_SET || in.op == OP_LOCAL_TEE) {
					int index = (int) in.a;
					if (index < params) {
						byte[] raw = substitute[index];
						if (raw != null) {
							WasmSections.writeRaw(out, raw);
						}
						else {
							out.write(in.op);
							WasmSections.writeU(out, slot[index]);
						}
					}
					else {
						out.write(in.op);
						WasmSections.writeU(out, localBase + index - params);
					}
				}
				else if (in.op == OP_RETURN && !tailSite) {
					if (k != falling) {
						out.write(OP_BR);
						WasmSections.writeU(out, depth);
					}
				}
				else if (isTailCall(in.op) && !tailSite) {
					// The callee's frame is gone either way: as a plain call here the
					// stack is exactly as deep as the tail call left it. The one that
					// falls off the end needs no branch out (shapeOf), block or no block.
					out.write(in.op == OP_RETURN_CALL ? OP_CALL : OP_CALL_REF);
					WasmSections.writeU(out, (int) in.a);
					if (k != falling) {
						out.write(OP_BR);
						WasmSections.writeU(out, depth);
					}
				}
				else {
					WasmSections.writeRaw(out, WasmSections.slice(entry, in.start, in.end));
				}
			}
			if (in.isOpener()) {
				depth++;
			}
		}
	}

	private static boolean isTailCall(int op) {
		return op == OP_RETURN_CALL || op == OP_RETURN_CALL_REF;
	}

	// The return or the tail call the body ends in where its operands are all the stack
	// holds: they, or what a plain call in its place leaves, are what the body answers.
	// Either may stand over other values, which leave with the frame, and an `end` may
	// not. -1 for none.
	private static int falling(List<Instr> code, FuncType type, TypeSection types, int[] functionTypes) {
		int last = code.size() - 2;
		if (last < 0) {
			return -1;
		}
		Instr exit = code.get(last);
		int operands;
		if (exit.op == OP_RETURN) {
			operands = type.results().size();
		}
		else if (isTailCall(exit.op)) {
			boolean direct = exit.op == OP_RETURN_CALL;
			operands = types.func(direct ? functionTypes[(int) exit.a] : (int) exit.a).params().size()
					+ (direct ? 0 : 1);
		}
		else {
			return -1;
		}
		@Nullable WasmStackHeights heights = WasmStackHeights.of(code, types, functionTypes);
		return heights != null && heights.before(last) <= operands ? last : -1;
	}

	// --- Encoding helpers ---

	private static boolean isPusher(int op) {
		// Pushes exactly one value, pops none, and can be written again anywhere: the
		// only two shapes whose argument this pass may delete or repeat.
		return op == OP_LOCAL_GET || op == 0x41 || op == 0x42 || op == 0x43 || op == 0x44;
	}

	private static void writeLocals(ByteArrayOutputStream out, List<ValType> existing, List<ValType> added) {
		List<ValType> all = new ArrayList<>(existing.size() + added.size());
		all.addAll(existing);
		all.addAll(added);
		WasmCodeModel.writeLocals(out, all);
	}

	private static void writeBlockType(ByteArrayOutputStream out, List<ValType> results) {
		if (results.isEmpty()) {
			out.write(0x40);
			return;
		}
		WasmCodeModel.writeValType(out, results.get(0));
	}

	private static int lebLen(int value) {
		int len = 1;
		int v = value >>> 7;
		while (v != 0) {
			len++;
			v >>>= 7;
		}
		return len;
	}

	private static int[] exportedFunctions(@Nullable Section exportSec) {
		if (exportSec == null) {
			return new int[0];
		}
		byte[] payload = exportSec.payload();
		int[] p = { 0 };
		int count = WasmSections.readU(payload, p);
		int[] roots = new int[count];
		int n = 0;
		for (int i = 0; i < count; i++) {
			WasmSections.skipName(payload, p);
			int kind = payload[p[0]++] & 0xff;
			int index = WasmSections.readU(payload, p);
			if (kind == WasmSections.KIND_FUNC) {
				roots[n++] = index;
			}
		}
		return java.util.Arrays.copyOf(roots, n);
	}

}
