package am.ik.wasm;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

import am.ik.wasm.WasmBodyTree.Frame;
import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * The cold code of a module: what runs once, or no more often than something is thrown.
 * There a pass may take bytes for time whatever the level prefers.
 * <p>
 * A place is on the way to a trap or a throw where no path from it leaves the arm it
 * stands in: by its end, by a branch to a frame around it, by a return. Behind a frame
 * that only a catch leaves, something was thrown. An arm that fills a global found null
 * runs once, and so does what the host starts the module with. And where every call of a
 * function is such a place, or stands outside the loops of a function that runs once,
 * what the function holds outside its own loops is no more often run either.
 * <p>
 * The misses it finds beside it are the arms behind the paths a compiler writes out for
 * the type it expects: what no way comes to but one a cast that branches left on, or a
 * catch, or together with such a one another conditional branch. A miss runs as often as
 * its cast fails, so it is none of the cold code, but no value of the expected type pays
 * for what a pass does to it.
 */
final class WasmColdCode {

	private static final int SEC_TYPE = 1;

	private static final int SEC_START = 8;

	/** How often a place of a body runs. */
	private enum Place {

		/** Again and again: it stands in a loop. */
		LOOPED,

		/** As often as the function. */
		PLAIN,

		/** Once: to fill a global, or with a trap or a throw behind it or in front. */
		ONCE

	}

	private record Call(int caller, int callee, Place place) {
	}

	/**
	 * How control leaves a node: whether it comes to the next one, and the depth of the
	 * outermost frame it may go to instead, the function's being 0.
	 */
	private record Exit(boolean falls, int outermost) {
	}

	/**
	 * The best way that comes to a place, the better one first.
	 */
	private enum Way {

		/** One no type test failed on. */
		STRAIGHT,

		/** Only ones a type test failed on. */
		MISSED,

		/** None. */
		NONE;

		Way or(Way other) {
			return compareTo(other) <= 0 ? this : other;
		}

	}

	/** By body, where its cold instructions begin; null for a body not read. */
	private final @Nullable BitSet[] cold;

	/** The same of its misses. */
	private final @Nullable BitSet[] misses;

	private WasmColdCode(@Nullable BitSet[] cold, @Nullable BitSet[] misses) {
		this.cold = cold;
		this.misses = misses;
	}

	/**
	 * Finds a module's cold code.
	 * @param sections the module's sections
	 * @param entries its code entries
	 * @param reachable the ones to read, which nothing in the others calls
	 * @param single the functions that run once whatever calls them, the one the host
	 * starts the module with among them
	 * @param threads the threads to spread the bodies over
	 * @return the cold code
	 */
	static WasmColdCode of(List<Section> sections, List<byte[]> entries, boolean[] reachable, IntPredicate single,
			int threads) {
		int[] functionTypes = WasmSections.functionTypes(sections);
		int bodies = entries.size();
		int imported = functionTypes.length - bodies;
		WasmFrameEnds.Context context = new WasmFrameEnds.Context(
				WasmCodeModel.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, SEC_TYPE)).payload()),
				functionTypes, imported, WasmCodeModel.globalTypes(sections));
		@Nullable WasmBodyTree[] trees = new WasmBodyTree[bodies];
		WasmParallel.forEach(bodies, threads, d -> {
			if (reachable[d]) {
				trees[d] = WasmDeadEnds.read(entries.get(d), imported + d, context);
			}
		});
		BitSet never = WasmDeadEnds.never(trees, context, threads);
		@Nullable Walk[] walks = new Walk[bodies];
		WasmParallel.forEach(bodies, threads, d -> {
			WasmBodyTree tree = trees[d];
			if (tree != null) {
				Walk walk = new Walk(imported + d, never);
				walk.body(tree.root);
				walk.ways(tree.root.body, Way.STRAIGHT);
				walks[d] = walk;
			}
		});
		Map<Integer, List<Call>> calls = new HashMap<>();
		// The functions that may run other than by a call the walk sees.
		BitSet open = WasmInstanceRoom.referenced(sections);
		@Nullable Section startSec = WasmSections.find(sections, SEC_START);
		if (startSec != null) {
			open.set(WasmSections.readU(startSec.payload(), new int[] { 0 }));
		}
		for (int d = 0; d < bodies; d++) {
			Walk walk = walks[d];
			if (walk != null) {
				walk.calls.forEach(call -> calls.computeIfAbsent(call.callee(), f -> new ArrayList<>()).add(call));
			}
			else if (reachable[d]) {
				WasmSections.scanFinishedBody(entries.get(d))
					.stream()
					.filter(r -> r.kind() == RefKind.FUNC)
					.forEach(r -> open.set(r.index()));
			}
		}
		BitSet functions = new BitSet();
		IntStream.range(imported, functionTypes.length).filter(single).forEach(functions::set);
		spread(functions, open, calls);
		@Nullable BitSet[] cold = new BitSet[bodies];
		@Nullable BitSet[] misses = new BitSet[bodies];
		for (int d = 0; d < bodies; d++) {
			Walk walk = walks[d];
			if (walk != null) {
				if (functions.get(imported + d)) {
					walk.once.or(walk.plain);
				}
				cold[d] = walk.once;
				misses[d] = walk.misses;
			}
		}
		return new WasmColdCode(cold, misses);
	}

	/**
	 * Where a body's cold instructions begin, by the byte of its code entry. An
	 * {@code else} and an {@code end} are none of them: they go with what they belong to.
	 * @param body the body's place in the code section
	 * @return the bytes, or null for a body not read
	 */
	@Nullable BitSet of(int body) {
		return this.cold[body];
	}

	/**
	 * Where the instructions of a body's misses begin, as {@link #of} answers the cold
	 * ones; some may be both.
	 * @param body the body's place in the code section
	 * @return the bytes, or null for a body not read
	 */
	@Nullable BitSet misses(int body) {
		return this.misses[body];
	}

	/**
	 * Adds the functions every call of which runs once, or on the way to a throw. One
	 * that calls itself is none.
	 */
	private static void spread(BitSet cold, BitSet open, Map<Integer, List<Call>> calls) {
		boolean more = true;
		while (more) {
			more = false;
			for (Map.Entry<Integer, List<Call>> callee : calls.entrySet()) {
				if (!open.get(callee.getKey()) && !cold.get(callee.getKey())
						&& callee.getValue().stream().allMatch(call -> runsOnce(call.place(), call.caller(), cold))) {
					cold.set(callee.getKey());
					more = true;
				}
			}
		}
	}

	private static boolean runsOnce(Place place, int function, BitSet cold) {
		return place == Place.ONCE || place == Place.PLAIN && cold.get(function);
	}

	/** Finds how often what one body holds runs. */
	private static final class Walk {

		private final int function;

		/** The functions that never return. */
		private final BitSet never;

		final List<Call> calls = new ArrayList<>();

		/** Where the instructions that run once begin. */
		final BitSet once = new BitSet();

		/** Where the ones that run as often as the function begin. */
		final BitSet plain = new BitSet();

		private final Map<Frame, Integer> depths = new IdentityHashMap<>();

		private final Map<Frame, Exit> exits = new IdentityHashMap<>();

		/** How many catches name a frame. */
		private final Map<Frame, Integer> catches = new IdentityHashMap<>();

		/** Where the instructions only a failed type test comes to begin. */
		final BitSet misses = new BitSet();

		/** The best way a branch to a frame's end comes there. */
		private final Map<Frame, Way> arrivals = new IdentityHashMap<>();

		/** The frames a conditional branch leaves that tests no type. */
		private final Set<Frame> tested = Collections.newSetFromMap(new IdentityHashMap<>());

		Walk(int function, BitSet never) {
			this.function = function;
			this.never = never;
		}

		void body(Frame root) {
			this.depths.put(root, 0);
			arm(root.body, 0, Place.PLAIN);
		}

		private void arm(List<Node> nodes, int depth, Place place) {
			int ending = ending(nodes, depth);
			boolean thrown = false;
			for (int i = 0; i < nodes.size(); i++) {
				Node node = nodes.get(i);
				Place here = i < ending && !thrown ? place : Place.ONCE;
				if (here != Place.LOOPED) {
					(here == Place.ONCE ? this.once : this.plain).set(node.in.start);
				}
				Frame frame = node.frame;
				if (frame != null) {
					Place inside = frame.op == Instruction.LOOP && frame.uses > 0 ? Place.LOOPED
							: fills(nodes, i) ? Place.ONCE : here;
					for (List<Node> arm : frame.arms()) {
						arm(arm, depth + 1, arm == frame.other ? here : inside);
					}
					thrown |= caught(frame, depth + 1);
				}
				else if (node.is(Instruction.CALL) || node.is(Instruction.RETURN_CALL)) {
					this.calls.add(new Call(this.function, (int) node.in.a, here));
				}
			}
		}

		// Whether an `if` runs its arm where a global is null, to store into it.
		private static boolean fills(List<Node> nodes, int at) {
			Frame frame = nodes.get(at).frame;
			return frame != null && frame.op == Instruction.IF && at > 1
					&& nodes.get(at - 1).is(Instruction.REF_IS_NULL) && nodes.get(at - 2).is(Instruction.GET_GLOBAL)
					&& frame.body.stream()
						.anyMatch(n -> n.is(Instruction.SET_GLOBAL) && n.in.a == nodes.get(at - 2).in.a);
		}

		// Whether nothing comes behind a frame but by a catch.
		private boolean caught(Frame frame, int depth) {
			int catches = this.catches.getOrDefault(frame, 0);
			return catches > 0 && catches == frame.uses && !through(frame.body, depth);
		}

		// The index of the first node of an arm from which no path leaves the arm.
		private int ending(List<Node> nodes, int depth) {
			// A branch names the frames around it, all of which are to have their depth.
			for (Node node : nodes) {
				if (node.frame != null) {
					exit(node.frame, depth);
				}
			}
			int at = 0;
			while (at < nodes.size() && falls(nodes.get(at), depth)) {
				at++;
			}
			if (at == nodes.size() || outermost(nodes.get(at), depth) <= depth) {
				return nodes.size();
			}
			while (at > 0 && outermost(nodes.get(at - 1), depth) > depth) {
				at--;
			}
			return at;
		}

		// Whether control comes to what stands behind a node of an arm of the frame at a
		// depth.
		private boolean falls(Node node, int depth) {
			if (node.frame != null) {
				return exit(node.frame, depth).falls();
			}
			return switch (node.in.op) {
				case Instruction.CALL -> !this.never.get((int) node.in.a);
				case Instruction.RETURN_CALL, Instruction.RETURN_CALL_REF, Instruction.RETURN_CALL_INDIRECT -> false;
				default -> !node.transfers();
			};
		}

		// The depth of the outermost frame a node may go to instead.
		private int outermost(Node node, int depth) {
			if (node.frame != null) {
				return exit(node.frame, depth).outermost();
			}
			return switch (node.in.op) {
				case Instruction.RETURN_CALL -> this.never.get((int) node.in.a) ? Integer.MAX_VALUE : 0;
				case Instruction.RETURN_CALL_REF, Instruction.RETURN_CALL_INDIRECT -> 0;
				default -> outermost(node.targets);
			};
		}

		// How control leaves a frame in an arm of the frame at a depth.
		private Exit exit(Frame frame, int around) {
			Exit known = this.exits.get(frame);
			if (known != null) {
				return known;
			}
			int depth = around + 1;
			this.depths.put(frame, depth);
			for (Frame landing : frame.landings) {
				this.catches.merge(landing, 1, Integer::sum);
			}
			int outermost = outermost(frame.landings);
			boolean falls = frame.op == Instruction.IF && frame.other == null
					|| frame.op != Instruction.LOOP && frame.uses > 0;
			for (List<Node> arm : frame.arms()) {
				for (Node node : arm) {
					outermost = Math.min(outermost, outermost(node, depth));
				}
				falls |= through(arm, depth);
			}
			Exit exit = new Exit(falls, outermost);
			this.exits.put(frame, exit);
			return exit;
		}

		// Whether control comes to the end of an arm of the frame at a depth.
		private boolean through(List<Node> arm, int depth) {
			for (Node node : arm) {
				if (!falls(node, depth)) {
					return false;
				}
			}
			return true;
		}

		// Follows the ways through an arm: given the best one that comes to its start, it
		// answers the best one that comes to its end.
		private Way ways(List<Node> nodes, Way way) {
			for (Node node : nodes) {
				if (way == Way.NONE) {
					break;
				}
				if (way == Way.MISSED) {
					this.misses.set(node.in.start);
				}
				Frame frame = node.frame;
				way = frame != null ? behind(frame, way) : behind(node, way);
			}
			return way;
		}

		private Way behind(Node node, Way way) {
			for (Frame target : node.targets) {
				if (way == Way.STRAIGHT && node.is(Instruction.BR_IF)) {
					this.tested.add(target);
				}
				else {
					boolean refused = node.in.op == Instruction.GC_PREFIX && node.in.sub == Instruction.BR_ON_CAST_FAIL;
					this.arrivals.merge(target, refused ? Way.MISSED : way, Way::or);
				}
			}
			return node.transfers() || node.is(Instruction.CALL) && this.never.get((int) node.in.a) ? Way.NONE : way;
		}

		private Way behind(Frame frame, Way way) {
			for (Frame landing : frame.landings) {
				this.arrivals.merge(landing, Way.MISSED, Way::or);
			}
			boolean passes = frame.op == Instruction.LOOP || frame.op == Instruction.IF && frame.other == null;
			Way end = passes ? way : Way.NONE;
			for (List<Node> arm : frame.arms()) {
				end = end.or(ways(arm, way));
			}
			if (frame.op != Instruction.LOOP) {
				end = end.or(this.arrivals.getOrDefault(frame, Way.NONE));
				if (end == Way.NONE && this.tested.contains(frame)) {
					end = Way.STRAIGHT;
				}
			}
			return end;
		}

		private int outermost(Frame[] targets) {
			int outermost = Integer.MAX_VALUE;
			for (Frame target : targets) {
				outermost = Math.min(outermost, Objects.requireNonNull(this.depths.get(target)));
			}
			return outermost;
		}

	}

}
