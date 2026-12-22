package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import am.ik.wasm.WasmCodeModel.Body;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.StructType;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A ladder is what a dispatcher over function values and a table over keys are written
 * as: blocks opened one inside the other, a selector in the innermost that branches to
 * them, an arm behind each block's {@code end}. Two things its arms repeat go.
 *
 * <p>
 * <b>What the arms read first is read once.</b> The reads most arms begin with -- a
 * local, or a field of a local behind a cast the function has made of it already -- are
 * written once in front of the blocks, and the blocks hand the values in and on: each
 * takes a block type of those values for its parameters and its results, the blocks of
 * the selector as well, so a branch of the selector carries them to its arm. An arm that
 * began with the reads goes on without them, where a transfer ends it and branches alone
 * come to it; any other arm goes on as it was, the values under what it pushes, which the
 * transfer ending it leaves behind.
 *
 * <p>
 * <b>An arm the same instructions as an earlier one is that one.</b> Whatever names its
 * block -- the selector, an arm that selects again -- names the earlier arm's, and its
 * instructions go; its block, which nothing names any more, is
 * {@link WasmUntargetedBlocks}' to take. An arm stays where a branch cannot name the kept
 * arm's block in its place, where something runs into it, and behind the outermost block,
 * where its transfer ends the block the ladder stands in.
 *
 * <p>
 * Neither changes what a program does. A read that moves is a {@code local.get} of a
 * local the selector does not write, or a {@code struct.get} behind a {@code ref.cast} to
 * a type the same local was cast to in front of the ladder and never written since: no
 * effect, no trap, the same value in front of the selector as behind it. A selector is
 * read only where it is simple enough to follow -- reads, constants, arithmetic, tests,
 * blocks taking nothing, branches with nothing left under them -- and every other ladder
 * stays as it is; an arm that only selects again and writes no local, a page's table
 * behind the table of the pages, is followed as the selector is. A ladder is rewritten
 * where it shrinks by more than its blocks could grow, a block type's index being one
 * byte or two.
 */
public final class WasmLadderArms {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	// A round rewrites the ladders no rewritten ladder holds; the ones inside an arm
	// are the next round's.
	private static final int ROUNDS = 4;

	// The most reads moved in front of a ladder.
	private static final int MAX_READS = 12;

	// What a ladder must shrink by beyond a byte a block: the block type's own entry.
	private static final int TYPE_ENTRY = 12;

	private WasmLadderArms() {
	}

	/**
	 * Rewrites every ladder the rules above allow.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module with those ladders rewritten; the input itself when none is
	 */
	public static byte[] rewrite(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (typeSec == null || functionSec == null || codeSec == null) {
			return module;
		}
		int[] defTypeIdx = WasmSections.parseFunctionSection(functionSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		int bodies = entries.size();
		if (bodies != defTypeIdx.length) {
			return module;
		}
		byte[] typePayload = typeSec.payload();
		boolean changed = false;
		for (int round = 0; round < ROUNDS; round++) {
			TypeSection types = WasmCodeModel.parseTypeSection(typePayload);
			List<byte[]> current = entries;
			@Nullable Edits[] plans = new @Nullable Edits[bodies];
			WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
				try {
					if (types.types().get(defTypeIdx[d]) instanceof FuncType type) {
						plans[d] = new Planner(current.get(d), types, type.params()).plan();
					}
				}
				catch (RuntimeException ex) {
					// A body outside the code model's subset stays as it is.
				}
			});
			// The block types, numbered in the bodies' order: what one thread answers.
			Map<FuncType, Integer> typeIndex = new HashMap<>();
			for (int t = types.count() - 1; t >= 0; t--) {
				if (types.types().get(t) instanceof FuncType ft && types.groupSize()[types.groupOf()[t]] == 1) {
					typeIndex.put(ft, t);
				}
			}
			List<FuncType> added = new ArrayList<>();
			boolean any = false;
			for (int d = 0; d < bodies; d++) {
				@Nullable Edits edits = plans[d];
				if (edits == null) {
					continue;
				}
				any = true;
				for (FuncType wanted : edits.retype.values()) {
					if (!typeIndex.containsKey(wanted)) {
						typeIndex.put(wanted, types.count() + added.size());
						added.add(wanted);
					}
				}
			}
			if (!any) {
				break;
			}
			Object[] done = new Object[bodies];
			WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
				@Nullable Edits edits = plans[d];
				done[d] = edits == null ? current.get(d) : edits.apply(current.get(d), typeIndex);
			});
			List<byte[]> rewritten = new ArrayList<>(bodies);
			for (int d = 0; d < bodies; d++) {
				rewritten.add((byte[]) done[d]);
			}
			entries = rewritten;
			typePayload = WasmSections.appendTypes(typePayload,
					added.stream().map(WasmCodeModel::encodeFuncType).toList());
			changed = true;
		}
		if (!changed) {
			return module;
		}
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, entries.size());
		for (byte[] entry : entries) {
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(switch (s.id()) {
				case SEC_TYPE -> new Section(SEC_TYPE, typePayload);
				case SEC_CODE -> new Section(SEC_CODE, code.toByteArray());
				default -> s;
			});
		}
		return WasmSections.assemble(rebuilt);
	}

	/** What a body's rewrite is made of, by instruction. */
	private static final class Edits {

		private final List<Instr> code;

		private final boolean[] skip;

		// The reads written in front of an instruction.
		private final Map<Integer, byte[]> insert = new HashMap<>();

		// The blocks that take a block type, in the body's order.
		private final TreeMap<Integer, FuncType> retype = new TreeMap<>();

		// A branch's labels where they change.
		private final Map<Integer, int[]> relabel = new HashMap<>();

		Edits(List<Instr> code) {
			this.code = code;
			this.skip = new boolean[code.size()];
		}

		byte[] apply(byte[] entry, Map<FuncType, Integer> typeIndex) {
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			out.write(entry, 0, this.code.get(0).start);
			for (int i = 0; i < this.code.size(); i++) {
				Instr in = this.code.get(i);
				byte @Nullable [] reads = this.insert.get(i);
				if (reads != null) {
					WasmSections.writeRaw(out, reads);
				}
				if (this.skip[i]) {
					continue;
				}
				@Nullable FuncType type = this.retype.get(i);
				int @Nullable [] labels = this.relabel.get(i);
				if (type != null) {
					out.write(Instruction.BLOCK);
					WasmSections.writeS(out, java.util.Objects.requireNonNull(typeIndex.get(type)));
				}
				else if (labels != null) {
					out.write(in.op);
					if (in.op == Instruction.BR_TABLE) {
						WasmSections.writeU(out, labels.length - 1);
					}
					for (int label : labels) {
						WasmSections.writeU(out, label);
					}
				}
				else {
					out.write(entry, in.start, in.end - in.start);
				}
			}
			return out.toByteArray();
		}

	}

	/** What a selector's regions hold. */
	private static final class Selector {

		// The locals the regions write.
		final BitSet written = new BitSet();

		// Their branches, by instruction.
		final List<Integer> branches = new ArrayList<>();

		// The blocks opened inside them.
		final List<Integer> blocks = new ArrayList<>();

		// The outermost block of the run a branch names, or MAX_VALUE.
		int outermost = Integer.MAX_VALUE;

		void take(Selector other) {
			this.written.or(other.written);
			this.branches.addAll(other.branches);
			this.blocks.addAll(other.blocks);
			this.outermost = Math.min(this.outermost, other.outermost);
		}

	}

	/**
	 * A read an arm begins with: where its bytes end in the code entry, how many
	 * instructions it is, the value's type.
	 */
	private record Read(int end, int instructions, ValType type) {
	}

	/**
	 * An arm: the block it stands behind, its instructions, whether a transfer ends it,
	 * whether it only selects again, and whether branches alone come to it -- what stands
	 * in front of it ends in a transfer.
	 */
	private record Arm(int block, int from, int to, boolean ended, boolean selects, boolean entered) {
	}

	/**
	 * The reads some arms begin with -- where the first of them has them -- and how many
	 * do.
	 */
	private static final class Shared {

		int arms;

		final int at;

		final int bytes;

		final int instructions;

		final List<Read> reads;

		Shared(int at, int bytes, List<Read> reads) {
			this.at = at;
			this.bytes = bytes;
			this.reads = reads;
			int count = 0;
			for (Read read : reads) {
				count += read.instructions();
			}
			this.instructions = count;
		}

	}

	private static final class Planner {

		private final byte[] entry;

		private final TypeSection types;

		private final List<ValType> params;

		private final List<ValType> locals;

		private final List<Instr> code;

		private final int n;

		// The block an instruction stands in, -1 for the body's own.
		private final int[] parent;

		// The last instruction writing a local, by local.
		private final Map<Integer, Integer> lastWrite = new HashMap<>();

		private final Edits edits;

		private boolean planned;

		Planner(byte[] entry, TypeSection types, List<ValType> params) {
			this.entry = entry;
			this.types = types;
			this.params = params;
			Body body = WasmCodeModel.decode(entry, types);
			this.locals = body.locals();
			this.code = body.code();
			this.n = this.code.size();
			this.parent = new int[this.n];
			this.edits = new Edits(this.code);
		}

		@Nullable Edits plan() {
			if (this.n < 8) {
				return null;
			}
			int[] open = new int[16];
			int depth = 0;
			for (int i = 0; i < this.n; i++) {
				Instr in = this.code.get(i);
				if (in.op == Instruction.END && in.match >= 0) {
					depth--;
				}
				this.parent[i] = depth == 0 ? -1 : open[depth - 1];
				if (in.isOpener()) {
					if (depth == open.length) {
						open = java.util.Arrays.copyOf(open, depth * 2);
					}
					open[depth++] = i;
				}
				else if (in.op == Instruction.SET_LOCAL || in.op == Instruction.TEE_LOCAL) {
					this.lastWrite.put((int) in.a, i);
				}
			}
			int i = 0;
			while (i < this.n) {
				if (!bare(i)) {
					i++;
					continue;
				}
				int last = i;
				while (last + 1 < this.n && bare(last + 1)) {
					last++;
				}
				int behind = last > i ? ladder(i, last) : -1;
				i = behind >= 0 ? behind : last + 1;
			}
			return this.planned ? this.edits : null;
		}

		// A block taking nothing and leaving nothing.
		private boolean bare(int i) {
			Instr in = this.code.get(i);
			return in.op == Instruction.BLOCK && in.blockType != null && in.blockType.params().isEmpty()
					&& in.blockType.results().isEmpty();
		}

		/**
		 * Plans the ladder of the blocks {@code first..last}, opened one behind the
		 * other.
		 * @return the instruction behind its last arm, or -1 where nothing is planned
		 */
		private int ladder(int first, int last) {
			Selector selector = new Selector();
			if (!follows(last + 1, this.code.get(last).match, first, last, selector)
					|| selector.outermost == Integer.MAX_VALUE) {
				return -1;
			}
			// An arm that only selects again -- a page's table behind the table of the
			// pages -- is the selector's, and the blocks it names are the ladder's too.
			boolean[] selects = new boolean[last - first + 1];
			int outer = selector.outermost;
			for (int told = last + 1; told > outer;) {
				int from = outer;
				for (int t = told - 1; t >= from; t--) {
					Selector again = new Selector();
					if (follows(this.code.get(t).match + 1, armEnd(t, first), first, last, again)
							&& again.written.isEmpty()) {
						selects[t - first] = true;
						selector.take(again);
					}
				}
				told = from;
				outer = Math.min(outer, selector.outermost);
			}
			// Every stretch behind a block's end, as the body has them.
			List<Arm> arms = new ArrayList<>();
			for (int t = last; t >= outer; t--) {
				int from = this.code.get(t).match + 1;
				int to = armEnd(t, first);
				// The selector ends in a transfer, and so does an arm that selects again.
				arms.add(new Arm(t, from, to, to > from && transfers(this.code.get(to - 1)), selects[t - first],
						arms.isEmpty() || arms.get(arms.size() - 1).ended()));
			}
			// Who names each block: a branch of the selector, of an arm.
			Map<Integer, List<Integer>> namers = new HashMap<>();
			java.util.Set<Integer> held = new java.util.HashSet<>();
			int end = armEnd(outer, first);
			for (int i = last + 1; i < end; i++) {
				Instr in = this.code.get(i);
				if (in.op == Instruction.BR || in.op == Instruction.BR_IF) {
					namers.computeIfAbsent(target(i, (int) in.a), k -> new ArrayList<>()).add(i);
				}
				else if (in.op == Instruction.BR_TABLE) {
					for (int label : java.util.Objects.requireNonNull(in.labels)) {
						List<Integer> list = namers.computeIfAbsent(target(i, label), k -> new ArrayList<>());
						if (list.isEmpty() || list.get(list.size() - 1) != i) {
							list.add(i);
						}
					}
				}
				else if (in.isCastBranch()) {
					held.add(target(i, (int) in.a));
				}
				else if (in.op == Instruction.TRY_TABLE) {
					for (WasmCodeModel.Catch c : java.util.Objects.requireNonNull(in.catches)) {
						held.add(target(i, c.label()));
					}
				}
			}
			@Nullable Shared shared = shared(arms, selector, outer, last);
			// The arms the same as an earlier one, by the block of the one kept.
			Map<Integer, Integer> same = new HashMap<>();
			Map<String, Integer> seen = new HashMap<>();
			boolean[] dropped = new boolean[arms.size()];
			// The arm behind the outermost block stays: its transfer is what ends the
			// block the ladder stands in, whatever that one leaves.
			for (int a = 0; a < arms.size() - 1; a++) {
				Arm arm = arms.get(a);
				// Nothing may run into an arm that goes: what stands in front of it ends
				// in a transfer, as it does itself.
				if (arm.selects() || !arm.ended() || !arm.entered()) {
					continue;
				}
				@Nullable String key = spelled(arm, shared != null && begins(arm, shared));
				if (key == null) {
					continue;
				}
				@Nullable Integer kept = seen.putIfAbsent(key, arm.block());
				// Whoever names the arm's block names the kept one's: a branch a block
				// type or a catch holds stays as it is, and so does one outside the kept
				// arm's block.
				if (kept != null && !held.contains(arm.block()) && named(namers.get(arm.block()), kept)) {
					same.put(arm.block(), kept);
					dropped[a] = true;
				}
			}
			if (shared == null && same.isEmpty()) {
				return -1;
			}
			for (int a = 0; a < arms.size(); a++) {
				Arm arm = arms.get(a);
				if (dropped[a]) {
					for (int i = arm.from(); i < arm.to(); i++) {
						this.edits.skip[i] = true;
					}
				}
				else if (shared != null && begins(arm, shared)) {
					for (int i = arm.from(); i < arm.from() + shared.instructions; i++) {
						this.edits.skip[i] = true;
					}
				}
			}
			for (Map.Entry<Integer, Integer> gone : same.entrySet()) {
				@Nullable List<Integer> branches = namers.get(gone.getKey());
				if (branches == null) {
					continue;
				}
				for (int branch : branches) {
					if (this.edits.skip[branch]) {
						continue;
					}
					Instr in = this.code.get(branch);
					int[] old = in.op == Instruction.BR_TABLE ? java.util.Objects.requireNonNull(in.labels)
							: new int[] { (int) in.a };
					int[] labels = this.edits.relabel.computeIfAbsent(branch, k -> old.clone());
					for (int k = 0; k < old.length; k++) {
						if (target(branch, old[k]) == gone.getKey()) {
							labels[k] = label(branch, gone.getValue());
						}
					}
				}
			}
			if (shared != null) {
				List<ValType> values = new ArrayList<>();
				for (Read read : shared.reads) {
					values.add(read.type());
				}
				FuncType type = new FuncType(List.copyOf(values), List.copyOf(values));
				for (int t = outer; t <= last; t++) {
					this.edits.retype.put(t, type);
				}
				for (int block : selector.blocks) {
					this.edits.retype.put(block, type);
				}
				this.edits.insert.put(outer,
						java.util.Arrays.copyOfRange(this.entry, shared.at, shared.at + shared.bytes));
			}
			this.planned = true;
			return end;
		}

		// Whether every branch naming a block can name `kept` in its place: it stands
		// inside that block.
		private boolean named(@Nullable List<Integer> branches, int kept) {
			if (branches == null) {
				return true;
			}
			for (int branch : branches) {
				boolean inside = false;
				for (int up = this.parent[branch]; up >= 0 && !inside; up = this.parent[up]) {
					inside = up == kept;
				}
				if (!inside) {
					return false;
				}
			}
			return true;
		}

		/**
		 * The reads to write once in front of the ladder, or null where none pays: the
		 * ones that take the most bytes off the arms beginning with them.
		 */
		private @Nullable Shared shared(List<Arm> arms, Selector selector, int outer, int last) {
			// The arm behind the outermost block stands where no block hands the values
			// on: a transfer must end it.
			if (!arms.get(arms.size() - 1).ended()) {
				return null;
			}
			// A branch of an arm to one of the blocks would have to carry the values: an
			// arm that selects again does, any other is not followed.
			for (Arm arm : arms) {
				if (arm.selects()) {
					continue;
				}
				for (int i = arm.from(); i < arm.to(); i++) {
					Instr in = this.code.get(i);
					if (in.op == Instruction.BR || in.op == Instruction.BR_IF || in.isCastBranch()) {
						if (inside(target(i, (int) in.a), outer, last)) {
							return null;
						}
					}
					else if (in.op == Instruction.BR_TABLE) {
						for (int label : java.util.Objects.requireNonNull(in.labels)) {
							if (inside(target(i, label), outer, last)) {
								return null;
							}
						}
					}
					else if (in.op == Instruction.TRY_TABLE) {
						for (WasmCodeModel.Catch c : java.util.Objects.requireNonNull(in.catches)) {
							if (inside(target(i, c.label()), outer, last)) {
								return null;
							}
						}
					}
				}
			}
			Map<String, Shared> candidates = new LinkedHashMap<>();
			Map<Long, Boolean> casts = new HashMap<>();
			for (Arm arm : arms) {
				// An arm something runs into reads what that left, not what stood in
				// front
				// of the ladder.
				if (arm.selects() || !arm.ended() || !arm.entered()) {
					continue;
				}
				List<Read> reads = reads(arm, selector, outer, casts);
				int start = this.code.get(arm.from()).start;
				for (int k = 1; k <= reads.size(); k++) {
					int bytes = reads.get(k - 1).end() - start;
					String key = new String(this.entry, start, bytes, StandardCharsets.ISO_8859_1);
					List<Read> head = reads.subList(0, k);
					candidates.computeIfAbsent(key, x -> new Shared(start, bytes, List.copyOf(head))).arms++;
				}
			}
			@Nullable Shared best = null;
			int bestGain = 0;
			for (Shared candidate : candidates.values()) {
				int gain = (candidate.arms - 1) * candidate.bytes;
				if (gain > bestGain || gain == bestGain && best != null && candidate.bytes > best.bytes) {
					best = candidate;
					bestGain = gain;
				}
			}
			int blocks = last - outer + 1 + selector.blocks.size();
			return best != null && bestGain >= blocks + TYPE_ENTRY ? best : null;
		}

		private static boolean inside(int target, int outer, int last) {
			return target >= outer && target <= last;
		}

		// Whether a transfer ends the arm and it begins with the shared reads: the same
		// bytes are the same instructions.
		private boolean begins(Arm arm, Shared shared) {
			if (arm.selects() || !arm.ended() || !arm.entered() || arm.to() - arm.from() < shared.instructions) {
				return false;
			}
			int start = this.code.get(arm.from()).start;
			if (this.code.get(arm.from() + shared.instructions - 1).end - start != shared.bytes) {
				return false;
			}
			for (int k = 0; k < shared.bytes; k++) {
				if (this.entry[start + k] != this.entry[shared.at + k]) {
					return false;
				}
			}
			return true;
		}

		// The reads an arm begins with that may move in front of the ladder.
		private List<Read> reads(Arm arm, Selector selector, int outer, Map<Long, Boolean> casts) {
			List<Read> reads = new ArrayList<>();
			int i = arm.from();
			while (i < arm.to() && reads.size() < MAX_READS) {
				Instr get = this.code.get(i);
				if (get.op != Instruction.GET_LOCAL || selector.written.get((int) get.a)) {
					break;
				}
				int local = (int) get.a;
				if (i + 2 < arm.to()) {
					Instr cast = this.code.get(i + 1);
					Instr field = this.code.get(i + 2);
					if (cast.op == Instruction.GC_PREFIX && cast.sub == Instruction.REF_CAST && cast.a >= 0
							&& field.op == Instruction.GC_PREFIX && field.sub == Instruction.STRUCT_GET
							&& field.a == cast.a) {
						@Nullable ValType type = fieldType((int) cast.a, (int) field.b);
						if (type != null && casts.computeIfAbsent(((long) local << 32) | cast.a,
								key -> castMade(local, (int) cast.a, outer))) {
							reads.add(new Read(field.end, 3, type));
							i += 3;
							continue;
						}
					}
				}
				reads.add(new Read(get.end, 1, local < this.params.size() ? this.params.get(local)
						: this.locals.get(local - this.params.size())));
				i++;
			}
			return reads;
		}

		private @Nullable ValType fieldType(int type, int field) {
			if (type < this.types.count() && this.types.types().get(type) instanceof StructType struct
					&& field < struct.fields().size()) {
				ValType storage = struct.fields().get(field).storage();
				return storage.code() == 0x77 || storage.code() == 0x78 ? null : storage;
			}
			return null;
		}

		/**
		 * Whether the function has cast {@code local} to {@code type} wherever it comes
		 * to {@code at}, and the local holds that value still: a cast in a block
		 * {@code at} stands in, in front of it, the local never written behind the cast.
		 */
		private boolean castMade(int local, int type, int at) {
			int written = this.lastWrite.getOrDefault(local, -1);
			for (int c = Math.max(0, written + 1); c + 1 < at; c++) {
				Instr get = this.code.get(c);
				Instr cast = this.code.get(c + 1);
				if (get.op != Instruction.GET_LOCAL || get.a != local || cast.op != Instruction.GC_PREFIX
						|| cast.sub != Instruction.REF_CAST || cast.a != type) {
					continue;
				}
				int frame = this.parent[c];
				boolean encloses = frame < 0;
				for (int up = this.parent[at]; !encloses && up >= 0; up = this.parent[up]) {
					encloses = up == frame;
				}
				if (!encloses) {
					continue;
				}
				if (frame >= 0) {
					int otherwise = this.code.get(frame).elseIndex;
					if (otherwise >= 0 && (c < otherwise) != (at < otherwise)) {
						continue;
					}
				}
				return true;
			}
			return false;
		}

		/**
		 * An arm as its instructions spell it wherever it stands, or null where it cannot
		 * be told apart from where it stands: a branch out of it by the block it names.
		 */
		private @Nullable String spelled(Arm arm, boolean withoutReads) {
			StringBuilder key = new StringBuilder(withoutReads ? "r" : "w");
			for (int i = arm.from(); i < arm.to(); i++) {
				Instr in = this.code.get(i);
				if (in.op == Instruction.BR || in.op == Instruction.BR_IF) {
					int target = target(i, (int) in.a);
					if (target < arm.from()) {
						key.append('b').append((char) in.op).append((char) (target >>> 16)).append((char) target);
						continue;
					}
				}
				else if (in.op == Instruction.BR_TABLE) {
					for (int label : java.util.Objects.requireNonNull(in.labels)) {
						if (target(i, label) < arm.from()) {
							return null;
						}
					}
				}
				else if (in.isCastBranch()) {
					if (target(i, (int) in.a) < arm.from()) {
						return null;
					}
				}
				else if (in.op == Instruction.TRY_TABLE) {
					for (WasmCodeModel.Catch c : java.util.Objects.requireNonNull(in.catches)) {
						if (target(i, c.label()) < arm.from()) {
							return null;
						}
					}
				}
				// an instruction's length in front of its bytes: no two spellings read
				// alike
				key.append('n')
					.append((char) (in.end - in.start))
					.append(new String(this.entry, in.start, in.end - in.start, StandardCharsets.ISO_8859_1));
			}
			return key.toString();
		}

		// The block a branch at `at` names by `label`, -1 for the body's own.
		private int target(int at, int label) {
			int block = this.parent[at];
			for (int k = 0; k < label && block >= 0; k++) {
				block = this.parent[block];
			}
			return block;
		}

		// The label by which a branch at `at` names `block`.
		private int label(int at, int block) {
			int label = 0;
			for (int up = this.parent[at]; up != block; up = this.parent[up]) {
				if (up < 0) {
					throw new IllegalStateException("the block does not hold the branch");
				}
				label++;
			}
			return label;
		}

		// Where the arm behind block t ends: the end of the block around it, or of
		// whatever the outermost block of the run stands in.
		private int armEnd(int t, int first) {
			if (t > first) {
				return this.code.get(t - 1).match;
			}
			int i = this.code.get(t).match + 1;
			while (i < this.n) {
				Instr in = this.code.get(i);
				if (in.isOpener()) {
					i = in.match + 1;
				}
				else if (in.op == Instruction.END || in.op == Instruction.ELSE) {
					break;
				}
				else {
					i++;
				}
			}
			return i;
		}

		private static boolean transfers(Instr in) {
			int op = in.op;
			return op == Instruction.UNREACHABLE || op == Instruction.BR || op == Instruction.BR_TABLE
					|| op == Instruction.RETURN || op == Instruction.THROW || op == Instruction.THROW_REF
					|| op == Instruction.RETURN_CALL || op == Instruction.RETURN_CALL_REF;
		}

		/**
		 * Whether the instructions {@code from..to} are a selector's: followed to their
		 * end with nothing left under a branch, every branch to a block opened among them
		 * or to one of the run's {@code first..last}, a transfer last.
		 */
		private boolean follows(int from, int to, int first, int last, Selector into) {
			Selector found = new Selector();
			int height = 0;
			boolean dead = false;
			int opened = 0;
			for (int i = from; i < to; i++) {
				Instr in = this.code.get(i);
				int op = in.op;
				if (op == Instruction.END) {
					if (opened == 0 || !dead && height != 0) {
						return false;
					}
					opened--;
					dead = false;
					height = 0;
					continue;
				}
				if (dead) {
					return false;
				}
				if (op >= 0x45 && op <= 0xC4) {
					height -= WasmCodeModel.numericPops(op);
					if (height < 0) {
						return false;
					}
					height++;
					continue;
				}
				switch (op) {
					case Instruction.BLOCK -> {
						if (!bare(i) || height != 0) {
							return false;
						}
						found.blocks.add(i);
						opened++;
					}
					case Instruction.GET_LOCAL, 0x23, 0x41, 0x42, 0xD0 -> height++;
					case Instruction.SET_LOCAL -> {
						found.written.set((int) in.a);
						height--;
					}
					case Instruction.TEE_LOCAL -> {
						found.written.set((int) in.a);
						if (height < 1) {
							return false;
						}
					}
					case Instruction.DROP -> height--;
					case 0xD1 -> { // ref.is_null
						if (height < 1) {
							return false;
						}
					}
					case 0xD3 -> { // ref.eq
						if (height < 2) {
							return false;
						}
						height--;
					}
					case Instruction.GC_PREFIX -> {
						// ref.test, ref.cast, struct.get, array.len, ref.i31, i31.get:
						// one value for one
						if (in.sub != 0x14 && in.sub != 0x15 && in.sub != 0x16 && in.sub != 0x17 && in.sub != 0x02
								&& in.sub != 0x0F && in.sub != 0x1C && in.sub != 0x1D && in.sub != 0x1E || height < 1) {
							return false;
						}
					}
					case Instruction.BR, Instruction.BR_IF, Instruction.BR_TABLE -> {
						if (op != Instruction.BR) {
							height--;
						}
						if (height != 0) {
							return false;
						}
						int[] labels = op == Instruction.BR_TABLE ? java.util.Objects.requireNonNull(in.labels)
								: new int[] { (int) in.a };
						for (int label : labels) {
							int block = target(i, label);
							if (block >= from) {
								continue;
							}
							if (block < first || block > last) {
								return false;
							}
							found.outermost = Math.min(found.outermost, block);
						}
						found.branches.add(i);
						dead = op != Instruction.BR_IF;
					}
					case Instruction.UNREACHABLE -> dead = true;
					default -> {
						return false;
					}
				}
				if (height < 0) {
					return false;
				}
			}
			if (!dead || opened != 0) {
				return false;
			}
			into.take(found);
			return true;
		}

	}

}
