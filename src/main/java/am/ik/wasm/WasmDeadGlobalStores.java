package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.wasm.WasmCodeModel.Body;
import am.ik.wasm.WasmCodeModel.Catch;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * Deletes the stores to one global that nothing reads: a {@code global.set} after which
 * every path -- through branches, calls, returns and exceptions, the module's own code
 * being every path there is -- stores the global again before it reads it. The global is
 * the module's own (neither imported nor exported); a host call may run any export, which
 * reads what an export reads before writing, and the module's exports and start function
 * may return to anyone.
 * <p>
 * The liveness is a backward data flow over each body's structured control flow, with an
 * exceptional edge from every call and throw to the catch labels of the {@code try_table}
 * around it and on to the next one out where no clause catches all. A call reads the
 * global where the callee may read it before writing it, and passes on the liveness after
 * it where the callee may return, or throw, without writing it: three facts a function,
 * the least fixed point over the call graph. What is live after a function returns, or
 * throws, is what is live after any call of it.
 * <p>
 * A region's cleanups may stand once behind both its ways out, over what the normal exit
 * reaches them with and a {@code ref.null exn}, or a payload and its exception, the
 * {@code br_on_null} behind them telling the two apart ({@link #landings}). Each way is a
 * path of its own then: what an exception goes on to is not what the normal exit does.
 * <p>
 * A local a function only writes with the global's value and only reads to write it back
 * ({@code global.get G; local.set S} ... {@code local.get S; global.set G}, as a cleanup
 * that must not change the global saves and restores it) carries the global's value
 * without reading it: its saves read the global only where one of its restores is live,
 * the least fixed point grown from none. A dead store goes with the value it stores when
 * one instruction that reads nothing a store changes pushed it, else it becomes a
 * {@code drop}; a local whose every restore went loses its saves too. Branches name
 * labels, so deleting instructions moves no branch; a local nothing touches any more
 * keeps its declaration, which {@link WasmLocalSink} drops. A body neither an export nor
 * the start function reaches through calls never runs: it reads nothing, and is left as
 * it is for the shake to drop. A module holding a reached body outside
 * {@link WasmCodeModel}'s subset is left as it is.
 */
public final class WasmDeadGlobalStores {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_START = 8;

	private static final int SEC_CODE = 10;

	/** A successor standing for the function's normal return. */
	private static final int EXIT = -1;

	/** A successor standing for an exception leaving the function. */
	private static final int THROWN = -2;

	/** No exceptional successor. */
	private static final int NONE = -3;

	/** The first try node, and the next ones below it, until the nodes are counted. */
	private static final int TRY = -4;

	/**
	 * How many times its instructions a body's nodes may be, its landings' ways apart.
	 */
	private static final int WAYS = 4;

	private static final byte OTHER = 0;

	private static final byte USE = 1;

	private static final byte DEF = 2;

	private static final byte SAVE = 3;

	private static final byte RESTORE = 4;

	private static final byte CALL = 5;

	private static final byte TAIL_CALL = 6;

	private static final byte THROW = 7;

	private static final byte STOP = 8;

	private static final byte REGION = 9;

	private WasmDeadGlobalStores() {
	}

	/**
	 * Deletes the dead stores to {@code global}.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param global the global's index
	 * @return the module without those stores; the input itself when none is dead, or
	 * when the global is imported or exported or a body is outside the code model
	 */
	public static byte[] drop(byte[] module, int global) {
		List<Section> sections = WasmSections.parseSections(module);
		Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (global < 0 || functionSec == null || codeSec == null) {
			return module;
		}
		int importedFuncs = 0;
		int importedGlobals = 0;
		Section importSec = WasmSections.find(sections, SEC_IMPORT);
		if (importSec != null) {
			for (WasmSections.ImportEntry e : WasmSections.parseImports(importSec.payload())) {
				if (e.kind() == WasmSections.KIND_FUNC) {
					importedFuncs++;
				}
				else if (e.kind() == WasmSections.KIND_GLOBAL) {
					importedGlobals++;
				}
			}
		}
		if (global < importedGlobals) {
			return module;
		}
		Section exportSec = WasmSections.find(sections, SEC_EXPORT);
		List<Integer> roots = new ArrayList<>();
		if (exportSec != null) {
			byte[] payload = exportSec.payload();
			int[] p = { 0 };
			int count = WasmSections.readU(payload, p);
			for (int i = 0; i < count; i++) {
				WasmSections.skipName(payload, p);
				int kind = payload[p[0]++] & 0xff;
				int index = WasmSections.readU(payload, p);
				if (kind == WasmSections.KIND_GLOBAL && index == global) {
					return module;
				}
				if (kind == WasmSections.KIND_FUNC) {
					roots.add(index);
				}
			}
		}
		Section startSec = WasmSections.find(sections, SEC_START);
		if (startSec != null) {
			roots.add(WasmSections.readU(startSec.payload(), new int[] { 0 }));
		}
		Section typeSec = WasmSections.find(sections, SEC_TYPE);
		if (typeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		int[] functionTypes = WasmSections.functionTypes(sections);
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		int total = importedFuncs + entries.size();
		if (functionTypes.length != total) {
			return module;
		}
		// A body no entry reaches never runs: it reads nothing, and stays as it is.
		boolean[] reachable = WasmTreeShaker.reachableBodies(sections, entries);
		int bodies = entries.size();
		int importedCount = importedFuncs;
		Object[] decoded = new Object[bodies];
		boolean[] undecodable = new boolean[bodies];
		WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
			if (!reachable[d]) {
				decoded[d] = List.of();
				return;
			}
			@Nullable Body body = WasmCodeModel.tryDecode(entries.get(d), types);
			if (body == null) {
				undecodable[d] = true;
			}
			else {
				decoded[d] = body.code();
			}
		});
		List<List<Instr>> codes = new ArrayList<>(bodies);
		for (int d = 0; d < bodies; d++) {
			if (undecodable[d]) {
				return module;
			}
			codes.add(codesOf(decoded[d]));
		}
		Map<Long, Integer> heapSlots = heapSaveSlots(codes, global);
		Fn[] fns = new Fn[bodies];
		WasmParallel.forEach(bodies, WasmParallel.threads(),
				d -> fns[d] = new Fn(codes.get(d), global, heapSlots, landings(codes.get(d), types, functionTypes)));
		for (Fn fn : fns) {
			for (int callee : fn.callees()) {
				if (callee < 0 || callee >= total) {
					return module;
				}
			}
		}
		Program program = new Program(fns, importedFuncs, total, roots, heapSlots.size());
		program.solve();
		Object[] done = new Object[bodies];
		WasmParallel.forEach(bodies, WasmParallel.threads(),
				d -> done[d] = fns[d].rewrite(entries.get(d), program.liveOut(importedCount + d), program));
		List<byte[]> rewritten = new ArrayList<>(bodies);
		boolean changed = false;
		for (int d = 0; d < bodies; d++) {
			byte[] entry = (byte[]) done[d];
			changed |= entry != entries.get(d);
			rewritten.add(entry);
		}
		if (!changed) {
			return module;
		}
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, rewritten.size());
		for (byte[] entry : rewritten) {
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(s.id() == SEC_CODE ? new Section(SEC_CODE, code.toByteArray()) : s);
		}
		return WasmSections.assemble(rebuilt);
	}

	/**
	 * What stands behind both ways out of a region: from the {@code end} its catches
	 * reach with an exception on top, and its normal exit with a null one, to the
	 * {@code br_on_null} that asks which it was.
	 *
	 * @param end the index of the {@code end}
	 * @param branch the index of the {@code br_on_null}
	 */
	private record Landing(int end, int branch) {
	}

	private static List<Landing> landings(List<Instr> code, TypeSection types, int[] functionTypes) {
		List<Landing> found = new ArrayList<>();
		@Nullable WasmStackHeights heights = null;
		for (int b = 1; b + 1 < code.size(); b++) {
			if (code.get(b).op != Instruction.BR_ON_NULL || code.get(b + 1).op != Instruction.THROW_REF) {
				continue;
			}
			int end = landing(code, b);
			if (end < 0) {
				continue;
			}
			if (heights == null) {
				heights = WasmStackHeights.of(code, types, functionTypes);
				if (heights == null) {
					return List.of();
				}
			}
			// The exception asked about is the landing's own: nothing between took it.
			int height = heights.before(end + 1);
			if (heights.before(b) == height && heights.keeps(end + 1, b, height)) {
				found.add(new Landing(end, b));
			}
		}
		return found;
	}

	// The end of the block whose landing the br_on_null at b ends, the instructions
	// between them whole frames; -1 where it is none.
	private static int landing(List<Instr> code, int b) {
		int i = b - 1;
		while (i > 0) {
			Instr in = code.get(i);
			if (in.op != Instruction.END) {
				if (in.isOpener() || in.op == Instruction.ELSE) {
					return -1;
				}
				i--;
				continue;
			}
			Instr last = code.get(i - 1);
			if (last.op == Instruction.REF_NULL && last.a == WasmCodeModel.HEAP_EXN) {
				return code.get(in.match).op == Instruction.BLOCK && !named(code, in.match, i) ? i : -1;
			}
			i = in.match - 1;
		}
		return -1;
	}

	// Whether anything but its normal exit and a catch handing on the exception itself
	// reaches the block's end.
	private static boolean named(List<Instr> code, int opener, int end) {
		int depth = 0;
		for (int i = opener + 1; i < end; i++) {
			Instr in = code.get(i);
			if (in.isBranch() && in.a == depth) {
				return true;
			}
			if (in.op == Instruction.TRY_TABLE) {
				for (Catch c : java.util.Objects.requireNonNull(in.catches)) {
					if (c.label() == depth && c.kind() != Instruction.CATCH_REF
							&& c.kind() != Instruction.CATCH_ALL_REF) {
						return true;
					}
				}
			}
			if (in.op == Instruction.BR_TABLE) {
				for (int label : java.util.Objects.requireNonNull(in.labels)) {
					if (label == depth) {
						return true;
					}
				}
			}
			if (in.isOpener()) {
				depth++;
			}
			else if (in.op == Instruction.END) {
				depth--;
			}
		}
		return false;
	}

	@SuppressWarnings("unchecked")
	private static List<Instr> codesOf(Object code) {
		return (List<Instr>) code;
	}

	// The struct fields that are save slots in the heap: every read of the field writes
	// the global back (`struct.get T f; global.set G`), and the field has a save
	// (`global.get G; struct.set T f`). A restore writes the global like any other
	// store, and a save reads it only where a restore of the field is live, so the
	// field carries the channel's value across a call or a suspension without keeping
	// the global live everywhere.
	private static Map<Long, Integer> heapSaveSlots(List<List<Instr>> codes, int global) {
		Set<Long> saves = new HashSet<>();
		Set<Long> fouled = new HashSet<>();
		for (List<Instr> code : codes) {
			int n = code.size();
			for (int i = 0; i < n; i++) {
				Instr in = code.get(i);
				if (in.op != Instruction.GC_PREFIX) {
					continue;
				}
				if (in.sub == Instruction.STRUCT_GET || in.sub == 0x03 || in.sub == 0x04) {
					Instr next = i + 1 < n ? code.get(i + 1) : null;
					if (next == null || next.op != Instruction.SET_GLOBAL || next.a != global) {
						fouled.add(heapKey(in.a, in.b));
					}
				}
				else if (in.sub == Instruction.STRUCT_SET) {
					Instr prev = i > 0 ? code.get(i - 1) : null;
					if (prev != null && prev.op == Instruction.GET_GLOBAL && prev.a == global) {
						saves.add(heapKey(in.a, in.b));
					}
				}
			}
		}
		List<Long> keys = new ArrayList<>(saves);
		keys.removeAll(fouled);
		keys.sort(Long::compare);
		Map<Long, Integer> slots = new HashMap<>();
		for (int i = 0; i < keys.size(); i++) {
			slots.put(keys.get(i), i);
		}
		return slots;
	}

	private static long heapKey(long type, long field) {
		return (type << 32) | (field & 0xffffffffL);
	}

	/** The whole module's facts: each function's three, and what follows its calls. */
	private static final class Program {

		private final Fn[] fns;

		private final int imported;

		private final int total;

		private final List<Integer> roots;

		/** Per function: may read the global before writing it. */
		private final boolean[] reads;

		/** Per function: may return without writing it. */
		private final boolean[] passes;

		/** Per function: may throw without writing it. */
		private final boolean[] throwsThrough;

		/** Per function: the global is live after it returns. */
		private final boolean[] liveOut;

		/** Per function: the global is live where an exception it throws is caught. */
		private final boolean[] liveThrown;

		/** Per function: the defined functions calling it. */
		private final List<List<Integer>> callers;

		/** The heap save slots some live restore reads, across every function. */
		private final BitSet heapLive;

		/** Whether the last round marked a heap slot. */
		private boolean heapGrew;

		Program(Fn[] fns, int imported, int total, List<Integer> roots, int heapSlotCount) {
			this.fns = fns;
			this.imported = imported;
			this.total = total;
			this.roots = roots;
			this.reads = new boolean[total];
			this.passes = new boolean[total];
			this.throwsThrough = new boolean[total];
			this.liveOut = new boolean[total];
			this.liveThrown = new boolean[total];
			this.callers = new ArrayList<>(total);
			this.heapLive = new BitSet(heapSlotCount);
			for (int f = 0; f < total; f++) {
				this.callers.add(new ArrayList<>(0));
			}
			for (int d = 0; d < fns.length; d++) {
				for (int callee : fns[d].callees()) {
					this.callers.get(callee).add(this.imported + d);
				}
			}
			// A host function may return, or throw, without touching the global.
			for (int f = 0; f < imported; f++) {
				this.passes[f] = true;
				this.throwsThrough[f] = true;
			}
		}

		boolean liveOut(int f) {
			return this.liveOut[f];
		}

		/** Solves the facts, growing the saves that read from none. */
		void solve() {
			boolean[] dirty = new boolean[this.fns.length];
			Arrays.fill(dirty, true);
			while (true) {
				summarize(dirty);
				propagate();
				Arrays.fill(dirty, false);
				this.heapGrew = false;
				boolean grew = false;
				for (int d = 0; d < this.fns.length; d++) {
					if (this.fns[d].markLiveRestores(this, this.imported + d)) {
						dirty[d] = true;
						grew = true;
					}
				}
				if (!grew) {
					return;
				}
				if (this.heapGrew) {
					// Every function with a save of the slot reads the global now.
					Arrays.fill(dirty, true);
				}
			}
		}

		// The three facts of every function, least fixed point over the call graph; a
		// host
		// function reads the global where an export may.
		private void summarize(boolean[] dirty) {
			ArrayDeque<Integer> work = new ArrayDeque<>();
			boolean[] queued = new boolean[this.fns.length];
			for (int d = 0; d < this.fns.length; d++) {
				if (dirty[d]) {
					work.add(d);
					queued[d] = true;
				}
			}
			while (true) {
				while (!work.isEmpty()) {
					int d = work.poll();
					queued[d] = false;
					int f = this.imported + d;
					boolean[] facts = this.fns[d].summary(this);
					if (facts[0] != this.reads[f] || facts[1] != this.passes[f] || facts[2] != this.throwsThrough[f]) {
						this.reads[f] |= facts[0];
						this.passes[f] |= facts[1];
						this.throwsThrough[f] |= facts[2];
						enqueueCallers(f, work, queued);
					}
				}
				boolean external = false;
				for (int root : this.roots) {
					external |= root >= 0 && root < this.total && this.reads[root];
				}
				if (external) {
					// What an entry leaves another entry, run next, reads.
					for (int root : this.roots) {
						if (root >= this.imported && root < this.total) {
							this.liveOut[root] = true;
							this.liveThrown[root] = true;
						}
					}
				}
				if (!external || this.imported == 0 || this.reads[0]) {
					return;
				}
				for (int f = 0; f < this.imported; f++) {
					this.reads[f] = true;
					enqueueCallers(f, work, queued);
				}
			}
		}

		private void enqueueCallers(int f, ArrayDeque<Integer> work, boolean[] queued) {
			for (int caller : this.callers.get(f)) {
				int d = caller - this.imported;
				if (!queued[d]) {
					queued[d] = true;
					work.add(d);
				}
			}
		}

		// Every body's liveness, and what is live after each call handed to its callee,
		// to a fixed point.
		private void propagate() {
			ArrayDeque<Integer> work = new ArrayDeque<>();
			boolean[] queued = new boolean[this.fns.length];
			for (int d = 0; d < this.fns.length; d++) {
				work.add(d);
				queued[d] = true;
			}
			while (!work.isEmpty()) {
				int d = work.poll();
				queued[d] = false;
				int f = this.imported + d;
				Fn fn = this.fns[d];
				fn.liveness(this, this.liveOut[f], this.liveThrown[f]);
				for (int i = 0; i < fn.n; i++) {
					byte kind = fn.kind[i];
					if (kind != CALL && kind != TAIL_CALL) {
						continue;
					}
					int callee = fn.arg[i];
					if (callee < this.imported) {
						continue;
					}
					boolean out = kind == CALL ? fn.normalAfter(i, this.liveOut[f]) : this.liveOut[f];
					boolean thrown = kind == CALL ? fn.thrownAfter(i, this.liveThrown[f]) : this.liveThrown[f];
					boolean grew = false;
					if (out && !this.liveOut[callee]) {
						this.liveOut[callee] = true;
						grew = true;
					}
					if (thrown && !this.liveThrown[callee]) {
						this.liveThrown[callee] = true;
						grew = true;
					}
					int cd = callee - this.imported;
					if (grew && !queued[cd]) {
						queued[cd] = true;
						work.add(cd);
					}
				}
			}
		}

	}

	/** One body: its instructions as a flow graph, and the global's facts on it. */
	private static final class Fn {

		/** Per instruction: its opcode and its byte span in the code entry. */
		private final int[] op;

		private final int[] start;

		private final int[] end;

		private final int instructions;

		/**
		 * The nodes that are instructions: the body's, then those of its landings again,
		 * as an exception passes them.
		 */
		private final int n;

		/** Per node, the next one standing for the same instruction, or -1. */
		private int[] again;

		/** Per node, what it does to the global. */
		private byte[] kind;

		/**
		 * Per node: the callee of a call, the slot of a save or a restore, the try node
		 * of a {@code try_table}.
		 */
		private int[] arg;

		/** The normal successors, as instruction indices or {@link #EXIT}. */
		private final int[] succStart;

		private final int[] succ;

		/** Per node: its exceptional successor, a try node, THROWN or NONE. */
		private int[] thrown;

		/**
		 * Per try node: the catch targets, and the next try node out or THROWN or NONE.
		 */
		private final int[] catchStart;

		private final int[] catchTarget;

		private final int[] outer;

		private final int tries;

		/** Per node, the nodes it is a successor of. */
		private int[] predStart = new int[0];

		private int[] pred = new int[0];

		/** Per node: the global is live where it starts. */
		private final boolean[] live;

		/** The save slots whose saves read: a restore of theirs is live. */
		private final BitSet readSlots = new BitSet();

		/** The save slots of this body. */
		private final BitSet slots = new BitSet();

		/** Per instruction: a store of G writing back the value G held. */
		private final boolean[] same;

		/** The module's heap save slots: (type, field) to its id. */
		private final Map<Long, Integer> heapSlots;

		Fn(List<Instr> code, int global, Map<Long, Integer> heapSlots, List<Landing> landings) {
			this.heapSlots = heapSlots;
			int n = code.size();
			this.instructions = n;
			this.again = new int[n];
			Arrays.fill(this.again, -1);
			this.op = new int[n];
			this.start = new int[n];
			this.end = new int[n];
			for (int i = 0; i < n; i++) {
				Instr in = code.get(i);
				this.op[i] = in.op;
				this.start[i] = in.start;
				this.end[i] = in.end;
			}
			this.kind = new byte[n];
			this.arg = new int[n];
			this.thrown = new int[n];
			Arrays.fill(this.thrown, NONE);
			this.same = new boolean[n];
			// The save slots: a local written only by `global.get G; local.set S`, read
			// only by `local.get S; global.set G`.
			BitSet written = new BitSet();
			BitSet foul = new BitSet();
			int locals = 0;
			for (int i = 0; i < n; i++) {
				Instr in = code.get(i);
				int local = (int) in.a;
				if (in.op == Instruction.SET_LOCAL || in.op == Instruction.TEE_LOCAL
						|| in.op == Instruction.GET_LOCAL) {
					locals = Math.max(locals, local + 1);
				}
				switch (in.op) {
					case Instruction.SET_LOCAL -> {
						written.set(local);
						if (i == 0 || !isGlobal(code.get(i - 1), Instruction.GET_GLOBAL, global)) {
							foul.set(local);
						}
					}
					// `global.get G; local.tee S; global.set G`: a save whose store of G
					// writes back what G held.
					case Instruction.TEE_LOCAL -> {
						if (i > 0 && isGlobal(code.get(i - 1), Instruction.GET_GLOBAL, global) && i + 1 < n
								&& isGlobal(code.get(i + 1), Instruction.SET_GLOBAL, global)) {
							written.set(local);
						}
						else {
							foul.set(local);
						}
					}
					case Instruction.GET_LOCAL -> {
						if (i + 1 >= n || !isGlobal(code.get(i + 1), Instruction.SET_GLOBAL, global)) {
							foul.set(local);
						}
					}
					default -> {
					}
				}
			}
			written.andNot(foul);
			this.slots.or(written);
			// Successors, with the control stack: a branch to a loop continues at the
			// loop, to anything else at its end, past the outermost at the body's end.
			Ints starts = new Ints();
			Ints targets = new Ints();
			int[] openers = new int[16];
			int depth = 0;
			int[] tryOf = new int[16];
			int tryDepth = 0;
			int tryCount = 0;
			Ints catchStarts = new Ints();
			Ints catchTargets = new Ints();
			Ints outers = new Ints();
			for (int i = 0; i < n; i++) {
				Instr in = code.get(i);
				starts.add(targets.size());
				int innermostTry = tryDepth == 0 ? THROWN : TRY - tryOf[tryDepth - 1];
				switch (in.op) {
					case Instruction.BLOCK, Instruction.LOOP, Instruction.IF, Instruction.TRY_TABLE -> {
						targets.add(i + 1);
						if (in.op == Instruction.IF) {
							targets.add(in.elseIndex >= 0 ? in.elseIndex + 1 : in.match);
						}
						if (in.op == Instruction.TRY_TABLE) {
							// Its catches resolve outside it, against the labels around
							// it.
							catchStarts.add(catchTargets.size());
							boolean all = false;
							for (Catch c : java.util.Objects.requireNonNull(in.catches)) {
								catchTargets.add(target(code, openers, depth, c.label()));
								all |= c.kind() == 0x02 || c.kind() == 0x03;
							}
							outers.add(all ? NONE : innermostTry);
							this.kind[i] = REGION;
							this.arg[i] = tryCount;
							if (tryDepth == tryOf.length) {
								tryOf = Arrays.copyOf(tryOf, tryDepth * 2);
							}
							tryOf[tryDepth++] = tryCount++;
						}
						if (depth == openers.length) {
							openers = Arrays.copyOf(openers, depth * 2);
						}
						openers[depth++] = i;
					}
					case Instruction.ELSE -> targets.add(code.get(in.match).match);
					case Instruction.END -> {
						if (depth > 0) {
							int opener = openers[--depth];
							if (code.get(opener).op == Instruction.TRY_TABLE) {
								tryDepth--;
							}
						}
						targets.add(i + 1 < n ? i + 1 : EXIT);
					}
					case Instruction.BR -> targets.add(target(code, openers, depth, (int) in.a));
					case Instruction.BR_IF, Instruction.BR_ON_NULL, Instruction.BR_ON_NON_NULL -> {
						targets.add(i + 1);
						targets.add(target(code, openers, depth, (int) in.a));
					}
					case Instruction.BR_TABLE -> {
						for (int label : java.util.Objects.requireNonNull(in.labels)) {
							targets.add(target(code, openers, depth, label));
						}
					}
					case Instruction.RETURN -> targets.add(EXIT);
					case Instruction.UNREACHABLE -> this.kind[i] = STOP;
					case Instruction.THROW, Instruction.THROW_REF -> {
						this.kind[i] = THROW;
						this.thrown[i] = innermostTry;
					}
					case Instruction.CALL -> {
						this.kind[i] = CALL;
						this.arg[i] = (int) in.a;
						this.thrown[i] = innermostTry;
						targets.add(i + 1);
					}
					case Instruction.RETURN_CALL -> {
						this.kind[i] = TAIL_CALL;
						this.arg[i] = (int) in.a;
					}
					case Instruction.GET_GLOBAL -> {
						targets.add(i + 1);
						if (in.a == global) {
							Instr next = i + 1 < n ? code.get(i + 1) : null;
							if (next != null && isGlobal(next, Instruction.SET_GLOBAL, global)) {
								// G written back as it was: neither reads nor writes.
								this.same[i + 1] = true;
							}
							else if (next != null
									&& (next.op == Instruction.SET_LOCAL || next.op == Instruction.TEE_LOCAL)
									&& this.slots.get((int) next.a)) {
								this.kind[i] = SAVE;
								this.arg[i] = (int) next.a;
								if (next.op == Instruction.TEE_LOCAL) {
									this.same[i + 2] = true;
								}
							}
							else {
								int heap = next != null && next.op == Instruction.GC_PREFIX
										&& next.sub == Instruction.STRUCT_SET ? heapSlot(next.a, next.b) : -1;
								if (heap >= 0) {
									this.kind[i] = SAVE;
									this.arg[i] = -1 - heap;
								}
								else {
									this.kind[i] = USE;
								}
							}
						}
					}
					case Instruction.SET_GLOBAL -> {
						targets.add(i + 1);
						if (in.a == global && !this.same[i]) {
							Instr prev = i > 0 ? code.get(i - 1) : null;
							boolean restore = prev != null && prev.op == Instruction.GET_LOCAL
									&& this.slots.get((int) prev.a);
							int restoreLocal = restore ? (int) java.util.Objects.requireNonNull(prev).a : 0;
							int heap = !restore && prev != null && prev.op == Instruction.GC_PREFIX
									&& (prev.sub == Instruction.STRUCT_GET || prev.sub == 0x03 || prev.sub == 0x04)
											? heapSlot(prev.a, prev.b) : -1;
							this.kind[i] = restore || heap >= 0 ? RESTORE : DEF;
							this.arg[i] = restore ? restoreLocal : heap >= 0 ? -1 - heap : 0;
						}
					}
					default -> {
						if (in.op == Instruction.GC_PREFIX && in.isCastBranch()) {
							targets.add(i + 1);
							targets.add(target(code, openers, depth, (int) in.a));
						}
						else {
							targets.add(i + 1);
						}
					}
				}
			}
			starts.add(targets.size());
			catchStarts.add(catchTargets.size());
			int slot = locals;
			for (Landing landing : landings) {
				slot = split(landing, slot, starts, targets, catchStarts, catchTargets, outers);
			}
			int nodes = this.kind.length;
			this.n = nodes;
			this.succStart = starts.toArray();
			this.succ = targets.toArray();
			this.catchStart = catchStarts.toArray();
			this.catchTarget = catchTargets.toArray();
			this.outer = outers.toArray();
			this.tries = this.outer.length;
			for (int[] to : new int[][] { this.thrown, this.outer }) {
				for (int v = 0; v < to.length; v++) {
					to[v] = to[v] <= TRY ? nodes + TRY - to[v] : to[v];
				}
			}
			this.live = new boolean[nodes + this.tries];
			predecessors();
		}

		// Gives an exception its own way through a landing: every node of it again, going
		// on where those do but for the question behind them, which sends the one way to
		// its label and the other to the throw_ref. The landings in it have both their
		// ways already, each part of either way here. Answers the next free slot: a slot
		// whose saves and restores are all here holds two values that do not meet.
		private int split(Landing landing, int slot, Ints starts, Ints targets, Ints catchStarts, Ints catchTargets,
				Ints outers) {
			int first = this.kind.length;
			int tries = outers.size();
			List<Integer> here = new ArrayList<>();
			Map<Integer, Integer> copies = new HashMap<>();
			Map<Integer, Integer> regions = new LinkedHashMap<>();
			Map<Integer, Integer> slots = new HashMap<>();
			for (int i = landing.end(); i <= landing.branch(); i++) {
				for (int v = i; v >= 0; v = this.again[v]) {
					copies.put(v, first + here.size());
					here.add(v);
					if (this.kind[v] == REGION) {
						regions.put(this.arg[v], tries + regions.size());
					}
					else if (saves(v)) {
						slots.put(this.arg[v], NONE);
					}
				}
			}
			int nodes = first + here.size();
			if (nodes > WAYS * this.instructions) {
				return slot;
			}
			for (int v = 0; v < first; v++) {
				if (saves(v) && !copies.containsKey(v)) {
					slots.remove(this.arg[v]);
				}
			}
			for (Map.Entry<Integer, Integer> own : slots.entrySet()) {
				own.setValue(slot++);
			}
			this.kind = Arrays.copyOf(this.kind, nodes);
			this.arg = Arrays.copyOf(this.arg, nodes);
			this.thrown = Arrays.copyOf(this.thrown, nodes);
			this.again = Arrays.copyOf(this.again, nodes);
			int instruction = landing.end();
			for (int v : here) {
				int copy = copies.getOrDefault(v, v);
				instruction = v < this.instructions ? v : instruction;
				this.kind[copy] = this.kind[v];
				this.arg[copy] = this.kind[v] == REGION ? regions.getOrDefault(this.arg[v], 0)
						: saves(v) ? slots.getOrDefault(this.arg[v], this.arg[v]) : this.arg[v];
				this.thrown[copy] = way(this.thrown[v], regions);
				for (int s = starts.get(v); s < starts.get(v + 1); s++) {
					targets.add(copies.getOrDefault(targets.get(s), targets.get(s)));
				}
				starts.add(targets.size());
				if (this.again[v] >= 0) {
					this.again[copy] = copies.getOrDefault(this.again[v], NONE);
				}
				else {
					this.again[v] = copies.getOrDefault(instruction, NONE);
					this.again[copy] = NONE;
				}
			}
			for (int question : new int[] { landing.branch(), copies.getOrDefault(landing.branch(), 0) }) {
				int next = starts.get(question);
				boolean normal = question == landing.branch();
				targets.set(normal ? next : next + 1, targets.get(normal ? next + 1 : next));
			}
			for (int region : regions.keySet()) {
				for (int c = catchStarts.get(region); c < catchStarts.get(region + 1); c++) {
					catchTargets.add(copies.getOrDefault(catchTargets.get(c), catchTargets.get(c)));
				}
				catchStarts.add(catchTargets.size());
				outers.add(way(outers.get(region), regions));
			}
			for (int c = 0; c < catchTargets.size(); c++) {
				if (catchTargets.get(c) == landing.end()) {
					catchTargets.set(c, first);
				}
			}
			return slot;
		}

		// Whether the node is a save or a restore of a local's.
		private boolean saves(int v) {
			return (this.kind[v] == SAVE || this.kind[v] == RESTORE) && this.arg[v] >= 0;
		}

		private static int way(int to, Map<Integer, Integer> regions) {
			return to <= TRY ? TRY - regions.getOrDefault(TRY - to, TRY - to) : to;
		}

		private static boolean isGlobal(Instr in, int op, int global) {
			return in.op == op && in.a == global;
		}

		private int heapSlot(long type, long field) {
			Integer id = this.heapSlots.get(heapKey(type, field));
			return id == null ? -1 : id;
		}

		// Whether the save or restore slot numbered `slot` holds a value something reads.
		private boolean slotLive(Program p, int slot) {
			return slot >= 0 ? this.readSlots.get(slot) : p.heapLive.get(-slot - 1);
		}

		// The instruction a branch to `label` continues at.
		private static int target(List<Instr> code, int[] openers, int depth, int label) {
			if (label >= depth) {
				return code.size() - 1;
			}
			int opener = openers[depth - 1 - label];
			Instr in = code.get(opener);
			return in.op == Instruction.LOOP ? opener : in.match;
		}

		private void predecessors() {
			int nodes = this.n + this.tries;
			int[] count = new int[nodes + 1];
			for (int i = 0; i < this.n; i++) {
				for (int s = this.succStart[i]; s < this.succStart[i + 1]; s++) {
					if (this.succ[s] >= 0) {
						count[this.succ[s]]++;
					}
				}
				if (this.thrown[i] >= this.n) {
					count[this.thrown[i]]++;
				}
			}
			for (int t = 0; t < this.tries; t++) {
				for (int c = this.catchStart[t]; c < this.catchStart[t + 1]; c++) {
					count[this.catchTarget[c]]++;
				}
				if (this.outer[t] >= this.n) {
					count[this.outer[t]]++;
				}
			}
			int[] start = new int[nodes + 1];
			for (int v = 0; v < nodes; v++) {
				start[v + 1] = start[v] + count[v];
			}
			int[] fill = Arrays.copyOf(start, nodes);
			int[] preds = new int[start[nodes]];
			for (int i = 0; i < this.n; i++) {
				for (int s = this.succStart[i]; s < this.succStart[i + 1]; s++) {
					if (this.succ[s] >= 0) {
						preds[fill[this.succ[s]]++] = i;
					}
				}
				if (this.thrown[i] >= this.n) {
					preds[fill[this.thrown[i]]++] = i;
				}
			}
			for (int t = 0; t < this.tries; t++) {
				for (int c = this.catchStart[t]; c < this.catchStart[t + 1]; c++) {
					preds[fill[this.catchTarget[c]]++] = this.n + t;
				}
				if (this.outer[t] >= this.n) {
					preds[fill[this.outer[t]]++] = this.n + t;
				}
			}
			this.predStart = start;
			this.pred = preds;
		}

		List<Integer> callees() {
			List<Integer> out = new ArrayList<>();
			for (int i = 0; i < this.n; i++) {
				if (this.kind[i] == CALL || this.kind[i] == TAIL_CALL) {
					out.add(this.arg[i]);
				}
			}
			return out;
		}

		/**
		 * The three facts from the body's start: may it read the global before writing
		 * it, return without writing it, throw without writing it.
		 */
		boolean[] summary(Program p) {
			boolean[] facts = new boolean[3];
			if (this.n == 0) {
				return facts;
			}
			int nodes = this.n + this.tries;
			boolean[] clean = new boolean[nodes];
			int[] stack = new int[nodes];
			int top = 0;
			clean[0] = true;
			stack[top++] = 0;
			while (top > 0) {
				int v = stack[--top];
				if (v >= this.n) {
					int t = v - this.n;
					for (int c = this.catchStart[t]; c < this.catchStart[t + 1]; c++) {
						top = reach(this.catchTarget[c], clean, stack, top);
					}
					if (this.outer[t] == THROWN) {
						facts[2] = true;
					}
					else if (this.outer[t] >= 0) {
						top = reach(this.outer[t], clean, stack, top);
					}
					continue;
				}
				boolean normal = true;
				boolean exceptional = false;
				switch (this.kind[v]) {
					case USE -> facts[0] = true;
					case SAVE -> facts[0] |= slotLive(p, this.arg[v]);
					case DEF, RESTORE, STOP -> normal = false;
					case CALL -> {
						int g = this.arg[v];
						facts[0] |= p.reads[g];
						normal = p.passes[g];
						exceptional = p.throwsThrough[g];
					}
					case TAIL_CALL -> {
						int g = this.arg[v];
						facts[0] |= p.reads[g];
						facts[1] |= p.passes[g];
						facts[2] |= p.throwsThrough[g];
						normal = false;
					}
					case THROW -> {
						normal = false;
						exceptional = true;
					}
					default -> {
					}
				}
				if (exceptional) {
					if (this.thrown[v] == THROWN) {
						facts[2] = true;
					}
					else if (this.thrown[v] >= 0) {
						top = reach(this.thrown[v], clean, stack, top);
					}
				}
				if (normal) {
					for (int s = this.succStart[v]; s < this.succStart[v + 1]; s++) {
						int w = this.succ[s];
						if (w == EXIT) {
							facts[1] = true;
						}
						else {
							top = reach(w, clean, stack, top);
						}
					}
				}
			}
			return facts;
		}

		private static int reach(int v, boolean[] clean, int[] stack, int top) {
			if (!clean[v]) {
				clean[v] = true;
				stack[top++] = v;
			}
			return top;
		}

		/** The global's liveness at every node, given what follows the function. */
		void liveness(Program p, boolean out, boolean thrownOut) {
			int nodes = this.n + this.tries;
			Arrays.fill(this.live, false);
			boolean[] queued = new boolean[nodes];
			int[] queue = new int[nodes];
			int head = 0;
			int size = 0;
			for (int v = nodes - 1; v >= 0; v--) {
				queue[size++] = v;
				queued[v] = true;
			}
			while (size > 0) {
				int v = queue[head];
				head = (head + 1) % nodes;
				size--;
				queued[v] = false;
				boolean now = liveAt(v, p, out, thrownOut);
				if (now && !this.live[v]) {
					this.live[v] = true;
					for (int q = this.predStart[v]; q < this.predStart[v + 1]; q++) {
						int u = this.pred[q];
						if (!queued[u]) {
							queued[u] = true;
							queue[(head + size) % nodes] = u;
							size++;
						}
					}
				}
			}
		}

		private boolean liveAt(int v, Program p, boolean out, boolean thrownOut) {
			if (v >= this.n) {
				int t = v - this.n;
				for (int c = this.catchStart[t]; c < this.catchStart[t + 1]; c++) {
					if (this.live[this.catchTarget[c]]) {
						return true;
					}
				}
				return this.outer[t] == THROWN ? thrownOut : this.outer[t] >= 0 && this.live[this.outer[t]];
			}
			return switch (this.kind[v]) {
				case USE -> true;
				case SAVE -> slotLive(p, this.arg[v]) || normalAfter(v, out);
				case DEF, RESTORE, STOP -> false;
				case CALL -> {
					int g = this.arg[v];
					yield p.reads[g] || p.passes[g] && normalAfter(v, out)
							|| p.throwsThrough[g] && thrownAfter(v, thrownOut);
				}
				case TAIL_CALL -> {
					int g = this.arg[v];
					yield p.reads[g] || p.passes[g] && out || p.throwsThrough[g] && thrownOut;
				}
				case THROW -> thrownAfter(v, thrownOut);
				default -> normalAfter(v, out);
			};
		}

		boolean normalAfter(int v, boolean out) {
			for (int s = this.succStart[v]; s < this.succStart[v + 1]; s++) {
				int w = this.succ[s];
				if (w == EXIT ? out : this.live[w]) {
					return true;
				}
			}
			return false;
		}

		boolean thrownAfter(int v, boolean thrownOut) {
			int t = this.thrown[v];
			return t == THROWN ? thrownOut : t >= 0 && this.live[t];
		}

		/**
		 * Marks the save slots one of whose restores is live.
		 * @return whether a slot was marked
		 */
		boolean markLiveRestores(Program p, int self) {
			boolean grew = false;
			for (int i = 0; i < this.n; i++) {
				if (this.kind[i] == RESTORE && !slotLive(p, this.arg[i]) && normalAfter(i, p.liveOut[self])) {
					int slot = this.arg[i];
					if (slot >= 0) {
						this.readSlots.set(slot);
					}
					else {
						p.heapLive.set(-slot - 1);
						p.heapGrew = true;
					}
					grew = true;
				}
			}
			return grew;
		}

		/**
		 * The body without its dead stores, or the entry itself when it has none; read
		 * off the liveness the program's solution left.
		 */
		byte[] rewrite(byte[] entry, boolean out, Program p) {
			int n = this.instructions;
			boolean[] gone = new boolean[n];
			boolean[] dropped = new boolean[n];
			boolean[] teeToSet = new boolean[n];
			boolean any = false;
			for (int i = 0; i < this.instructions; i++) {
				byte k = this.kind[i];
				if (k != DEF && k != RESTORE || liveBehind(i, out)) {
					continue;
				}
				if (k == RESTORE) {
					if (this.arg[i] >= 0) {
						gone[i - 1] = true;
						gone[i] = true;
					}
					else {
						// The field's load stays, its store becomes a drop.
						dropped[i] = true;
					}
					any = true;
				}
				else if (k == DEF) {
					int before = this.op[i - 1];
					if (pure(before) && !gone[i - 1]) {
						gone[i - 1] = true;
						gone[i] = true;
					}
					else if (before == Instruction.TEE_LOCAL) {
						// The value went on to the store alone: the tee is a set.
						teeToSet[i - 1] = true;
						gone[i] = true;
					}
					else {
						dropped[i] = true;
					}
					any = true;
				}
			}
			for (int i = 0; i < n; i++) {
				if (this.same[i]) {
					// The store goes, with the read right before it; behind a save's tee,
					// the tee becomes the save's set (which goes too where nothing reads
					// it).
					gone[i] = true;
					if (this.op[i - 1] == Instruction.GET_GLOBAL) {
						gone[i - 1] = true;
					}
					else {
						teeToSet[i - 1] = true;
					}
					any = true;
				}
			}
			for (int i = 0; i < n; i++) {
				if (this.kind[i] == SAVE && !holdsLive(i, p)) {
					gone[i] = true;
					if (this.arg[i] >= 0) {
						gone[i + 1] = true;
						teeToSet[i + 1] = false;
					}
					else {
						// The field's store stays as the drop of its reference.
						dropped[i + 1] = true;
					}
					any = true;
				}
			}
			if (!any) {
				return entry;
			}
			ByteArrayOutputStream bytes = new UnsynchronizedByteArrayOutputStream();
			int copied = 0;
			for (int i = 0; i < n; i++) {
				if (gone[i] || dropped[i]) {
					bytes.write(entry, copied, this.start[i] - copied);
					if (dropped[i]) {
						bytes.write(Instruction.DROP);
					}
					copied = this.end[i];
				}
				else if (teeToSet[i]) {
					bytes.write(entry, copied, this.start[i] - copied);
					bytes.write(Instruction.SET_LOCAL);
					copied = this.start[i] + 1;
				}
			}
			bytes.write(entry, copied, entry.length - copied);
			return bytes.toByteArray();
		}

		// Whether the global is live behind the instruction, on one of its ways.
		private boolean liveBehind(int i, boolean out) {
			for (int v = i; v >= 0; v = this.again[v]) {
				if (normalAfter(v, out)) {
					return true;
				}
			}
			return false;
		}

		// Whether something reads what the save at i holds, on one of its ways.
		private boolean holdsLive(int i, Program p) {
			for (int v = i; v >= 0; v = this.again[v]) {
				if (slotLive(p, this.arg[v])) {
					return true;
				}
			}
			return false;
		}

		// One instruction pushing a value and reading nothing a store changes.
		private static boolean pure(int op) {
			return op == 0xD0 || op == Instruction.I32_CONST || op == 0x42 || op == 0x43 || op == 0x44
					|| op == Instruction.GET_LOCAL || op == Instruction.GET_GLOBAL;
		}

	}

	/** A growable list of ints. */
	private static final class Ints {

		private int[] values = new int[16];

		private int size;

		void add(int value) {
			if (this.size == this.values.length) {
				this.values = Arrays.copyOf(this.values, this.size * 2);
			}
			this.values[this.size++] = value;
		}

		int get(int index) {
			return this.values[index];
		}

		void set(int index, int value) {
			this.values[index] = value;
		}

		int size() {
			return this.size;
		}

		int[] toArray() {
			return Arrays.copyOf(this.values, this.size);
		}

	}

}
