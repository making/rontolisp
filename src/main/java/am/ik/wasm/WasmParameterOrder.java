package am.ik.wasm;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.function.IntPredicate;
import java.util.function.ObjIntConsumer;
import java.util.stream.IntStream;

import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.GlobalType;
import am.ik.wasm.WasmCodeModel.ValType;
import org.jspecify.annotations.Nullable;

/**
 * The order of a function's parameters, which is the one its calls push their arguments
 * in. An argument computed before another that calls, and pushed behind it, waits in a
 * local: {@code P; local.set A; Q; X; local.get A; call f}. Were A f's first parameter,
 * P's value would stay on the operand stack ({@link WasmOperandOrder}).
 * <p>
 * This reads off a body what each order costs its calls, finds the one that costs them
 * the least, and has a body's calls push in another. An order is an array of the
 * parameters as they are, in the order they are to be.
 */
final class WasmParameterOrder {

	/** Where the turns of the arguments begin that do more than push. */
	private static final int TURNS = 1 << 28;

	/** The values one run of instructions leaves, told apart by this many. */
	private static final int VALUES = 8;

	/** The bytes of a store and a load, and of a load alone. */
	private static final int STORED = 4;

	private static final int LOADED = 2;

	/** The most instructions of its frame between a value's store and its load. */
	private static final int MAX_WALK = 1 << 10;

	/** The most parameters that are put in order. */
	private static final int MAX_PARAMS = 32;

	private WasmParameterOrder() {
	}

	/**
	 * What a call passes, as far as the order matters to it.
	 *
	 * @param values for each argument the values it begins with, in the order it pushes
	 * them, and last its own turn where it does more than push
	 * @param first the first argument the call has instructions of its own for: the ones
	 * in front of it, left by one instruction, change places by way of locals alone
	 */
	record Passing(Value[][] values, int first) {

		int cost(int[] order) {
			int cost = 0;
			int last = 0;
			for (int q = 0; q < order.length; q++) {
				if (order[q] < this.first) {
					if (order[q] != q) {
						return STORED * order.length;
					}
					continue;
				}
				for (Value value : this.values[order[q]]) {
					if (value.from() < last) {
						cost += value.bytes();
					}
					last = Math.max(last, value.to());
				}
			}
			return cost;
		}

	}

	/**
	 * A value on the operand stack, times being instructions in the order the body has
	 * them.
	 *
	 * @param from when it begins to be computed: what is pushed under it is there by then
	 * @param to when it is there
	 * @param bytes what it takes to have it wait in a local instead, 0 where it is pushed
	 * at any time from then on
	 */
	private record Value(int from, int to, int bytes) {
	}

	/**
	 * Reads the calls of a body.
	 * @param tree the body, measured
	 * @param context the module
	 * @param wanted whether the parameters of a function may take another order
	 * @param found called with every call some order costs something, and the function
	 */
	static void read(WasmBodyTree tree, WasmFrameEnds.Context context, IntPredicate wanted,
			ObjIntConsumer<Passing> found) {
		new Reader(tree, context, wanted, found).walk(tree.root.body);
	}

	/**
	 * Finds the order that costs the least.
	 * @param calls the calls of a function
	 * @param parameters how many it takes
	 * @return the order, null where none costs less than the one there is
	 */
	static int @Nullable [] best(List<Passing> calls, int parameters) {
		int[] order = IntStream.range(0, parameters).toArray();
		int least = cost(calls, order);
		int @Nullable [] best = null;
		boolean more = least > 0;
		while (more) {
			more = false;
			int[] now = best == null ? order : best;
			// one of them somewhere else
			for (int from = 0; from < parameters; from++) {
				for (int to = 0; to < parameters; to++) {
					if (from == to || to == from - 1) {
						continue;
					}
					int[] moved = moved(now, from, to);
					int cost = cost(calls, moved, least);
					if (cost < least) {
						least = cost;
						best = moved;
						more = true;
					}
				}
			}
		}
		return best;
	}

	/**
	 * What an order costs.
	 * @param calls the calls of a function
	 * @param order the order
	 * @return the bytes of the locals its arguments wait in
	 */
	static int cost(List<Passing> calls, int[] order) {
		return cost(calls, order, Integer.MAX_VALUE);
	}

	private static int cost(List<Passing> calls, int[] order, int least) {
		int cost = 0;
		for (Passing call : calls) {
			cost += call.cost(order);
			if (cost >= least) {
				break;
			}
		}
		return cost;
	}

	private static int[] moved(int[] order, int from, int to) {
		int[] moved = order.clone();
		if (from < to) {
			System.arraycopy(order, from + 1, moved, from, to - from);
		}
		else {
			System.arraycopy(order, to, moved, to + 1, from - to);
		}
		moved[to] = order[from];
		return moved;
	}

	/** What the locals of a body hold where the walk is. */
	private static final class Reader {

		private final WasmFrameEnds.Context context;

		private final IntPredicate wanted;

		private final ObjIntConsumer<Passing> found;

		/** The loads of every local. */
		private final int[] reads;

		/** The number of the instruction behind the last that wrote each local. */
		private final int[] written;

		private int writtenGlobal;

		/**
		 * Where the last store of each local stands, in which frame, and when the value
		 * it takes came to the stack.
		 */
		private final int[] stored;

		private final int[] frame;

		private final int[] made;

		private int next;

		private int frames;

		Reader(WasmBodyTree tree, WasmFrameEnds.Context context, IntPredicate wanted, ObjIntConsumer<Passing> found) {
			this.context = context;
			this.wanted = wanted;
			this.found = found;
			int locals = tree.locals.size();
			this.reads = new int[locals];
			this.written = new int[locals];
			this.stored = new int[locals];
			this.frame = new int[locals];
			this.made = new int[locals];
			count(tree.root.body);
		}

		private void count(List<Node> nodes) {
			for (Node node : nodes) {
				if (node.is(Instruction.GET_LOCAL)) {
					this.reads[(int) node.in.a]++;
				}
				if (node.frame != null) {
					node.frame.arms().forEach(this::count);
				}
			}
		}

		void walk(List<Node> nodes) {
			int here = ++this.frames;
			int[] numbers = new int[nodes.size()];
			// what the stores next to each other take, and how many there are
			int left = 0;
			int stores = 0;
			for (int i = 0; i < nodes.size(); i++) {
				Node node = nodes.get(i);
				numbers[i] = this.next++;
				if (node.frame != null) {
					node.frame.arms().forEach(this::walk);
				}
				int local = node.is(Instruction.SET_LOCAL) || node.is(Instruction.TEE_LOCAL) ? (int) node.in.a : -1;
				if (local >= 0) {
					this.written[local] = this.next;
					this.frame[local] = 0;
				}
				if (node.is(Instruction.SET_LOCAL)) {
					stores++;
					if (node.before != WasmBodyTree.UNREACHABLE) {
						this.stored[local] = i;
						this.frame[local] = here;
						this.made[local] = left * VALUES + Math.max(0, VALUES - stores);
					}
					continue;
				}
				left = this.next - 1;
				stores = 0;
				if (node.is(Instruction.SET_GLOBAL) || calls(node)) {
					this.writtenGlobal = this.next;
				}
				if ((node.is(Instruction.CALL) || node.is(Instruction.RETURN_CALL))
						&& node.before != WasmBodyTree.UNREACHABLE && this.wanted.test((int) node.in.a)) {
					call(nodes, i, numbers, here);
				}
			}
		}

		private void call(List<Node> nodes, int call, int[] numbers, int here) {
			int callee = (int) nodes.get(call).in.a;
			int n = this.context.function(callee).params().size();
			if (n < 2 || n > MAX_PARAMS) {
				return;
			}
			Segments arguments = new Segments(nodes, call, n, this.context.globals());
			int begin = arguments.start[arguments.first];
			Value[][] values = new Value[n][];
			int timed = arguments.first;
			for (int a = arguments.first; a < n; a++) {
				List<Value> all = new ArrayList<>();
				for (int i = arguments.start[a]; i < arguments.start[a + 1] && nodes.get(i).computes(); i++) {
					Node push = nodes.get(i);
					int local = push.is(Instruction.GET_LOCAL) ? (int) push.in.a : -1;
					if (local >= 0 && this.frame[local] == here && holds(nodes, this.stored[local], begin)) {
						int from = WasmBodyTree.start(nodes, this.stored[local]);
						all.add(new Value(from < 0 ? this.made[local] : numbers[from] * VALUES, this.made[local],
								this.reads[local] == 1 ? STORED : LOADED));
						continue;
					}
					// what it reads is there from then on
					int written = local >= 0 ? this.written[local]
							: push.is(Instruction.GET_GLOBAL) && !push.constant(this.context.globals())
									? this.writtenGlobal : 0;
					if (written > 0) {
						all.add(new Value(TURNS + n, written * VALUES, 0));
					}
				}
				if (!arguments.free[a]) {
					all.add(new Value(TURNS + a, TURNS + a, STORED));
				}
				values[a] = all.toArray(new Value[0]);
				timed += all.isEmpty() ? 0 : 1;
			}
			if (timed > 1) {
				this.found.accept(new Passing(values, arguments.first), callee);
			}
		}

		// Whether the value of the store at i can wait on the operand stack for what
		// begins at `to`, by the rule of WasmOperandOrder: what runs between the two
		// takes no more from under it than pushes that could come behind it.
		private boolean holds(List<Node> nodes, int i, int to) {
			int height = nodes.get(i).least;
			if (to - i > MAX_WALK) {
				return false;
			}
			int least = height;
			for (int q = i + 1; q < to; q++) {
				least = Math.min(least, nodes.get(q).least);
			}
			if (least == height) {
				return true;
			}
			int from = WasmBodyTree.start(nodes, i);
			int under = from;
			while (under > 0 && nodes.get(under).before > least && nodes.get(under - 1).computes()) {
				under--;
			}
			return from >= 0 && nodes.get(under).before == least
					&& !changes(nodes.subList(from, i + 1), nodes.subList(under, from), this.context.globals());
		}

	}

	private static boolean calls(Node node) {
		return node.is(Instruction.CALL) || node.is(Instruction.CALL_REF) || node.is(Instruction.CALL_INDIRECT);
	}

	// Whether running the ones changes what the others push.
	private static boolean changes(List<Node> run, List<Node> pushes, List<GlobalType> globals) {
		BitSet read = new BitSet();
		boolean global = false;
		for (Node push : pushes) {
			if (push.is(Instruction.GET_LOCAL)) {
				read.set((int) push.in.a);
			}
			global |= push.is(Instruction.GET_GLOBAL) && !push.constant(globals);
		}
		return (global || !read.isEmpty()) && changes(run, read, global);
	}

	private static boolean changes(List<Node> run, BitSet read, boolean global) {
		for (Node node : run) {
			if ((node.is(Instruction.SET_LOCAL) || node.is(Instruction.TEE_LOCAL)) && read.get((int) node.in.a)
					|| global && (node.is(Instruction.SET_GLOBAL) || calls(node))) {
				return true;
			}
			if (node.frame != null) {
				for (List<Node> arm : node.frame.arms()) {
					if (changes(arm, read, global)) {
						return true;
					}
				}
			}
		}
		return false;
	}

	/** The instructions of each argument of a call. */
	private static final class Segments {

		/** Where each begins, and the call. */
		final int[] start;

		/** The first that has instructions of its own. */
		final int first;

		/** Whether it only pushes, and what no other argument changes. */
		final boolean[] free;

		Segments(List<Node> nodes, int call, int n, List<GlobalType> globals) {
			this.start = new int[n + 1];
			this.start[n] = call;
			int k = n;
			while (k > 0) {
				int from = WasmBodyTree.start(nodes, this.start[k]);
				if (from < 0) {
					break;
				}
				this.start[--k] = from;
			}
			this.first = k;
			this.free = new boolean[n];
			boolean all = true;
			for (int a = this.first; a < n; a++) {
				this.free[a] = nodes.subList(this.start[a], this.start[a + 1]).stream().allMatch(Node::computes);
				all &= this.free[a];
			}
			// One that pushes changes nothing another reads.
			for (int a = this.first; a < n && !all; a++) {
				for (int b = this.first; b < n && this.free[a]; b++) {
					this.free[a] = this.free[b] || !changes(nodes.subList(this.start[b], this.start[b + 1]),
							nodes.subList(this.start[a], this.start[a + 1]), globals);
				}
			}
		}

	}

	/**
	 * Has the calls of a function push in another order, and the function take it where
	 * the body is its own.
	 * @param tree the body, measured
	 * @param own the body's function
	 * @param function the function called
	 * @param order the parameters in the order they are to be
	 * @param context the module, the function's type as it is
	 * @return the entry
	 */
	static byte[] ordered(WasmBodyTree tree, int own, int function, int[] order, WasmFrameEnds.Context context) {
		Rewriter rewriter = new Rewriter(tree, function, order, context);
		rewriter.walk(tree.root.body);
		int n = context.function(own).params().size();
		if (own == function) {
			int[] to = new int[n];
			IntStream.range(0, n).forEach(q -> to[order[q]] = q);
			rename(tree.root.body, to);
		}
		List<ValType> declared = new ArrayList<>(tree.locals.subList(n, tree.locals.size()));
		declared.addAll(rewriter.added);
		return tree.write(declared);
	}

	private static void rename(List<Node> nodes, int[] to) {
		for (int i = 0; i < nodes.size(); i++) {
			Node node = nodes.get(i);
			if (node.frame != null) {
				node.frame.arms().forEach(arm -> rename(arm, to));
			}
			else if ((node.is(Instruction.GET_LOCAL) || node.is(Instruction.SET_LOCAL)
					|| node.is(Instruction.TEE_LOCAL)) && node.in.a < to.length) {
				nodes.set(i, Node.of(node.in.op, to[(int) node.in.a]));
			}
		}
	}

	/** Rewrites the calls of a function in one body. */
	private static final class Rewriter {

		private final int function;

		private final FuncType type;

		private final int[] order;

		private final List<GlobalType> globals;

		private final int locals;

		/** The locals behind the body's. */
		final List<ValType> added = new ArrayList<>();

		Rewriter(WasmBodyTree tree, int function, int[] order, WasmFrameEnds.Context context) {
			this.function = function;
			this.type = context.function(function);
			this.order = order;
			this.globals = context.globals();
			this.locals = tree.locals.size();
		}

		// From the end: the heights in front of a call, and among its arguments, are the
		// ones measured then.
		void walk(List<Node> nodes) {
			for (int i = nodes.size() - 1; i >= 0; i--) {
				Node node = nodes.get(i);
				if (node.frame != null) {
					node.frame.arms().forEach(this::walk);
				}
				else if ((node.is(Instruction.CALL) || node.is(Instruction.RETURN_CALL)) && node.in.a == this.function
						&& node.before != WasmBodyTree.UNREACHABLE) {
					i = call(nodes, i);
				}
			}
		}

		// Answers where the call stands then.
		private int call(List<Node> nodes, int call) {
			int n = this.order.length;
			List<Node> now = new ArrayList<>();
			int[] waiting = new int[n];
			Segments arguments = new Segments(nodes, call, n, this.globals);
			int first = arguments.first;
			for (int q = 0; q < first; q++) {
				if (this.order[q] != q) {
					for (int a = n - 1; a >= 0; a--) {
						waiting[a] = local(a);
						now.add(Node.of(Instruction.SET_LOCAL, waiting[a]));
					}
					Arrays.stream(this.order).forEach(a -> now.add(Node.of(Instruction.GET_LOCAL, waiting[a])));
					nodes.addAll(call, now);
					return call;
				}
			}
			// Each that has its turn keeps it: one that another passed in front of it is
			// still to come behind is stored.
			boolean[] kept = arguments.free.clone();
			for (int q = first, last = -1; q < n; q++) {
				if (!kept[this.order[q]] && this.order[q] > last) {
					last = this.order[q];
					kept[last] = true;
				}
			}
			int pushed = first;
			for (int a = first; a < n; a++) {
				if (arguments.free[a]) {
					continue;
				}
				for (; kept[a] && this.order[pushed] != a; pushed++) {
					push(nodes, arguments, this.order[pushed], kept, waiting, now);
				}
				now.addAll(nodes.subList(arguments.start[a], arguments.start[a + 1]));
				if (kept[a]) {
					pushed++;
				}
				else {
					waiting[a] = local(a);
					now.add(Node.of(Instruction.SET_LOCAL, waiting[a]));
				}
			}
			for (; pushed < n; pushed++) {
				push(nodes, arguments, this.order[pushed], kept, waiting, now);
			}
			nodes.subList(arguments.start[first], call).clear();
			nodes.addAll(arguments.start[first], now);
			return arguments.start[first] + now.size();
		}

		private static void push(List<Node> nodes, Segments arguments, int a, boolean[] kept, int[] waiting,
				List<Node> now) {
			if (kept[a]) {
				now.addAll(nodes.subList(arguments.start[a], arguments.start[a + 1]));
			}
			else {
				now.add(Node.of(Instruction.GET_LOCAL, waiting[a]));
			}
		}

		private int local(int parameter) {
			this.added.add(this.type.params().get(parameter));
			return this.locals + this.added.size() - 1;
		}

	}

}
