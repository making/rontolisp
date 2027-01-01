package am.ik.wasm;

import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.Objects;

import am.ik.wasm.WasmCodeModel.Catch;
import am.ik.wasm.WasmCodeModel.Instr;
import org.jspecify.annotations.Nullable;

/**
 * Where control goes in a body, and so which stores of its locals some path reads: a flow
 * graph whose nodes are the basic blocks plus one node per {@code try_table} standing for
 * "an exception thrown inside it". A block ends at every structured instruction, behind
 * every branch, and behind every call inside a {@code try_table}: a call and a throw
 * there reach the catch labels of that {@code try_table} and of every one around it,
 * whose code reads each local as the throw left it. A trap reaches none.
 * <p>
 * It follows exactly the instructions {@link WasmCodeModel} decodes, and refuses one it
 * cannot place: a pass leaves the body holding it as it is.
 */
final class WasmLocalFlow {

	/** What a pass does at a store. */
	@FunctionalInterface
	interface Store {

		/**
		 * @param at the index of the {@code local.set} or {@code local.tee}
		 * @param local the number of the local it writes
		 * @param live the numbers of the locals some path from behind the store reads
		 * before it writes them; it changes when this returns
		 */
		void at(int at, int local, BitSet live);

	}

	/**
	 * The most bits a body's solution may take, its locals times its nodes: 16 MB. Past
	 * them a pass leaves the body as it is.
	 */
	static final long MAX_BITS = 1L << 27;

	private final List<Instr> code;

	/** The first instruction of each block, and the instruction count last. */
	private final int[] blockStart;

	private final int blocks;

	private final int nodes;

	/**
	 * Per node, its predecessors: {@code preds[predStart[n] .. predStart[n + 1])}.
	 */
	private final int[] predStart;

	/** The node of the innermost {@code try_table} around each block, -1 outside any. */
	private final int[] tryAround;

	private final int[] preds;

	/**
	 * Reads a body's flow graph.
	 * @param code the body
	 * @throws IllegalStateException for an instruction there is no telling where control
	 * goes from
	 */
	WasmLocalFlow(List<Instr> code) {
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
		// One forward walk with the control stack: the edges out of every block and out
		// of every try_table's node.
		Ints from = new Ints();
		Ints to = new Ints();
		Ints openers = new Ints();
		Ints tryNodes = new Ints();
		int tries = 0;
		this.tryAround = new int[this.blocks];
		for (int i = 0; i < n; i++) {
			Instr in = code.get(i);
			int b = blockOf[i];
			if (leader[i]) {
				this.tryAround[b] = tryNodes.size() > 0 ? node(tryNodes.last()) : -1;
			}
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
				case Instruction.BR_TABLE -> {
					for (int label : Objects.requireNonNull(in.labels)) {
						edge(from, to, b, blockOf[target(openers, label)]);
					}
				}
				case Instruction.RETURN, Instruction.UNREACHABLE -> {
				}
				// A tail call leaves the frame, and no handler here sees its callee's
				// exception: counting one can only keep a local.
				case Instruction.THROW, Instruction.THROW_REF, Instruction.RETURN_CALL, Instruction.RETURN_CALL_REF,
						Instruction.RETURN_CALL_INDIRECT -> {
					if (tryNodes.size() > 0) {
						edge(from, to, b, tryNodes.last());
					}
				}
				default -> {
					if (in.isConditionalBranch()) {
						edge(from, to, b, blockOf[target(openers, (int) in.a)]);
					}
					else if (!in.isPlain()) {
						throw new IllegalStateException(
								String.format("WasmLocalFlow: no telling where opcode 0x%02X goes", in.op));
					}
					else if (calls(in) && tryNodes.size() > 0) {
						edge(from, to, b, tryNodes.last());
					}
					if (leader[i + 1]) {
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

	/**
	 * What the locals hold that is read later.
	 *
	 * @param read by instruction, and behind the last one, the locals some path from
	 * there reads before it writes them; one set shared by the instructions between two
	 * accesses
	 * @param caught by instruction, the locals the catches around it read as an exception
	 * thrown there left them; null outside any {@code try_table}
	 */
	record Live(BitSet[] read, @Nullable BitSet[] caught) {
	}

	/**
	 * What the locals hold that is read later, in front of every instruction.
	 * @param locals the function's locals, its parameters among them
	 */
	Live live(int locals) {
		int[] numbers = new int[locals];
		Arrays.setAll(numbers, x -> x);
		BitSet[] out = liveOut(numbers, new BitSet());
		int n = this.code.size();
		BitSet[] read = new BitSet[n + 1];
		@Nullable BitSet[] caught = new BitSet[n];
		read[n] = new BitSet();
		for (int b = 0; b < this.blocks; b++) {
			BitSet now = out[b];
			for (int i = this.blockStart[b + 1] - 1; i >= this.blockStart[b]; i--) {
				Instr in = this.code.get(i);
				boolean reads = in.op == Instruction.GET_LOCAL;
				if (isLocalOp(in.op) && now.get((int) in.a) != reads) {
					now = (BitSet) now.clone();
					now.set((int) in.a, reads);
				}
				read[i] = now;
				caught[i] = this.tryAround[b] < 0 ? null : out[this.tryAround[b]];
			}
		}
		return new Live(read, caught);
	}

	/**
	 * The locals some path from the start of a body reads before it writes them.
	 * @param code the body
	 * @param from the first of the locals asked for, those behind the parameters
	 * @param locals the function's locals, its parameters among them
	 * @return the numbers of those locals
	 * @throws IllegalStateException for an instruction there is no telling where control
	 * goes from
	 */
	static BitSet unset(List<Instr> code, int from, int locals) {
		// Most are written first thing in the arm every other access of them stands in,
		// and no path comes to one of those but by the write.
		int[] written = new int[locals];
		Arrays.fill(written, -1);
		BitSet asked = new BitSet();
		Ints arms = new Ints();
		BitSet open = new BitSet();
		int arm = 0;
		arms.add(arm);
		open.set(arm);
		for (int i = 0; i < code.size(); i++) {
			Instr in = code.get(i);
			if (in.op == Instruction.ELSE || in.op == Instruction.END) {
				open.clear(arms.pop());
			}
			if (in.isOpener() || in.op == Instruction.ELSE) {
				arms.add(++arm);
				open.set(arm);
			}
			if (!isLocalOp(in.op) || in.a < from) {
				continue;
			}
			int local = (int) in.a;
			if (written[local] < 0 && in.op != Instruction.GET_LOCAL) {
				written[local] = arms.last();
			}
			else if (written[local] < 0 || !open.get(written[local])) {
				asked.set(local);
			}
		}
		if (asked.isEmpty()) {
			return asked;
		}
		int[] numbers = new int[locals];
		Arrays.setAll(numbers, x -> asked.get(x) ? x : -1);
		WasmLocalFlow flow = new WasmLocalFlow(code);
		BitSet unset = flow.liveOut(numbers, new BitSet())[0];
		for (int i = flow.blockStart[1] - 1; i >= 0; i--) {
			Instr in = code.get(i);
			if (isLocalOp(in.op) && numbers[(int) in.a] >= 0) {
				unset.set((int) in.a, in.op == Instruction.GET_LOCAL);
			}
		}
		return unset;
	}

	/** The nodes: a solution takes some bits per node and local. */
	int nodes() {
		return this.nodes;
	}

	/** Whether the instruction reads or writes a local. */
	static boolean isLocalOp(int op) {
		return op == Instruction.GET_LOCAL || op == Instruction.SET_LOCAL || op == Instruction.TEE_LOCAL;
	}

	// The calls that come back: their callee's exception reaches the handlers here.
	private static boolean calls(Instr in) {
		return in.op == Instruction.CALL || in.op == Instruction.CALL_REF || in.op == Instruction.CALL_INDIRECT;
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
	 * The instruction a branch to {@code label} continues at: a loop's start, any other
	 * construct's end, and the function's own end past the outermost one.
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
			boolean structure = in.isOpener() || in.op == Instruction.ELSE || in.op == Instruction.END;
			if (structure) {
				leader[i] = true;
			}
			if (structure || in.isBranch() || in.transfers() || tryDepth > 0 && calls(in)) {
				leader[i + 1] = true;
			}
			if (in.isOpener()) {
				openers.add(in.op);
				if (in.op == Instruction.TRY_TABLE) {
					tryDepth++;
				}
			}
			else if (in.op == Instruction.END && openers.size() > 0 && openers.pop() == Instruction.TRY_TABLE) {
				tryDepth--;
			}
		}
		return leader;
	}

	/**
	 * Hands every store of the locals asked for to a pass, with what is live behind it:
	 * block by block, each from its end to its start.
	 * @param numbers a local's number by its index, -1 for one not asked for
	 * @param told the indices of the loads not to count, the pass knowing their stores
	 * @param store what the pass does there
	 */
	void stores(int[] numbers, BitSet told, Store store) {
		BitSet[] live = liveOut(numbers, told);
		for (int b = 0; b < this.blocks; b++) {
			for (int i = this.blockStart[b + 1] - 1; i >= this.blockStart[b]; i--) {
				Instr in = this.code.get(i);
				if (!isLocalOp(in.op)) {
					continue;
				}
				int local = numbers[(int) in.a];
				if (local < 0) {
					continue;
				}
				if (in.op == Instruction.GET_LOCAL) {
					if (!told.get(i)) {
						live[b].set(local);
					}
					continue;
				}
				store.at(i, local, live[b]);
				live[b].clear(local);
			}
		}
	}

	/**
	 * What is live on exit from every node: live-in = reads + (live-out - writes), grown
	 * backward along the predecessors.
	 */
	private BitSet[] liveOut(int[] numbers, BitSet told) {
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
				int local = numbers[(int) in.a];
				if (local < 0) {
					continue;
				}
				if (in.op != Instruction.GET_LOCAL) {
					writes[b].set(local);
				}
				else if (!writes[b].get(local) && !told.get(i)) {
					reads[b].set(local);
				}
			}
		}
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
		return out;
	}

	/** A growable int array, also used as a stack. */
	static final class Ints {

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
