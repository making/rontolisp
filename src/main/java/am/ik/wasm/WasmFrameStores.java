package am.ik.wasm;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.wasm.WasmBodyTree.Frame;
import am.ik.wasm.WasmBodyTree.Node;

/**
 * The stores in front of a frame, or of a branch to one, whose values may stay on the
 * operand stack for the frame to take, and the loads they are for.
 */
final class WasmFrameStores {

	/** The instructions and frames to look over in front of a frame. */
	private static final int REACH = 64;

	private WasmFrameStores() {
	}

	/**
	 * Back over what leaves the values under it where they are, the stores of a value
	 * that then stands on top of those. Not over what may go on elsewhere, where the
	 * local is still to hold what it held.
	 * @param nodes a list of nodes
	 * @param at where to go back from
	 * @param height the values on the operand stack there
	 * @param guarded whether a {@code try_table} may stand around the list
	 * @return where the stores stand in the list, by local
	 */
	static Map<Integer, Integer> of(List<Node> nodes, int at, int height, boolean guarded) {
		Map<Integer, Integer> stores = new LinkedHashMap<>();
		BitSet named = new BitSet();
		for (int s = at - 1; s >= Math.max(0, at - REACH); s--) {
			Node node = nodes.get(s);
			if (node.before == WasmBodyTree.UNREACHABLE || node.least < height) {
				break;
			}
			if (node.is(Instruction.SET_LOCAL) && node.least == height && !named.get((int) node.in.a)) {
				stores.put((int) node.in.a, s);
			}
			if (leaves(node, Collections.newSetFromMap(new IdentityHashMap<>())) || guarded && calls(node)) {
				break;
			}
			named(node, named);
		}
		return stores;
	}

	/**
	 * Where an arm loads a local in front of anything else that names it, the operand
	 * stack holding nothing of the arm's.
	 * @param arm the arm
	 * @param local the local
	 * @param frame the arm's frame
	 * @return where the load stands in the arm, -1 where there is none
	 */
	static int first(List<Node> arm, int local, Frame frame) {
		for (int i = 0; i < arm.size(); i++) {
			Node node = arm.get(i);
			if (names(node, local)) {
				return node.is(Instruction.GET_LOCAL) && node.before == frame.base ? i : -1;
			}
			if (node.transfers()) {
				return -1;
			}
		}
		return -1;
	}

	/**
	 * The loads of a local, those in frames included.
	 * @param nodes the nodes
	 * @param local the local
	 */
	static int loads(List<Node> nodes, int local) {
		int loads = 0;
		for (Node node : nodes) {
			if (node.frame != null) {
				for (List<Node> arm : node.frame.arms()) {
					loads += loads(arm, local);
				}
			}
			else if (node.is(Instruction.GET_LOCAL) && node.in.a == local) {
				loads++;
			}
		}
		return loads;
	}

	/** The loads of every local of a body. */
	static int[] loads(WasmBodyTree tree) {
		int[] loads = new int[tree.locals.size()];
		loads(tree.root.body, loads);
		return loads;
	}

	private static void loads(List<Node> nodes, int[] loads) {
		for (Node node : nodes) {
			if (node.frame != null) {
				node.frame.arms().forEach(arm -> loads(arm, loads));
			}
			else if (node.is(Instruction.GET_LOCAL)) {
				loads[(int) node.in.a]++;
			}
		}
	}

	private static void named(Node node, BitSet named) {
		if (node.frame != null) {
			node.frame.arms().forEach(arm -> arm.forEach(n -> named(n, named)));
		}
		else if (node.is(Instruction.GET_LOCAL) || node.is(Instruction.SET_LOCAL) || node.is(Instruction.TEE_LOCAL)) {
			named.set((int) node.in.a);
		}
	}

	private static boolean names(Node node, int local) {
		return node.frame != null ? node.frame.arms().stream().flatMap(List::stream).anyMatch(n -> names(n, local))
				: node.in.a == local && (node.is(Instruction.GET_LOCAL) || node.is(Instruction.SET_LOCAL)
						|| node.is(Instruction.TEE_LOCAL));
	}

	// Whether control may go on elsewhere than behind the node or the frames in it.
	private static boolean leaves(Node node, Set<Frame> inside) {
		if (node.frame == null) {
			return node.transfers() || !inside.containsAll(Arrays.asList(node.targets));
		}
		inside.add(node.frame);
		return !inside.containsAll(Arrays.asList(node.frame.landings))
				|| node.frame.arms().stream().flatMap(List::stream).anyMatch(n -> leaves(n, inside));
	}

	/** Whether a node, or one in it, may throw. */
	static boolean calls(Node node) {
		return node.frame != null ? node.frame.arms().stream().flatMap(List::stream).anyMatch(WasmFrameStores::calls)
				: node.is(Instruction.CALL) || node.is(Instruction.CALL_REF) || node.is(Instruction.CALL_INDIRECT)
						|| node.is(Instruction.THROW) || node.is(Instruction.THROW_REF);
	}

}
