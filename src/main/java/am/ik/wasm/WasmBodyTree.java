package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import am.ik.wasm.WasmCodeModel.BlockType;
import am.ik.wasm.WasmCodeModel.Body;
import am.ik.wasm.WasmCodeModel.Catch;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.GlobalType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import org.jspecify.annotations.Nullable;

/**
 * A function body as frames holding instructions and frames. A branch names the frame it
 * goes to, so instructions move into a frame and out of one as they are: the labels are
 * counted when the body is written again.
 */
final class WasmBodyTree {

	/** The height in front of an instruction no path in its frame reaches. */
	static final int UNREACHABLE = WasmStackHeights.UNREACHABLE;

	private static final Frame[] NOWHERE = new Frame[0];

	/** Frames in frames: a level is a call of every walk over the tree. */
	private static final int MAX_DEPTH = 1000;

	/** An instruction, or a frame with the instruction that opens it. */
	static final class Node {

		final Instr in;

		/** The code entry the instruction's bytes are in; null for one made here. */
		private final byte @Nullable [] entry;

		final @Nullable Frame frame;

		/**
		 * The frames a branch names, in the order of its labels; a {@code return}'s is
		 * the function's own.
		 */
		final Frame[] targets;

		/** The values on the operand stack in front of it. */
		int before = UNREACHABLE;

		/** The least the stack holds while it runs. */
		int least = UNREACHABLE;

		private Node(Instr in, byte @Nullable [] entry, @Nullable Frame frame, Frame[] targets) {
			this.in = in;
			this.entry = entry;
			this.frame = frame;
			this.targets = targets;
		}

		/** An instruction with no operand, or with the index {@code a} (else -1). */
		static Node of(int op, int a, Frame... targets) {
			Instr in = new Instr(op, -1, 0);
			in.a = a;
			return new Node(in, null, null, targets).named();
		}

		/** The same branch in another place. */
		Node again() {
			return new Node(this.in, this.entry, null, this.targets.clone()).named();
		}

		/** The same branch, going to another frame. */
		Node to(Frame target) {
			return new Node(this.in, this.entry, null, new Frame[] { target }).named();
		}

		/** The bytes of an instruction of the entry that names no frame. */
		byte[] bytes() {
			return Arrays.copyOfRange(Objects.requireNonNull(this.entry), this.in.start, this.in.end);
		}

		private Node named() {
			for (Frame target : this.targets) {
				target.uses++;
			}
			return this;
		}

		boolean is(int op) {
			return this.in.op == op;
		}

		/** Whether nothing behind it in its frame runs. */
		boolean transfers() {
			return this.frame == null && this.in.transfers();
		}

		/**
		 * Whether it is a constant: what it pushes is the same wherever it stands.
		 * @param globals the module's globals
		 */
		boolean constant(List<GlobalType> globals) {
			return is(Instruction.REF_NULL) || is(Instruction.I32_CONST)
					|| is(Instruction.GET_GLOBAL) && !globals.get((int) this.in.a).mutable();
		}

		/** Whether it only pushes a value: a constant, a local's, a global's. */
		boolean pushes() {
			return switch (this.in.op) {
				case Instruction.GET_LOCAL, Instruction.GET_GLOBAL, Instruction.I32_CONST, Instruction.I64_CONST,
						Instruction.F32_CONST, Instruction.F64_CONST, Instruction.REF_NULL, Instruction.REF_FUNC ->
					true;
				default -> false;
			};
		}

		/** Whether it only makes a value of the ones it takes. */
		boolean computes() {
			if (this.frame != null) {
				return false;
			}
			int op = this.in.op;
			if (op >= 0x45 && op <= 0xC4) {
				return !WasmCodeModel.numericMayTrap(op);
			}
			return pushes() || op == Instruction.REF_IS_NULL || op == Instruction.REF_EQ
					|| op == 0xFB && switch (this.in.sub) {
						// struct.new, struct.new_default, array.new_fixed, ref.test,
						// ref.i31
						case 0x00, 0x01, 0x08, 0x14, 0x15, 0x1C -> true;
						default -> false;
					};
		}

		/** Whether it leaves for the frame, always. */
		boolean leavesFor(Frame target) {
			return (is(Instruction.BR) || is(Instruction.RETURN)) && this.targets[0] == target;
		}

	}

	/** A block, a loop, an if or a try_table; the function's own body too. */
	static final class Frame {

		/** The opcode that opens it, 0 for the function's. */
		final int op;

		List<ValType> params;

		List<ValType> results;

		/** The block type as the entry has it; null for one the results tell. */
		private byte @Nullable [] type;

		List<Node> body = new ArrayList<>();

		/** An {@code if}'s {@code else} arm. */
		@Nullable List<Node> other;

		List<Catch> catches = List.of();

		/** The frames the catches name. */
		Frame[] landings = NOWHERE;

		/** The values under its parameters. */
		int base = UNREACHABLE;

		/**
		 * The frame this one is the last of, where that one takes the results as they
		 * are: the end of the one is the end of the other.
		 */
		@Nullable Frame around;

		/**
		 * The branches and catches that name it, and those a rule took since the measure.
		 */
		int uses;

		private int depth;

		private Frame(int op, List<ValType> params, List<ValType> results) {
			this.op = op;
			this.params = params;
			this.results = results;
		}

		/** A frame made here, of one arm and no parameters. */
		static Node open(int op, List<ValType> results, List<Node> body) {
			Frame frame = new Frame(op, List.of(), results);
			frame.body.addAll(body);
			return new Node(new Instr(op, -1, 0), null, frame, NOWHERE);
		}

		/**
		 * Has it take values, of the operand stack where it begins.
		 * @param types the values' types
		 * @param type the index of the type of its parameters and results
		 */
		void takes(List<ValType> types, int type) {
			ByteArrayOutputStream index = new UnsynchronizedByteArrayOutputStream();
			WasmSections.writeS(index, type);
			this.params = types;
			this.type = index.toByteArray();
		}

		/** The bytes its type takes. */
		int typeSize() {
			return this.type != null ? this.type.length : WasmBodyTree.typeSize(this.results);
		}

		/** Gives it other results, and no parameters. */
		void yields(List<ValType> types) {
			if (!this.results.equals(types)) {
				this.results = types;
				this.type = null;
			}
		}

		/**
		 * The outermost frame whose end stands right behind this one's, which a branch
		 * can name for it; null where none but loops do.
		 */
		@Nullable Frame end() {
			@Nullable Frame out = null;
			for (Frame f = this; f != null; f = f.around) {
				if (f.op != Instruction.LOOP) {
					out = f;
				}
			}
			return out;
		}

		/** What a branch to it takes along. */
		List<ValType> carries() {
			return this.op == Instruction.LOOP ? this.params : this.results;
		}

		/** Its arms: one but for an {@code if} with an {@code else}. */
		List<List<Node>> arms() {
			return this.other == null ? List.of(this.body) : List.of(this.body, this.other);
		}

	}

	final Frame root;

	/** The types of the parameters and the locals behind them. */
	final List<ValType> locals;

	/** The instructions as the entry has them. */
	final List<Instr> code;

	private final byte[] entry;

	private final TypeSection types;

	private final int[] functionTypes;

	private WasmBodyTree(byte[] entry, List<Instr> code, Frame root, List<ValType> locals, TypeSection types,
			int[] functionTypes) {
		this.entry = entry;
		this.code = code;
		this.root = root;
		this.locals = locals;
		this.types = types;
		this.functionTypes = functionTypes;
	}

	/**
	 * Reads a body.
	 * @param entry the code entry
	 * @param type the function's type
	 * @param types the module's types
	 * @param functionTypes the type index of every function, the imported ones first
	 * @return the tree, or null for a body nested deeper than the walks go
	 */
	static @Nullable WasmBodyTree of(byte[] entry, FuncType type, TypeSection types, int[] functionTypes) {
		Body body = WasmCodeModel.decode(entry, types);
		List<Instr> code = body.code();
		Frame root = new Frame(0, List.of(), type.results());
		List<Frame> open = new ArrayList<>(List.of(root));
		List<List<Node>> into = new ArrayList<>(List.of(root.body));
		for (int i = 0; i < code.size() - 1; i++) {
			Instr in = code.get(i);
			int top = open.size() - 1;
			if (in.op == Instruction.END) {
				open.remove(top);
				into.remove(top);
				continue;
			}
			if (in.op == Instruction.ELSE) {
				List<Node> other = new ArrayList<>();
				open.get(top).other = other;
				into.set(top, other);
				continue;
			}
			if (in.isOpener()) {
				if (open.size() > MAX_DEPTH) {
					return null;
				}
				BlockType blockType = Objects.requireNonNull(in.blockType);
				Frame frame = new Frame(in.op, blockType.params(), blockType.results());
				frame.type = Arrays.copyOfRange(entry, blockType.rawStart(), blockType.rawEnd());
				if (in.catches != null) {
					frame.catches = in.catches;
					frame.landings = new Frame[in.catches.size()];
					for (int c = 0; c < frame.landings.length; c++) {
						frame.landings[c] = open.get(top - in.catches.get(c).label());
					}
				}
				into.get(top).add(new Node(in, entry, frame, NOWHERE));
				open.add(frame);
				into.add(frame.body);
				continue;
			}
			Frame[] targets = NOWHERE;
			if (in.op == Instruction.RETURN) {
				targets = new Frame[] { root };
			}
			else if (in.isBranch()) {
				targets = new Frame[] { open.get(top - (int) in.a) };
			}
			else if (in.labels != null) {
				targets = new Frame[in.labels.length];
				for (int l = 0; l < targets.length; l++) {
					targets[l] = open.get(top - in.labels[l]);
				}
			}
			into.get(top).add(new Node(in, entry, null, targets));
		}
		List<ValType> locals = new ArrayList<>(type.params());
		locals.addAll(body.locals());
		return new WasmBodyTree(entry, code, root, locals, types, functionTypes);
	}

	/**
	 * Counts the values on the operand stack ({@link WasmStackHeights}), and finds which
	 * frames end together and which a branch names.
	 * @return whether every instruction's operands are known
	 */
	boolean measure() {
		this.root.base = 0;
		this.root.around = null;
		this.root.uses = 0;
		return measure(this.root, this.root.body, 0);
	}

	private boolean measure(Frame in, List<Node> nodes, int start) {
		int height = start;
		int last = nodes.size() - 1;
		for (int i = 0; i <= last; i++) {
			Node node = nodes.get(i);
			node.before = height;
			node.least = height;
			// A branch names the frames around it, which the walk came through.
			for (Frame target : node.targets) {
				target.uses++;
			}
			Frame frame = node.frame;
			if (frame != null) {
				frame.uses = 0;
				for (Frame landing : frame.landings) {
					landing.uses++;
				}
				boolean reached = height != UNREACHABLE;
				if (reached) {
					node.least = height - frame.params.size() - (frame.op == Instruction.IF ? 1 : 0);
				}
				frame.base = node.least;
				frame.around = i == last && frame.results.equals(in.results) ? in : null;
				int inside = reached ? node.least + frame.params.size() : UNREACHABLE;
				for (List<Node> arm : frame.arms()) {
					if (!measure(frame, arm, inside)) {
						return false;
					}
				}
				if (reached) {
					height = node.least + frame.results.size();
				}
				continue;
			}
			if (height == UNREACHABLE) {
				continue;
			}
			int @Nullable [] effect = WasmStackHeights.effect(node.in, this.types, this.functionTypes);
			if (effect == null) {
				return false;
			}
			if (node.transfers()) {
				node.least = height - taken(node, height - in.base);
				height = UNREACHABLE;
				continue;
			}
			node.least = height - effect[0];
			height = node.least + effect[1];
			if (node.in.isConditionalBranch()) {
				node.least -= WasmStackHeights.under(node.in, node.targets[0].carries());
			}
		}
		return true;
	}

	// How many values a transfer takes, `all` there are where that is not known here.
	private int taken(Node node, int all) {
		return switch (node.in.op) {
			case Instruction.UNREACHABLE -> 0;
			case Instruction.THROW_REF -> 1;
			case Instruction.BR, Instruction.RETURN -> node.targets[0].carries().size();
			case Instruction.BR_TABLE -> 1 + node.targets[0].carries().size();
			case Instruction.RETURN_CALL -> this.types.func(this.functionTypes[(int) node.in.a]).params().size();
			case Instruction.RETURN_CALL_REF, Instruction.RETURN_CALL_INDIRECT ->
				this.types.func((int) node.in.a).params().size() + 1;
			default -> all;
		};
	}

	/**
	 * Where the instructions computing the one value in front of the node at {@code at}
	 * begin, which is over what the stack holds in front of them.
	 * @param nodes the nodes of a frame, measured
	 * @param at the index of the node taking the value
	 * @return the index of the first of them, or -1 where they do not all stand in the
	 * list
	 */
	static int start(List<Node> nodes, int at) {
		int height = nodes.get(at).before - 1;
		int from = at;
		while (from > 0 && nodes.get(from).before > height) {
			from--;
			if (nodes.get(from).before == UNREACHABLE) {
				return -1;
			}
		}
		for (int i = from; i < at; i++) {
			if (nodes.get(i).least < height) {
				return -1;
			}
		}
		return nodes.get(from).before == height ? from : -1;
	}

	/** Writes the body: its locals as they were, then the tree. */
	byte[] write() {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		out.write(this.entry, 0, this.code.get(0).start);
		return write(out);
	}

	/**
	 * Writes the body behind other locals.
	 * @param declared the types of the locals, the parameters excluded
	 */
	byte[] write(List<ValType> declared) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		WasmCodeModel.writeLocals(out, declared);
		return write(out);
	}

	private byte[] write(ByteArrayOutputStream out) {
		this.root.depth = 0;
		write(out, this.root.body, 0);
		out.write(Instruction.END);
		return out.toByteArray();
	}

	private void write(ByteArrayOutputStream out, List<Node> nodes, int depth) {
		for (Node node : nodes) {
			Frame frame = node.frame;
			if (frame == null) {
				write(out, node, depth);
				continue;
			}
			out.write(frame.op);
			writeType(out, frame);
			if (frame.op == Instruction.TRY_TABLE) {
				WasmSections.writeU(out, frame.landings.length);
				for (int c = 0; c < frame.landings.length; c++) {
					Catch clause = frame.catches.get(c);
					out.write(clause.kind());
					if (clause.kind() == Instruction.CATCH || clause.kind() == Instruction.CATCH_REF) {
						WasmSections.writeU(out, clause.tag());
					}
					WasmSections.writeU(out, depth - frame.landings[c].depth);
				}
			}
			frame.depth = depth + 1;
			write(out, frame.body, depth + 1);
			if (frame.other != null && !frame.other.isEmpty()) {
				out.write(Instruction.ELSE);
				write(out, frame.other, depth + 1);
			}
			out.write(Instruction.END);
		}
	}

	private void write(ByteArrayOutputStream out, Node node, int depth) {
		Instr in = node.in;
		if (node.targets.length > 0) {
			if (in.op == Instruction.RETURN || in.op == Instruction.BR && node.targets[0] == this.root) {
				out.write(Instruction.RETURN);
			}
			else if (in.op == Instruction.BR_TABLE) {
				out.write(in.op);
				WasmSections.writeU(out, node.targets.length - 1);
				for (Frame target : node.targets) {
					WasmSections.writeU(out, depth - target.depth);
				}
			}
			else if (node.entry != null) {
				WasmCodeModel.writeBranch(out, node.entry, in, depth - node.targets[0].depth);
			}
			else {
				out.write(in.op);
				WasmSections.writeU(out, depth - node.targets[0].depth);
			}
		}
		else if (node.entry != null) {
			out.write(node.entry, in.start, in.end - in.start);
		}
		else {
			out.write(in.op);
			if (in.a >= 0) {
				WasmSections.writeU(out, (int) in.a);
			}
		}
	}

	private static void writeType(ByteArrayOutputStream out, Frame frame) {
		if (frame.type != null) {
			WasmSections.writeRaw(out, frame.type);
		}
		else if (frame.results.isEmpty()) {
			out.write(0x40);
		}
		else {
			WasmCodeModel.writeValType(out, frame.results.get(0));
		}
	}

	/**
	 * The bytes the nodes take, a label or an index made here taken for one of one byte.
	 */
	static int size(List<Node> nodes) {
		int size = 0;
		for (Node node : nodes) {
			size += size(node);
		}
		return size;
	}

	/** The bytes one node takes. */
	static int size(Node node) {
		if (node.frame == null) {
			return node.entry != null ? node.in.end - node.in.start
					: node.in.a >= 0 || node.targets.length > 0 && !node.is(Instruction.RETURN) ? 2 : 1;
		}
		int size = 1 + typeSize(node.frame.results) + 1 + size(node.frame.body)
				+ (node.frame.op == Instruction.TRY_TABLE ? 1 + 3 * node.frame.landings.length : 0);
		return node.frame.other == null ? size : size + 1 + size(node.frame.other);
	}

	/** The bytes of a block type leaving at most one value. */
	static int typeSize(List<ValType> results) {
		if (results.isEmpty()) {
			return 1;
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		WasmCodeModel.writeValType(out, results.get(0));
		return out.size();
	}

	/**
	 * Whether two runs of nodes are the same instructions, each branch of the one going
	 * where the other's goes.
	 * @param own the frame neither may name
	 */
	static boolean same(Node a, Node b, Frame own) {
		return same(a, b, own, new ArrayList<>());
	}

	private static boolean same(Node a, Node b, Frame own, List<Frame> pairs) {
		if (a.in.op != b.in.op || (a.frame == null) != (b.frame == null) || a.targets.length != b.targets.length) {
			return false;
		}
		for (int t = 0; t < a.targets.length; t++) {
			if (!same(a.targets[t], b.targets[t], own, pairs)) {
				return false;
			}
		}
		if (a.frame == null || b.frame == null) {
			return a.in.sub == b.in.sub
					&& (a.targets.length > 0 ? Objects.equals(a.in.cast, b.in.cast) : sameBytes(a, b));
		}
		Frame f = a.frame;
		Frame g = b.frame;
		if (!f.params.equals(g.params) || !f.results.equals(g.results) || f.landings.length != g.landings.length
				|| f.body.size() != g.body.size() || f.arms().size() != g.arms().size()) {
			return false;
		}
		for (int c = 0; c < f.landings.length; c++) {
			if (f.catches.get(c).kind() != g.catches.get(c).kind() || f.catches.get(c).tag() != g.catches.get(c).tag()
					|| !same(f.landings[c], g.landings[c], own, pairs)) {
				return false;
			}
		}
		pairs.add(f);
		pairs.add(g);
		for (int arm = 0; arm < f.arms().size(); arm++) {
			List<Node> x = f.arms().get(arm);
			List<Node> y = g.arms().get(arm);
			if (x.size() != y.size()) {
				return false;
			}
			for (int i = 0; i < x.size(); i++) {
				if (!same(x.get(i), y.get(i), own, pairs)) {
					return false;
				}
			}
		}
		return true;
	}

	private static boolean same(Frame a, Frame b, Frame own, List<Frame> pairs) {
		for (int i = pairs.size() - 2; i >= 0; i -= 2) {
			if (pairs.get(i) == a || pairs.get(i + 1) == b) {
				return pairs.get(i) == a && pairs.get(i + 1) == b;
			}
		}
		return a == b && a != own;
	}

	private static boolean sameBytes(Node a, Node b) {
		if (a.entry == null || b.entry == null) {
			return a.entry == b.entry && a.in.a == b.in.a;
		}
		return Arrays.equals(a.entry, a.in.start, a.in.end, b.entry, b.in.start, b.in.end);
	}

}
