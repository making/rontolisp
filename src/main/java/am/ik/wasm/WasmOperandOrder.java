package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

import am.ik.wasm.WasmBodyTree.Frame;
import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.GlobalType;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * An operand computed into a local while the ones in front of it wait to be pushed,
 * computed where it is taken: {@code P; local.set A; X; local.get A} is
 * {@code X; P; local.tee A} where {@code X} only pushes values {@code P} does not change,
 * and without the {@code tee} where nothing else reads {@code A}. {@code P} may call and
 * throw: {@code X} does neither, so nothing sees which came first. The other half of
 * {@link WasmLocalSink}, which moves a {@code P} that does nothing else past anything.
 * <p>
 * At the ends of the frames ({@link WasmFrameEnds}) the value is held on the operand
 * stack too while something runs between the two:
 * {@code U; P; local.set A; Q; X; local.get A} is {@code X; P; local.tee A; U; Q} where
 * {@code U} and {@code X} only push values, {@code Q} takes {@code U}'s and leaves none,
 * and nothing they move over changes what they read. A branch out of {@code Q}, a return
 * and a throw discard the value, and control comes back to the load past the store alone,
 * in front of it in its frame. The {@code tee} no path reads is {@link WasmLocalSink}'s.
 * <p>
 * The local is what keeps the operand stack shallow where a program builds a long list in
 * runs, each over the one before it, so no more than a few values stand under what runs.
 */
public final class WasmOperandOrder {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	/**
	 * The most values the operand stack holds at once while a moved operand is computed,
	 * the ones in front of it among them, and while something runs over a held value, all
	 * of the function's: an engine's compiler takes a time of the values a call finds
	 * there.
	 */
	private static final int MAX_HELD = 16;

	/** The most instructions of its frame between a value's store and its load. */
	private static final int MAX_WALK = 1 << 10;

	private WasmOperandOrder() {
	}

	/**
	 * Orders the operands of every body the code model reads.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param reachableOnly whether {@link WasmTreeShaker} is to follow, which drops the
	 * bodies no export or start function reaches: they stay as they are
	 * @return the module with the operands in order; the input itself when they are
	 */
	public static byte[] order(byte[] module, boolean reachableOnly) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (typeSec == null || functionSec == null || codeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		int[] functionTypes = WasmSections.functionTypes(sections);
		List<GlobalType> globals = WasmCodeModel.globalTypes(sections);
		boolean @Nullable [] reachable = reachableOnly ? WasmTreeShaker.reachableBodies(sections, entries) : null;
		int bodies = entries.size();
		int imported = functionTypes.length - bodies;
		byte[][] done = new byte[bodies][];
		WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
			byte[] entry = entries.get(d);
			done[d] = entry;
			if (reachable != null && !reachable[d]) {
				return;
			}
			try {
				FuncType type = types.func(functionTypes[imported + d]);
				WasmBodyTree tree = WasmBodyTree.of(entry, type, types, functionTypes);
				if (tree != null && tree.measure() && order(tree, globals, false)) {
					done[d] = tree.write();
				}
			}
			catch (RuntimeException ex) {
				// A body outside the code model's subset stays as it is.
			}
		});
		boolean changed = false;
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(code, bodies);
		for (int d = 0; d < bodies; d++) {
			changed |= done[d] != entries.get(d);
			WasmSections.writeU(code, done[d].length);
			WasmSections.writeRaw(code, done[d]);
		}
		if (!changed) {
			return module;
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(s.id() == SEC_CODE ? new Section(SEC_CODE, code.toByteArray()) : s);
		}
		return WasmSections.assemble(rebuilt);
	}

	/**
	 * Orders the operands of one body.
	 * @param tree the body, measured
	 * @param globals the module's globals
	 * @param holds whether a value may be held while something runs that does more than
	 * push operands
	 * @return whether it changed
	 */
	static boolean order(WasmBodyTree tree, List<GlobalType> globals, boolean holds) {
		return new Body(tree, globals, holds).order();
	}

	/** One body. */
	private static final class Body {

		private final WasmBodyTree tree;

		private final List<GlobalType> globals;

		private final boolean holds;

		/** The loads of every local. */
		private final int[] reads;

		/** The stores the walk came past, of the frame it is in and those around it. */
		private final List<Node> stores = new ArrayList<>();

		/**
		 * The number in {@code stores}, from 1, of the one a load of the local takes its
		 * value from where the walk is; 0 where that is not known. A load in front of
		 * that place may stand in front of the store too.
		 */
		private final int[] stored;

		private boolean changed;

		Body(WasmBodyTree tree, List<GlobalType> globals, boolean holds) {
			this.tree = tree;
			this.globals = globals;
			this.holds = holds;
			this.reads = new int[tree.locals.size()];
			this.stored = new int[tree.locals.size()];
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

		boolean order() {
			order(this.tree.root.body);
			return this.changed;
		}

		private void order(List<Node> nodes) {
			int outer = this.stores.size();
			for (int i = 0; i < nodes.size(); i++) {
				Node node = nodes.get(i);
				if (node.frame != null) {
					node.frame.arms().forEach(this::order);
				}
				else if (node.is(Instruction.GET_LOCAL)) {
					i = order(nodes, i, outer);
				}
				else if (node.is(Instruction.SET_LOCAL) && node.before != WasmBodyTree.UNREACHABLE) {
					this.stores.add(node);
					this.stored[(int) node.in.a] = this.stores.size();
				}
				else if (node.is(Instruction.SET_LOCAL) || node.is(Instruction.TEE_LOCAL)) {
					this.stored[(int) node.in.a] = 0;
				}
			}
			for (int i = this.stores.size(); i > outer; i--) {
				this.stored[(int) this.stores.remove(i - 1).in.a] = 0;
			}
		}

		// The load at j, of a value stored in its frame: behind the first `outer` stores.
		// Answers where the walk goes on.
		private int order(List<Node> nodes, int j, int outer) {
			Node load = nodes.get(j);
			int local = (int) load.in.a;
			if (this.stored[local] <= outer || load.before == WasmBodyTree.UNREACHABLE) {
				return j;
			}
			Node store = this.stores.get(this.stored[local] - 1);
			// The operands in front of the load begin at `first`, where the stack holds
			// the least it does behind the store.
			int first = j;
			int least = load.before;
			boolean pushes = true;
			int i = j - 1;
			for (; i >= 0 && nodes.get(i) != store; i--) {
				Node node = nodes.get(i);
				pushes &= node.computes();
				least = Math.min(least, node.least);
				if (pushes && node.before == least && nodes.get(first).before > least) {
					first = i;
				}
				if (!pushes && (!this.holds || nodes.get(first).before > least) || load.before - least > MAX_HELD
						|| j - i > MAX_WALK) {
					return j;
				}
			}
			if (i < 0) {
				// The load is one looked at again, and the store stands behind it.
				return j;
			}
			int height = store.least;
			if (nodes.get(first).before > least || least < height && !this.holds) {
				return j;
			}
			int over = load.before - least;
			boolean runs = first > i + 1 || least < height;
			int from = i;
			int under = i;
			if (over > 0 || least < height) {
				from = WasmBodyTree.start(nodes, i);
				under = from;
				while (under > 0 && nodes.get(under).before > least && nodes.get(under - 1).computes()) {
					under--;
				}
				if (from < 0 || nodes.get(under).before != least || changes(nodes, first, j, from, first)
						|| changes(nodes, under, from, from, i + 1)) {
					return j;
				}
			}
			if (over + held(nodes.subList(from, i), height) > MAX_HELD && load.before > height
					|| runs && load.before + 1 + Math.max(held(nodes.subList(i + 1, first), least),
							held(nodes.subList(under, from), least)) > MAX_HELD) {
				return j;
			}
			List<Node> now = new ArrayList<>(nodes.subList(first, j));
			move(nodes.subList(from, i), load.before - height, now);
			if (--this.reads[local] > 0) {
				Node tee = Node.of(Instruction.TEE_LOCAL, local);
				tee.before = load.before + 1;
				tee.least = load.before;
				now.add(tee);
			}
			move(nodes.subList(under, from), over + 1, now);
			move(nodes.subList(i + 1, first), over + 1, now);
			nodes.subList(under, j + 1).clear();
			nodes.addAll(under, now);
			this.stored[local] = 0;
			this.changed = true;
			// The operands moved ahead are nearer to the stores in front of them.
			int behind = nodes.size() - under - now.size();
			for (int k = under, left = j - first; left > 0; k++, left--) {
				if (nodes.get(k).is(Instruction.GET_LOCAL)) {
					k = order(nodes, k, outer);
				}
			}
			return nodes.size() - behind - 1;
		}

		private static void move(List<Node> nodes, int up, List<Node> to) {
			for (Node node : nodes) {
				if (node.before != WasmBodyTree.UNREACHABLE) {
					node.before += up;
					node.least += up;
				}
				to.add(node);
			}
		}

		// Whether running the nodes from the one on to the other changes what the ones
		// from `first` on push.
		private boolean changes(List<Node> nodes, int first, int last, int from, int to) {
			BitSet read = new BitSet();
			boolean global = false;
			for (Node node : nodes.subList(first, last)) {
				if (node.is(Instruction.GET_LOCAL)) {
					read.set((int) node.in.a);
				}
				else if (node.is(Instruction.GET_GLOBAL)) {
					global |= !node.constant(this.globals);
				}
			}
			if (!read.isEmpty() || global) {
				for (Node node : nodes.subList(from, to)) {
					if (changes(node, read, global)) {
						return true;
					}
				}
			}
			return false;
		}

		// How many values over the height the nodes hold at once, the ones inside a frame
		// counted from what is under it.
		private static int held(List<Node> nodes, int height) {
			int most = 1;
			for (Node node : nodes) {
				if (node.before == WasmBodyTree.UNREACHABLE) {
					continue;
				}
				most = Math.max(most, node.before - height);
				if (node.frame != null) {
					for (List<Node> arm : node.frame.arms()) {
						most = Math.max(most, node.least - height + held(arm, node.frame.base));
					}
				}
			}
			return most;
		}

		// Whether running the node changes what the operands read.
		private static boolean changes(Node node, BitSet read, boolean global) {
			switch (node.in.op) {
				case Instruction.SET_LOCAL, Instruction.TEE_LOCAL -> {
					return read.get((int) node.in.a);
				}
				case Instruction.SET_GLOBAL, Instruction.CALL, Instruction.CALL_REF, Instruction.CALL_INDIRECT -> {
					return global;
				}
				default -> {
				}
			}
			if (node.frame != null) {
				for (List<Node> arm : node.frame.arms()) {
					for (Node inner : arm) {
						if (changes(inner, read, global)) {
							return true;
						}
					}
				}
			}
			return false;
		}

	}

}
