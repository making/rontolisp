package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import am.ik.wasm.WasmCodeModel.Catch;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * Language-independent coalescing of a function's locals: two locals of one type whose
 * values are never needed at once share one slot. An emitter that hands out a fresh local
 * per temporary and never recycles one gives a {@code cond} of hundreds of arms, each
 * binding a temporary, hundreds of locals -- and an engine's baseline compiler keeps the
 * state of every local at every block it opens, so such a body compiles in a time that
 * grows with its locals times its depth (V8's Liftoff: a chain of 512 arms 33 ms with a
 * local an arm against 2 with one shared).
 * <p>
 * Two locals INTERFERE where one is written while the other is live -- some path from the
 * write reads the other's value before writing it -- unless the write copies the other
 * ({@code local.get b; local.set a}: they hold one value there). The liveness is a
 * backward data flow over the body's basic blocks, with an EXCEPTIONAL edge from every
 * call and throw inside a {@code try_table} to the catch labels of that {@code try_table}
 * and of every one around it: a catch's code reads each local as the throw left it. Every
 * local holds its type's default where the function starts, so two locals read there
 * before any write hold one value, and interfere only by the writes above.
 * <p>
 * The locals are coloured greedily in the order the body first names them, a local taking
 * the colour of one it copies where it can, else the lowest of its type no neighbour has;
 * a copy whose two locals take one colour goes (a {@code local.tee} of it leaves its
 * {@code local.get}). Each colour is one slot, at the place of the first local declared
 * with it, so no index grows and the declaration vector has no more runs. Parameters keep
 * their slots and take no local's: a parameter the body writes is one
 * {@link WasmI31Arguments} leaves alone. A body is left byte-for-byte as it is where no
 * two locals share, where its solution would take more than {@link #MAX_BITS}, or where
 * it has an opcode {@link WasmCodeModel} does not decode ({@code call_indirect},
 * {@code br_on_null}, ...): the flow graph follows every branch, call and throw of that
 * subset and of no other.
 * <p>
 * A pass over a shaken module, in front of {@link WasmLocalOrder}, which then sees the
 * frame it leaves. What it is worth: rontolisp's {@code .kb/startup-image.md}, "The first
 * request".
 */
public final class WasmLocalCoalesce {

	private WasmLocalCoalesce() {
	}

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	/**
	 * The most bits a body's solution may take -- its candidate locals times its flow
	 * graph's nodes, and the candidates squared --: past them (16 MB) it stays as it is.
	 */
	static final long MAX_BITS = 1L << 27;

	/**
	 * Coalesces the locals of every code entry of a core module.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module with its bodies coalesced; the input itself when none changes
	 */
	public static byte[] coalesce(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = null;
		@Nullable Section functionSec = null;
		@Nullable Section codeSec = null;
		for (Section s : sections) {
			if (s.id() == SEC_TYPE) {
				typeSec = s;
			}
			else if (s.id() == SEC_FUNCTION) {
				functionSec = s;
			}
			else if (s.id() == SEC_CODE) {
				codeSec = s;
			}
		}
		if (typeSec == null || functionSec == null || codeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		int[] defTypeIdx = WasmSections.parseFunctionSection(functionSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		if (entries.size() != defTypeIdx.length) {
			return module;
		}
		int bodies = entries.size();
		Object[] done = new Object[bodies];
		WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
			byte[] entry = entries.get(d);
			byte[] out;
			try {
				out = coalesceEntry(entry, types.func(defTypeIdx[d]).params().size());
			}
			catch (RuntimeException ex) {
				// An opcode outside the model's subset: the body stays as it is.
				out = entry;
			}
			done[d] = out;
		});
		List<byte[]> rewritten = new ArrayList<>(bodies);
		boolean changed = false;
		for (int d = 0; d < bodies; d++) {
			byte[] out = (byte[]) done[d];
			changed |= out != entries.get(d);
			rewritten.add(out);
		}
		if (!changed) {
			return module;
		}
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(body, rewritten.size());
		for (byte[] entry : rewritten) {
			WasmSections.writeU(body, entry.length);
			WasmSections.writeRaw(body, entry);
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(s.id() == SEC_CODE ? new Section(SEC_CODE, body.toByteArray()) : s);
		}
		return WasmSections.assemble(rebuilt);
	}

	private static boolean isLocalOp(int op) {
		return op == Instruction.GET_LOCAL || op == Instruction.SET_LOCAL || op == Instruction.TEE_LOCAL;
	}

	/**
	 * Coalesces one code entry's locals.
	 * @param entry a code entry: the locals vector, then the instructions
	 * @param params the function's parameters, which come before its locals
	 * @return the entry with its locals coalesced, or {@code entry} itself when no two
	 * share
	 */
	static byte[] coalesceEntry(byte[] entry, int params) {
		List<ValType> declared = new ArrayList<>();
		WasmCodeModel.readLocals(entry, declared);
		// The candidates: the locals of a type at least two of them have, numbered
		// densely, each with the number of its type.
		Map<ValType, Integer> perType = new HashMap<>();
		for (ValType t : declared) {
			perType.merge(t, 1, Integer::sum);
		}
		int[] candidate = new int[params + declared.size()];
		Arrays.fill(candidate, -1);
		Map<ValType, Integer> typeIds = new HashMap<>();
		int[] typeOf = new int[declared.size()];
		int count = 0;
		for (int i = 0; i < declared.size(); i++) {
			ValType t = declared.get(i);
			if (perType.getOrDefault(t, 0) > 1) {
				typeOf[count] = typeIds.computeIfAbsent(t, k -> typeIds.size());
				candidate[params + i] = count++;
			}
		}
		if (count < 2 || (long) count * count > MAX_BITS) {
			return entry;
		}
		List<Instr> code = WasmCodeModel.decodeStructure(entry).code();
		Flow flow = new Flow(code);
		if ((long) flow.nodes * count > MAX_BITS) {
			return entry;
		}
		Interference graph = flow.interference(candidate, count, typeOf);
		int[] colour = graph.colour(code, candidate, count, typeOf);
		// Each colour one slot, at the place of the first local declared with it.
		int[] slotOf = new int[count];
		Arrays.fill(slotOf, -1);
		int[] newIndex = new int[params + declared.size()];
		for (int p = 0; p < params; p++) {
			newIndex[p] = p;
		}
		List<ValType> kept = new ArrayList<>(declared.size());
		for (int i = 0; i < declared.size(); i++) {
			int c = candidate[params + i];
			if (c < 0) {
				newIndex[params + i] = params + kept.size();
				kept.add(declared.get(i));
			}
			else {
				if (slotOf[colour[c]] < 0) {
					slotOf[colour[c]] = params + kept.size();
					kept.add(declared.get(i));
				}
				newIndex[params + i] = slotOf[colour[c]];
			}
		}
		if (kept.size() == declared.size()) {
			return entry;
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length);
		WasmCodeModel.writeLocals(out, kept);
		for (int i = 0; i < code.size(); i++) {
			Instr in = code.get(i);
			if (!isLocalOp(in.op)) {
				out.write(entry, in.start, in.end - in.start);
				continue;
			}
			int slot = newIndex[(int) in.a];
			if (in.op == Instruction.GET_LOCAL && i + 1 < code.size()) {
				Instr next = code.get(i + 1);
				if ((next.op == Instruction.SET_LOCAL || next.op == Instruction.TEE_LOCAL)
						&& newIndex[(int) next.a] == slot) {
					// a copy into the slot it is read from: a set of it goes, a tee of it
					// leaves the read
					if (next.op == Instruction.TEE_LOCAL) {
						out.write(Instruction.GET_LOCAL);
						WasmSections.writeU(out, slot);
					}
					i++;
					continue;
				}
			}
			out.write(in.op);
			WasmSections.writeU(out, slot);
		}
		return out.toByteArray();
	}

	/**
	 * The body as a flow graph whose nodes are its basic blocks plus one node per
	 * {@code try_table} standing for "an exception thrown inside it". A block ends at
	 * every structured instruction, after every branch, and after every call or throw
	 * inside a {@code try_table}.
	 */
	private static final class Flow {

		private final List<Instr> code;

		/** The first instruction of each block, and the instruction count last. */
		private final int[] blockStart;

		private final int blocks;

		private final int nodes;

		/**
		 * Per node, its predecessors: {@code preds[predStart[n] .. predStart[n + 1])}.
		 */
		private final int[] predStart;

		private final int[] preds;

		Flow(List<Instr> code) {
			this.code = code;
			int n = code.size();
			boolean[] leader = leaders(code);
			int[] blockOf = new int[n];
			Ints starts = new Ints();
			for (int i = 0; i < n; i++) {
				if (leader[i]) {
					starts.add(i);
				}
				blockOf[i] = starts.size() - 1;
			}
			this.blocks = starts.size();
			starts.add(n);
			this.blockStart = starts.toArray();
			// One forward walk with the control stack: the edges out of every block and
			// out of every try_table's node.
			Ints from = new Ints();
			Ints to = new Ints();
			Ints openers = new Ints();
			Ints tryNodes = new Ints();
			int tries = 0;
			for (int i = 0; i < n; i++) {
				Instr in = code.get(i);
				int b = blockOf[i];
				boolean last = i == n - 1 || leader[i + 1];
				switch (in.op) {
					case Instruction.BLOCK, Instruction.LOOP -> {
						edge(from, to, b, blockOf[i + 1]);
						openers.add(i);
					}
					case Instruction.IF -> {
						edge(from, to, b, blockOf[i + 1]);
						edge(from, to, b, blockOf[in.elseIndex >= 0 ? in.elseIndex + 1 : in.match]);
						openers.add(i);
					}
					case Instruction.TRY_TABLE -> {
						edge(from, to, b, blockOf[i + 1]);
						// An exception thrown inside reaches each catch label -- resolved
						// outside the try_table, whose own label it does not count -- or
						// else the next try_table out.
						int node = -2 - tries++;
						for (Catch c : Objects.requireNonNull(in.catches)) {
							edge(from, to, node, blockOf[target(openers, c.label())]);
						}
						if (tryNodes.size() > 0) {
							edge(from, to, node, tryNodes.last());
						}
						openers.add(i);
						tryNodes.add(node);
					}
					case Instruction.ELSE -> edge(from, to, b, blockOf[code.get(in.match).match]);
					case Instruction.END -> {
						if (openers.size() > 0 && code.get(openers.pop()).op == Instruction.TRY_TABLE) {
							tryNodes.pop();
						}
						if (i + 1 < n) {
							edge(from, to, b, blockOf[i + 1]);
						}
					}
					case Instruction.BR -> edge(from, to, b, blockOf[target(openers, (int) in.a)]);
					case Instruction.BR_IF, Instruction.BR_ON_NULL, Instruction.BR_ON_NON_NULL -> {
						edge(from, to, b, blockOf[i + 1]);
						edge(from, to, b, blockOf[target(openers, (int) in.a)]);
					}
					case Instruction.BR_TABLE -> {
						for (int label : Objects.requireNonNull(in.labels)) {
							edge(from, to, b, blockOf[target(openers, label)]);
						}
					}
					case Instruction.RETURN, Instruction.UNREACHABLE -> {
					}
					// A tail call leaves the frame, so its callee's exception finds no
					// handler here; counting one anyway can only keep a local.
					case Instruction.THROW, Instruction.THROW_REF, Instruction.RETURN_CALL,
							Instruction.RETURN_CALL_REF -> {
						if (tryNodes.size() > 0) {
							edge(from, to, b, tryNodes.last());
						}
					}
					case Instruction.CALL, Instruction.CALL_REF -> {
						if (last) {
							edge(from, to, b, blockOf[i + 1]);
						}
						if (tryNodes.size() > 0) {
							edge(from, to, b, tryNodes.last());
						}
					}
					default -> {
						// br_on_cast / br_on_cast_fail: a conditional branch, as br_if.
						if (in.isCastBranch()) {
							edge(from, to, b, blockOf[target(openers, (int) in.a)]);
						}
						if (last) {
							edge(from, to, b, blockOf[i + 1]);
						}
					}
				}
			}
			this.nodes = this.blocks + tries;
			// a try_table's node is numbered after the blocks
			int[] count = new int[this.nodes + 1];
			for (int e = 0; e < to.size(); e++) {
				count[node(to.get(e)) + 1]++;
			}
			for (int k = 0; k < this.nodes; k++) {
				count[k + 1] += count[k];
			}
			this.predStart = Arrays.copyOf(count, this.nodes + 1);
			this.preds = new int[to.size()];
			for (int e = 0; e < to.size(); e++) {
				this.preds[count[node(to.get(e))]++] = node(from.get(e));
			}
		}

		/** A node's number: a block's own, a try_table's ({@code -2 - k}) after them. */
		private int node(int raw) {
			return raw >= 0 ? raw : this.blocks + (-2 - raw);
		}

		private static void edge(Ints from, Ints to, int source, int destination) {
			from.add(source);
			to.add(destination);
		}

		/**
		 * The instruction a branch to {@code label} continues at: a loop's start, any
		 * other construct's end, and the function's own end past the outermost one.
		 */
		private int target(Ints openers, int label) {
			int depth = openers.size();
			if (label >= depth) {
				return this.code.size() - 1;
			}
			int opener = openers.get(depth - 1 - label);
			Instr in = this.code.get(opener);
			return in.op == Instruction.LOOP ? opener : in.match;
		}

		private static boolean[] leaders(List<Instr> code) {
			int n = code.size();
			boolean[] leader = new boolean[n + 1];
			leader[0] = true;
			Ints openers = new Ints();
			int tryDepth = 0;
			for (int i = 0; i < n; i++) {
				Instr in = code.get(i);
				switch (in.op) {
					case Instruction.BLOCK, Instruction.LOOP, Instruction.IF, Instruction.TRY_TABLE -> {
						leader[i] = true;
						leader[i + 1] = true;
						openers.add(in.op);
						if (in.op == Instruction.TRY_TABLE) {
							tryDepth++;
						}
					}
					case Instruction.ELSE -> {
						leader[i] = true;
						leader[i + 1] = true;
					}
					case Instruction.END -> {
						leader[i] = true;
						leader[i + 1] = true;
						if (openers.size() > 0 && openers.pop() == Instruction.TRY_TABLE) {
							tryDepth--;
						}
					}
					case Instruction.BR, Instruction.BR_IF, Instruction.BR_ON_NULL, Instruction.BR_ON_NON_NULL,
							Instruction.BR_TABLE, Instruction.RETURN, Instruction.UNREACHABLE, Instruction.THROW,
							Instruction.THROW_REF, Instruction.RETURN_CALL, Instruction.RETURN_CALL_REF ->
						leader[i + 1] = true;
					case Instruction.CALL, Instruction.CALL_REF -> {
						if (tryDepth > 0) {
							leader[i + 1] = true;
						}
					}
					default -> {
						if (in.isCastBranch()) {
							leader[i + 1] = true;
						}
					}
				}
			}
			return leader;
		}

		/**
		 * The candidates' interference: the liveness of each on entry to and exit from
		 * every node, then each block walked backward from its exit.
		 * @param candidate a local's candidate number by its index, -1 for the others
		 * @param count the candidates
		 * @param typeOf each candidate's type number: only candidates of one type are
		 * compared
		 */
		Interference interference(int[] candidate, int count, int[] typeOf) {
			BitSet[] reads = new BitSet[this.nodes];
			BitSet[] writes = new BitSet[this.nodes];
			for (int b = 0; b < this.nodes; b++) {
				reads[b] = new BitSet();
				writes[b] = new BitSet();
			}
			for (int b = 0; b < this.blocks; b++) {
				for (int i = this.blockStart[b]; i < this.blockStart[b + 1]; i++) {
					Instr in = this.code.get(i);
					if (!isLocalOp(in.op)) {
						continue;
					}
					int c = candidate[(int) in.a];
					if (c < 0) {
						continue;
					}
					if (in.op == Instruction.GET_LOCAL) {
						if (!writes[b].get(c)) {
							reads[b].set(c);
						}
					}
					else {
						writes[b].set(c);
					}
				}
			}
			// live-in = reads + (live-out - writes), grown backward along the
			// predecessors
			BitSet[] in = new BitSet[this.nodes];
			BitSet[] out = new BitSet[this.nodes];
			int[] pending = new int[this.nodes];
			boolean[] queued = new boolean[this.nodes];
			int size = 0;
			for (int b = 0; b < this.nodes; b++) {
				in[b] = (BitSet) reads[b].clone();
				out[b] = new BitSet();
				if (!in[b].isEmpty()) {
					pending[size++] = b;
					queued[b] = true;
				}
			}
			while (size > 0) {
				int s = pending[--size];
				queued[s] = false;
				for (int k = this.predStart[s]; k < this.predStart[s + 1]; k++) {
					int p = this.preds[k];
					int before = out[p].cardinality();
					out[p].or(in[s]);
					if (out[p].cardinality() == before) {
						continue;
					}
					BitSet grown = (BitSet) out[p].clone();
					grown.andNot(writes[p]);
					grown.or(reads[p]);
					if (!grown.equals(in[p])) {
						in[p] = grown;
						if (!queued[p]) {
							queued[p] = true;
							pending[size++] = p;
						}
					}
				}
			}
			Interference graph = new Interference(count);
			for (int b = 0; b < this.blocks; b++) {
				BitSet live = (BitSet) out[b].clone();
				int first = this.blockStart[b];
				for (int i = this.blockStart[b + 1] - 1; i >= first; i--) {
					Instr ins = this.code.get(i);
					if (!isLocalOp(ins.op)) {
						continue;
					}
					int c = candidate[(int) ins.a];
					if (c < 0) {
						continue;
					}
					if (ins.op == Instruction.GET_LOCAL) {
						live.set(c);
						continue;
					}
					// a write: it interferes with every candidate of its type live here
					// but the one it copies
					int copied = -1;
					if (i > first && this.code.get(i - 1).op == Instruction.GET_LOCAL) {
						copied = candidate[(int) this.code.get(i - 1).a];
						if (copied >= 0 && typeOf[copied] == typeOf[c] && copied != c) {
							graph.copies(c, copied);
						}
					}
					for (int other = live.nextSetBit(0); other >= 0; other = live.nextSetBit(other + 1)) {
						if (other != c && other != copied && typeOf[other] == typeOf[c]) {
							graph.add(c, other);
						}
					}
					live.clear(c);
				}
			}
			return graph;
		}

	}

	/** The interference graph of a body's candidates, and the copies between them. */
	private static final class Interference {

		private final BitSet[] neighbours;

		private final Ints[] copies;

		Interference(int count) {
			this.neighbours = new BitSet[count];
			this.copies = new Ints[count];
			for (int c = 0; c < count; c++) {
				this.neighbours[c] = new BitSet();
			}
		}

		void add(int a, int b) {
			this.neighbours[a].set(b);
			this.neighbours[b].set(a);
		}

		void copies(int a, int b) {
			for (int[] pair : new int[][] { { a, b }, { b, a } }) {
				if (this.copies[pair[0]] == null) {
					this.copies[pair[0]] = new Ints();
				}
				this.copies[pair[0]].add(pair[1]);
			}
		}

		/**
		 * Colours the candidates greedily, in the order the body first names them (the
		 * ones it never names last): a candidate takes the colour of one it copies where
		 * no neighbour has it, else the lowest of its type no neighbour has, else a new
		 * one.
		 * @return each candidate's colour
		 */
		int[] colour(List<Instr> code, int[] candidate, int count, int[] typeOf) {
			int[] order = new int[count];
			boolean[] placed = new boolean[count];
			int size = 0;
			for (Instr in : code) {
				if (isLocalOp(in.op)) {
					int c = candidate[(int) in.a];
					if (c >= 0 && !placed[c]) {
						placed[c] = true;
						order[size++] = c;
					}
				}
			}
			for (int c = 0; c < count; c++) {
				if (!placed[c]) {
					order[size++] = c;
				}
			}
			int[] colour = new int[count];
			Arrays.fill(colour, -1);
			List<Ints> byType = new ArrayList<>();
			int colours = 0;
			BitSet taken = new BitSet();
			for (int k = 0; k < count; k++) {
				int c = order[k];
				taken.clear();
				BitSet near = this.neighbours[c];
				for (int other = near.nextSetBit(0); other >= 0; other = near.nextSetBit(other + 1)) {
					if (colour[other] >= 0) {
						taken.set(colour[other]);
					}
				}
				int chosen = -1;
				Ints partners = this.copies[c];
				if (partners != null) {
					for (int j = 0; j < partners.size() && chosen < 0; j++) {
						int partner = colour[partners.get(j)];
						if (partner >= 0 && !taken.get(partner)) {
							chosen = partner;
						}
					}
				}
				while (byType.size() <= typeOf[c]) {
					byType.add(new Ints());
				}
				Ints ofType = byType.get(typeOf[c]);
				for (int j = 0; j < ofType.size() && chosen < 0; j++) {
					if (!taken.get(ofType.get(j))) {
						chosen = ofType.get(j);
					}
				}
				if (chosen < 0) {
					chosen = colours++;
					ofType.add(chosen);
				}
				colour[c] = chosen;
			}
			return colour;
		}

	}

	/** A growable int array, also used as a stack. */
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

		int size() {
			return this.size;
		}

		int last() {
			return this.values[this.size - 1];
		}

		int pop() {
			return this.values[--this.size];
		}

		int[] toArray() {
			return Arrays.copyOf(this.values, this.size);
		}

	}

}
