package am.ik.wasm;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import am.ik.wasm.WasmBodyTree.Frame;
import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.GlobalType;
import am.ik.wasm.WasmCodeModel.ValType;
import org.jspecify.annotations.Nullable;

/**
 * A value both ways out of a condition push first, once in front of the condition, the
 * {@code if}'s to take: {@code X if local.get L A else local.get L B end} is
 * {@code local.get L X if (param T) A else B end}, the condition computed on top of it.
 * The ways are the arms, or an arm that leaves and the code behind the {@code if}, which
 * then hands the value on. The value is one the condition does not change: a constant, a
 * global nothing assigns, a local the condition assigns nowhere -- or in the
 * {@code local.tee} its first operand is, behind which the load goes then.
 */
final class WasmIfParams {

	/** The most values an {@code if} takes. */
	private static final int MAX_PARAMS = 8;

	/** The instructions and frames of a way to look over for one. */
	private static final int REACH = 64;

	/**
	 * A value that stands in front of the condition now.
	 *
	 * @param push the instruction, the one way's
	 * @param inBody where it stood there
	 * @param other the other way's
	 * @param inOther where that stood
	 * @param place where the one stands now
	 */
	private record Taken(Node push, int inBody, Node other, int inOther, int place) {
	}

	private final WasmBodyTree tree;

	private final List<GlobalType> globals;

	private final Function<FuncType, @Nullable Integer> types;

	private final Map<FuncType, Integer> saved = new LinkedHashMap<>();

	/** The locals the instructions of a frame assign. */
	private final Map<Frame, BitSet> assigned = new IdentityHashMap<>();

	private WasmIfParams(WasmBodyTree tree, List<GlobalType> globals, Function<FuncType, @Nullable Integer> types) {
		this.tree = tree;
		this.globals = globals;
		this.types = types;
	}

	/**
	 * Has every {@code if} of a body take the values both ways push first.
	 * @param tree the body, measured; its heights are not to be read behind this
	 * @param globals the module's globals
	 * @param types the index of a type, null for one the module is not to have
	 * @return the bytes that saves, by the type of the frames
	 */
	static Map<FuncType, Integer> take(WasmBodyTree tree, List<GlobalType> globals,
			Function<FuncType, @Nullable Integer> types) {
		WasmIfParams body = new WasmIfParams(tree, globals, types);
		body.walk(tree.root.body);
		return body.saved;
	}

	// From the end of the list: what an `if` takes in front of its condition is what one
	// in front of that may go on with.
	private void walk(List<Node> nodes) {
		for (int i = nodes.size() - 1; i >= 0; i--) {
			Frame frame = nodes.get(i).frame;
			if (frame == null) {
				continue;
			}
			frame.arms().forEach(this::walk);
			if (frame.op == Instruction.IF && nodes.get(i).before != WasmBodyTree.UNREACHABLE) {
				i += take(nodes, i, frame);
			}
		}
	}

	// Answers how many values the `if` at the index takes now, which stand in front of
	// it.
	private int take(List<Node> nodes, int at, Frame frame) {
		boolean leaves = frame.other == null;
		if (leaves && (frame.uses > 0 || !frame.params.isEmpty() || !frame.results.isEmpty() || frame.body.isEmpty()
				|| !frame.body.get(frame.body.size() - 1).transfers())) {
			return 0;
		}
		List<Taken> taken = new ArrayList<>();
		List<ValType> params = new ArrayList<>(frame.params);
		while (params.size() < MAX_PARAMS) {
			Taken value = take(nodes, at + taken.size(), frame, frame.base + params.size());
			if (value == null) {
				break;
			}
			taken.add(value);
			params.add(Objects.requireNonNull(type(value.push())));
		}
		// The last ones back as long as the module is not to have the type.
		while (!taken.isEmpty()) {
			List<ValType> types = List.copyOf(params);
			FuncType type = new FuncType(types, leaves ? types : frame.results);
			Integer index = this.types.apply(type);
			if (index != null) {
				int bytes = frame.typeSize();
				frame.takes(types, index);
				frame.results = type.results();
				bytes += taken.stream().mapToInt(value -> WasmBodyTree.size(value.push())).sum() - frame.typeSize();
				this.saved.merge(type, bytes, Integer::sum);
				break;
			}
			back(nodes, at + taken.size(), frame, taken.removeLast());
			params.removeLast();
		}
		return taken.size();
	}

	// Moves in front of the condition the last value both ways push where the operand
	// stack holds nothing of theirs. What stands in front of it there runs over it then.
	private @Nullable Taken take(List<Node> nodes, int at, Frame frame, int inside) {
		int start = WasmBodyTree.start(nodes, at);
		List<Node> one = start < 0 ? List.of() : pushes(frame.body, inside);
		if (one.isEmpty()) {
			return null;
		}
		int height = nodes.get(at).before - 1;
		List<Node> way = other(nodes, at, frame);
		List<Node> other = pushes(way, frame.other == null ? height : inside);
		for (int i = one.size() - 1; i >= 0; i--) {
			Node push = one.get(i);
			int place = place(nodes, start, at, push);
			for (int j = other.size() - 1; j >= 0 && place >= 0; j--) {
				if (WasmBodyTree.same(push, other.get(j), frame)) {
					Taken taken = new Taken(push, frame.body.indexOf(push), other.get(j), way.indexOf(other.get(j)),
							place);
					raise(frame.body.subList(0, taken.inBody()), 1);
					frame.body.remove(taken.inBody());
					raise(way.subList(0, taken.inOther()), 1);
					way.remove(taken.inOther());
					raise(nodes, place, at, 1);
					push.before = place == start ? height : height + 1;
					push.least = push.before;
					nodes.add(place, push);
					return taken;
				}
			}
		}
		return null;
	}

	private static void back(List<Node> nodes, int at, Frame frame, Taken taken) {
		nodes.remove(taken.place());
		raise(nodes, taken.place(), at - 1, -1);
		List<Node> way = other(nodes, at - 1, frame);
		raise(way.subList(0, taken.inOther()), -1);
		way.add(taken.inOther(), taken.other());
		raise(frame.body.subList(0, taken.inBody()), -1);
		frame.body.add(taken.inBody(), taken.push());
	}

	private static List<Node> other(List<Node> nodes, int at, Frame frame) {
		return frame.other != null ? frame.other : nodes.subList(at + 1, nodes.size());
	}

	// The condition, over the value, and the `if`, which takes it.
	private static void raise(List<Node> nodes, int from, int at, int by) {
		raise(nodes.subList(from, at), by);
		nodes.get(at).before += by;
	}

	private static void raise(List<Node> nodes, int by) {
		for (Node node : nodes) {
			// What stands in the node's frame counts from the frame's base.
			if (node.before != WasmBodyTree.UNREACHABLE) {
				node.before += by;
				node.least += by;
			}
		}
	}

	// The values a way pushes over nothing of its own that are the same in front of it.
	private List<Node> pushes(List<Node> way, int height) {
		List<Node> pushes = new ArrayList<>();
		for (int i = 0; i < Math.min(REACH, way.size()); i++) {
			Node node = way.get(i);
			if (node.before == WasmBodyTree.UNREACHABLE || node.least < height) {
				break;
			}
			if (node.before == height && node.pushes() && type(node) != null
					&& (node.is(Instruction.GET_LOCAL) ? assigned(way, 0, i, node) < 0
							: !node.is(Instruction.GET_GLOBAL) || node.constant(this.globals))) {
				pushes.add(node);
			}
		}
		return pushes;
	}

	// Where in front of the condition the value is what the ways push, -1 for nowhere.
	private int place(List<Node> nodes, int start, int at, Node push) {
		int assigned = push.is(Instruction.GET_LOCAL) ? assigned(nodes, start, at, push) : -1;
		if (assigned < 0) {
			return start;
		}
		Node last = nodes.get(assigned);
		return last.is(Instruction.TEE_LOCAL) && last.before == nodes.get(at).before ? assigned + 1 : -1;
	}

	// The last of the nodes from one index to another that assigns the local a load
	// names, -1 where none does.
	private int assigned(List<Node> nodes, int from, int to, Node load) {
		int local = (int) load.in.a;
		for (int i = to - 1; i >= from; i--) {
			Node node = nodes.get(i);
			if (node.frame != null ? assigned(node.frame).get(local) : assigns(node) && node.in.a == local) {
				return i;
			}
		}
		return -1;
	}

	private BitSet assigned(Frame frame) {
		BitSet known = this.assigned.get(frame);
		if (known != null) {
			return known;
		}
		BitSet assigned = new BitSet();
		for (List<Node> arm : frame.arms()) {
			for (Node node : arm) {
				if (node.frame != null) {
					assigned.or(assigned(node.frame));
				}
				else if (assigns(node)) {
					assigned.set((int) node.in.a);
				}
			}
		}
		this.assigned.put(frame, assigned);
		return assigned;
	}

	private static boolean assigns(Node node) {
		return node.is(Instruction.SET_LOCAL) || node.is(Instruction.TEE_LOCAL);
	}

	private @Nullable ValType type(Node push) {
		return switch (push.in.op) {
			case Instruction.GET_LOCAL -> this.tree.locals.get((int) push.in.a);
			case Instruction.GET_GLOBAL -> this.globals.get((int) push.in.a).type();
			case Instruction.REF_NULL -> new ValType(0x63, (int) push.in.a, true);
			case Instruction.I32_CONST -> ValType.I32;
			case Instruction.I64_CONST -> ValType.I64;
			case Instruction.F32_CONST -> ValType.F32;
			case Instruction.F64_CONST -> ValType.F64;
			default -> null;
		};
	}

}
