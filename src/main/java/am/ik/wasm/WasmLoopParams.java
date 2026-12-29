package am.ik.wasm;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import am.ik.wasm.WasmBodyTree.Frame;
import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.ValType;
import org.jspecify.annotations.Nullable;

/**
 * A local every way into a loop stores, stored where the loop begins, the value the
 * loop's to take: {@code X local.set L loop A Y local.set L br 0 end} is
 * {@code X loop (param T) local.set L A Y br 0 end}, and no store at all where {@code A}
 * loads the local first and nothing else does. The ways are the code in front of the loop
 * and the branches back to it; one that does not store the local loads it, where the
 * others save more.
 */
final class WasmLoopParams {

	/**
	 * A way into a loop.
	 *
	 * @param nodes the list it is in
	 * @param at where the loop or the branch to it stands there
	 * @param stores where the locals are stored whose values it may leave to the loop
	 */
	private record Way(List<Node> nodes, int at, Map<Integer, Integer> stores) {
	}

	private final WasmBodyTree tree;

	private final Function<FuncType, @Nullable Integer> types;

	private final Map<FuncType, Integer> saved = new LinkedHashMap<>();

	/** How often the body loads each local. */
	private final int[] loads;

	private WasmLoopParams(WasmBodyTree tree, Function<FuncType, @Nullable Integer> types) {
		this.tree = tree;
		this.types = types;
		this.loads = WasmFrameStores.loads(tree);
	}

	/**
	 * Has every loop of a body take the local that saves the most.
	 * @param tree the body, measured; it is behind this too
	 * @param types the index of a type, null for one the module is not to have
	 * @return the bytes that saves, by the type of the loops
	 */
	static Map<FuncType, Integer> take(WasmBodyTree tree, Function<FuncType, @Nullable Integer> types) {
		WasmLoopParams body = new WasmLoopParams(tree, types);
		body.walk(tree.root.body, false);
		return body.saved;
	}

	private void walk(List<Node> nodes, boolean guarded) {
		for (int i = 0; i < nodes.size(); i++) {
			Node node = nodes.get(i);
			Frame frame = node.frame;
			if (frame == null) {
				continue;
			}
			frame.arms().forEach(arm -> walk(arm, guarded || frame.op == Instruction.TRY_TABLE));
			if (frame.op == Instruction.LOOP && frame.params.isEmpty() && node.before != WasmBodyTree.UNREACHABLE
					&& take(nodes, i, frame, guarded)) {
				this.tree.measure();
				i = nodes.indexOf(node);
			}
		}
	}

	private boolean take(List<Node> nodes, int at, Frame loop, boolean guarded) {
		List<Way> ways = new ArrayList<>();
		ways.add(way(nodes, at, guarded));
		if (!ways(loop.body, loop, guarded, ways)) {
			return false;
		}
		Set<Integer> stored = new LinkedHashSet<>();
		ways.forEach(way -> stored.addAll(way.stores().keySet()));
		int local = -1;
		int saves = 0;
		for (int one : stored) {
			int bytes = saves(loop, ways, one);
			if (bytes > saves) {
				local = one;
				saves = bytes;
			}
		}
		if (local < 0) {
			return false;
		}
		FuncType type = new FuncType(List.of(this.tree.locals.get(local)), loop.results);
		Integer index = this.types.apply(type);
		if (index == null) {
			return false;
		}
		saves += loop.typeSize();
		loop.takes(type.params(), index);
		this.saved.merge(type, saves - loop.typeSize(), Integer::sum);
		for (Way way : ways) {
			Integer store = way.stores().get(local);
			if (store != null) {
				way.nodes().remove((int) store);
			}
			else {
				way.nodes().add(way.at(), Node.of(Instruction.GET_LOCAL, local));
				this.loads[local]++;
			}
		}
		loop.body.add(0, Node.of(Instruction.SET_LOCAL, local));
		return true;
	}

	// The bytes a loop saves by the local, its type aside.
	private int saves(Frame loop, List<Way> ways, int local) {
		int storing = (int) ways.stream().filter(way -> way.stores().containsKey(local)).count();
		int inside = WasmFrameStores.loads(loop.body, local);
		int all = this.loads[local];
		ValType type = this.tree.locals.get(local);
		if (type.isRef() && !type.nullable() && (storing < ways.size() || inside < all)) {
			// Validation asks for a store in front of a load behind the loop, which one
			// in it is not.
			return 0;
		}
		int accesses = storing - (ways.size() - storing) - 1;
		if (WasmFrameStores.first(loop.body, local, loop) >= 0) {
			accesses += all == 1 ? 2 : 1;
		}
		return accesses * (local < 128 ? 2 : 3);
	}

	private static Way way(List<Node> nodes, int at, boolean guarded) {
		return new Way(nodes, at, WasmFrameStores.of(nodes, at, nodes.get(at).before, guarded));
	}

	// The branches to the loop in the nodes. Answers whether nothing else names it: what
	// may go on behind it leaves the value there.
	private static boolean ways(List<Node> nodes, Frame loop, boolean guarded, List<Way> ways) {
		for (int i = 0; i < nodes.size(); i++) {
			Node node = nodes.get(i);
			if (List.of(node.targets).contains(loop)) {
				if (!node.is(Instruction.BR) || node.before == WasmBodyTree.UNREACHABLE) {
					return false;
				}
				ways.add(way(nodes, i, guarded));
			}
			Frame frame = node.frame;
			if (frame == null) {
				continue;
			}
			if (List.of(frame.landings).contains(loop)) {
				return false;
			}
			for (List<Node> arm : frame.arms()) {
				if (!ways(arm, loop, guarded || frame.op == Instruction.TRY_TABLE, ways)) {
					return false;
				}
			}
		}
		return true;
	}

}
