package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

import am.ik.wasm.WasmBodyTree.Frame;
import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * Builds a literal where it is read, when that is one place and it runs once, or on the
 * way to a trap or a throw. The start function builds every literal a body names into a
 * global of its own, for the bodies that run again and again; for a message named where
 * it is thrown, the global's declaration and the store into it are more bytes than the
 * call that builds it there.
 * <p>
 * A place is on the way to a trap or a throw where no path from it leaves the arm it
 * stands in: by its end, by a branch to a frame around it, by a return. An arm that fills
 * a global found null runs once, and so does what the host starts the module with. And
 * where every call of a function is such a place, or stands outside the loops of a
 * function that runs once, what the function holds outside its own loops is no more often
 * run either.
 * <p>
 * Nothing is renumbered. The store into the global stays, one no body reads, which
 * {@link WasmWriteOnlyGlobals} takes.
 */
public final class WasmColdLiterals {

	private static final int SEC_TYPE = 1;

	private static final int SEC_START = 8;

	private static final int SEC_CODE = 10;

	/** How often a place of a body runs. */
	private enum Place {

		/** Again and again: it stands in a loop. */
		LOOPED,

		/** As often as the function. */
		PLAIN,

		/** Once: to fill a global, or with a trap or a throw behind it. */
		ONCE

	}

	/** The memory's bytes a literal is made of. */
	private record Literal(int offset, int length) {
	}

	private record Call(int caller, int callee, Place place) {
	}

	private record Read(int caller, Node node, Place place) {
	}

	/**
	 * How control leaves a node: whether it comes to the next one, and the depth of the
	 * outermost frame it may go to instead, the function's being 0.
	 */
	private record Exit(boolean falls, int outermost) {
	}

	private WasmColdLiterals() {
	}

	/**
	 * Builds a module's literals where they are read.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param literals the globals that hold one, which no function assigns but by
	 * {@code i32.const OFFSET; i32.const LENGTH; call F; global.set G} in the start
	 * function or in one it calls
	 * @param build the function that makes a literal of an offset and a length
	 * @param single the functions that run once whatever calls them, the one the host
	 * starts the module with among them
	 * @return the module with the literals read in one such place built there; the input
	 * itself where there are none
	 */
	public static byte[] build(byte[] module, IntPredicate literals, int build, IntPredicate single) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (typeSec == null || codeSec == null) {
			return module;
		}
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		boolean[] reachable = WasmTreeShaker.reachableBodies(sections, entries);
		BitSet once = readOnce(entries, reachable, literals);
		if (once.isEmpty()) {
			return module;
		}
		int[] functionTypes = WasmSections.functionTypes(sections);
		int imported = functionTypes.length - entries.size();
		WasmFrameEnds.Context context = new WasmFrameEnds.Context(WasmCodeModel.parseTypeSection(typeSec.payload()),
				functionTypes, imported, WasmCodeModel.globalTypes(sections));
		int threads = WasmParallel.threads();
		@Nullable WasmBodyTree[] trees = new WasmBodyTree[entries.size()];
		WasmParallel.forEach(entries.size(), threads, d -> {
			if (reachable[d]) {
				trees[d] = WasmDeadEnds.read(entries.get(d), imported + d, context);
			}
		});
		BitSet never = WasmDeadEnds.never(trees, context, threads);
		@Nullable Walk[] walks = new Walk[entries.size()];
		WasmParallel.forEach(entries.size(), threads, d -> {
			WasmBodyTree tree = trees[d];
			if (tree != null) {
				Walk walk = new Walk(imported + d, never, once);
				walk.body(tree.root);
				walks[d] = walk;
			}
		});
		Map<Integer, List<Call>> calls = new HashMap<>();
		Map<Integer, Literal> built = new HashMap<>();
		// The functions that may run other than by a call the walk sees.
		BitSet open = WasmInstanceRoom.referenced(sections);
		@Nullable Section startSec = WasmSections.find(sections, SEC_START);
		if (startSec != null) {
			open.set(WasmSections.readU(startSec.payload(), new int[] { 0 }));
		}
		for (int d = 0; d < walks.length; d++) {
			Walk walk = walks[d];
			if (walk != null) {
				walk.calls.forEach(call -> calls.computeIfAbsent(call.callee(), f -> new ArrayList<>()).add(call));
				built.putAll(walk.literals);
			}
			else if (reachable[d]) {
				WasmSections.scanBody(entries.get(d))
					.stream()
					.filter(r -> r.kind() == RefKind.FUNC)
					.forEach(r -> open.set(r.index()));
			}
		}
		BitSet cold = new BitSet();
		IntStream.range(imported, functionTypes.length).filter(single).forEach(cold::set);
		spread(cold, open, calls);
		boolean changed = false;
		for (int d = 0; d < walks.length; d++) {
			Walk walk = walks[d];
			List<Read> reads = walk == null ? List.of()
					: walk.reads.stream()
						.filter(read -> built.containsKey((int) read.node().in.a)
								&& runsOnce(read.place(), read.caller(), cold))
						.toList();
			if (!reads.isEmpty()) {
				entries.set(d, built(entries.get(d), reads, built, build));
				changed = true;
			}
		}
		if (!changed) {
			return module;
		}
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream(codeSec.payload().length);
		WasmSections.writeU(code, entries.size());
		for (byte[] entry : entries) {
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(s.id() == SEC_CODE ? new Section(SEC_CODE, code.toByteArray()) : s);
		}
		return WasmSections.assemble(rebuilt);
	}

	/** The globals of literals the module reads in one place. */
	private static BitSet readOnce(List<byte[]> entries, boolean[] reachable, IntPredicate literals) {
		BitSet once = new BitSet();
		BitSet again = new BitSet();
		for (int d = 0; d < reachable.length; d++) {
			if (!reachable[d]) {
				continue;
			}
			byte[] entry = entries.get(d);
			for (Ref r : WasmSections.scanBody(entry)) {
				if (r.kind() == RefKind.GLOBAL && (entry[r.start() - 1] & 0xff) == Instruction.GET_GLOBAL
						&& literals.test(r.index())) {
					(once.get(r.index()) ? again : once).set(r.index());
				}
			}
		}
		once.andNot(again);
		return once;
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

	/** A body with the literals built where it read their globals. */
	private static byte[] built(byte[] entry, List<Read> reads, Map<Integer, Literal> literals, int build) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length + 8 * reads.size());
		int copied = 0;
		for (Read read : reads) {
			WasmCodeModel.Instr in = read.node().in;
			Literal literal = Objects.requireNonNull(literals.get((int) in.a));
			out.write(entry, copied, in.start - copied);
			out.write(Instruction.I32_CONST);
			WasmSections.writeS(out, literal.offset());
			out.write(Instruction.I32_CONST);
			WasmSections.writeS(out, literal.length());
			out.write(Instruction.CALL);
			WasmSections.writeU(out, build);
			copied = in.end;
		}
		out.write(entry, copied, entry.length - copied);
		return out.toByteArray();
	}

	/** Finds how often what one body calls and reads runs. */
	private static final class Walk {

		private final int function;

		/** The functions that never return. */
		private final BitSet never;

		/** The globals whose reads are wanted. */
		private final BitSet once;

		final List<Call> calls = new ArrayList<>();

		/** In the order of the code. */
		final List<Read> reads = new ArrayList<>();

		/** What the body stores into such globals. */
		final Map<Integer, Literal> literals = new HashMap<>();

		private final Map<Frame, Integer> depths = new IdentityHashMap<>();

		private final Map<Frame, Exit> exits = new IdentityHashMap<>();

		Walk(int function, BitSet never, BitSet once) {
			this.function = function;
			this.never = never;
			this.once = once;
		}

		void body(Frame root) {
			this.depths.put(root, 0);
			arm(root.body, 0, Place.PLAIN);
		}

		private void arm(List<Node> nodes, int depth, Place place) {
			int ending = ending(nodes, depth);
			for (int i = 0; i < nodes.size(); i++) {
				Node node = nodes.get(i);
				Place here = i < ending ? place : Place.ONCE;
				int index = (int) node.in.a;
				Frame frame = node.frame;
				if (frame != null) {
					// (a frame behind the end of its arm was not asked for its exits)
					this.depths.put(frame, depth + 1);
					Place inside = frame.op == Instruction.LOOP && frame.uses > 0 ? Place.LOOPED
							: fills(nodes, i) ? Place.ONCE : here;
					for (List<Node> arm : frame.arms()) {
						arm(arm, depth + 1, arm == frame.other ? here : inside);
					}
				}
				else if (node.is(Instruction.CALL) || node.is(Instruction.RETURN_CALL)) {
					this.calls.add(new Call(this.function, index, here));
				}
				else if (node.is(Instruction.GET_GLOBAL) && this.once.get(index)) {
					this.reads.add(new Read(this.function, node, here));
				}
				else if (node.is(Instruction.SET_GLOBAL) && this.once.get(index) && i > 2
						&& nodes.get(i - 1).is(Instruction.CALL) && nodes.get(i - 2).is(Instruction.I32_CONST)
						&& nodes.get(i - 3).is(Instruction.I32_CONST)) {
					this.literals.put(index, new Literal((int) nodes.get(i - 3).in.a, (int) nodes.get(i - 2).in.a));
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

		// The index of the first node of an arm from which no path leaves the arm.
		private int ending(List<Node> nodes, int depth) {
			int at = 0;
			while (at < nodes.size() && exit(nodes.get(at), depth).falls()) {
				at++;
			}
			if (at == nodes.size() || exit(nodes.get(at), depth).outermost() <= depth) {
				return nodes.size();
			}
			while (at > 0 && exit(nodes.get(at - 1), depth).outermost() > depth) {
				at--;
			}
			return at;
		}

		// How control leaves a node of an arm of the frame at a depth.
		private Exit exit(Node node, int depth) {
			Frame frame = node.frame;
			if (frame != null) {
				Exit known = this.exits.get(frame);
				if (known == null) {
					known = exit(frame, depth + 1);
					this.exits.put(frame, known);
				}
				return known;
			}
			if (node.is(Instruction.CALL) || node.is(Instruction.RETURN_CALL)) {
				boolean returns = !this.never.get((int) node.in.a);
				return new Exit(returns && node.is(Instruction.CALL),
						returns && !node.is(Instruction.CALL) ? 0 : Integer.MAX_VALUE);
			}
			if (node.is(Instruction.RETURN_CALL_REF) || node.is(Instruction.RETURN_CALL_INDIRECT)) {
				return new Exit(false, 0);
			}
			return new Exit(!node.transfers(), outermost(node.targets));
		}

		private Exit exit(Frame frame, int depth) {
			this.depths.put(frame, depth);
			int outermost = outermost(frame.landings);
			boolean falls = frame.op == Instruction.IF && frame.other == null
					|| frame.op != Instruction.LOOP && frame.uses > 0;
			for (List<Node> arm : frame.arms()) {
				boolean through = true;
				for (Node node : arm) {
					Exit exit = exit(node, depth);
					outermost = Math.min(outermost, exit.outermost());
					through &= exit.falls();
				}
				falls |= through;
			}
			return new Exit(falls, outermost);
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
