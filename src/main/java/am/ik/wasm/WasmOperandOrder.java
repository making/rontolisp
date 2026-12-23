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
 * computed where it is taken: {@code P; local.set A; Q; local.get A} is
 * {@code Q; P; local.tee A} where {@code Q} only pushes values {@code P} does not change,
 * and without the {@code tee} where nothing else reads {@code A}. {@code P} may call and
 * throw: {@code Q} does neither, so nothing sees which came first. The other half of
 * {@link WasmLocalSink}, which moves a {@code P} that does nothing else past anything.
 * The local is what keeps the operand stack shallow where a program builds a long list in
 * runs, each over the one before it, so {@code P} moves over no more than a few values.
 */
public final class WasmOperandOrder {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	/**
	 * The most values the operand stack holds at once while a moved operand is computed,
	 * the ones in front of it among them: an engine's compiler takes a time of the values
	 * a call finds there.
	 */
	private static final int MAX_HELD = 16;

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
				if (tree != null && tree.measure() && order(tree, globals)) {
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
	 * @return whether it changed
	 */
	static boolean order(WasmBodyTree tree, List<GlobalType> globals) {
		return new Body(tree, globals).order();
	}

	/** One body. */
	private static final class Body {

		private final WasmBodyTree tree;

		private final List<GlobalType> globals;

		/** The reads of every local. */
		private final int[] reads;

		private boolean changed;

		Body(WasmBodyTree tree, List<GlobalType> globals) {
			this.tree = tree;
			this.globals = globals;
			this.reads = new int[tree.locals.size()];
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
			order(this.tree.root);
			return this.changed;
		}

		private void order(Frame frame) {
			for (List<Node> arm : frame.arms()) {
				for (int i = 0; i < arm.size(); i++) {
					Node node = arm.get(i);
					if (node.frame != null) {
						order(node.frame);
					}
					else if (node.is(Instruction.SET_LOCAL) && node.before != WasmBodyTree.UNREACHABLE) {
						int from = order(arm, i);
						if (from >= 0) {
							// The store in front of the operands may be next to its load
							// now.
							while (from > 0 && !arm.get(from).is(Instruction.SET_LOCAL)) {
								from--;
							}
							i = from - 1;
						}
					}
				}
			}
		}

		// The store at i and the load behind what it waits for; answers where the
		// operands stand now, or -1.
		private int order(List<Node> nodes, int i) {
			int local = (int) nodes.get(i).in.a;
			int height = nodes.get(i).least;
			BitSet read = new BitSet();
			boolean global = false;
			int j = i + 1;
			for (; j < nodes.size(); j++) {
				Node node = nodes.get(j);
				if (node.is(Instruction.GET_LOCAL)) {
					if (node.in.a == local) {
						break;
					}
					read.set((int) node.in.a);
				}
				else if (node.is(Instruction.GET_GLOBAL)) {
					global |= !node.constant(this.globals);
				}
				else if (!node.computes() || node.least < height) {
					return -1;
				}
			}
			if (j == nodes.size()) {
				return -1;
			}
			// With nothing waiting, what computes the value stays where it is.
			int from = j == i + 1 ? i : WasmBodyTree.start(nodes, i);
			if (from < 0) {
				return -1;
			}
			List<Node> value = new ArrayList<>(nodes.subList(from, i));
			if (!read.isEmpty() || global) {
				for (Node node : value) {
					if (changes(node, read, global)) {
						return -1;
					}
				}
			}
			int under = nodes.get(j).before - height;
			if (under + held(value, height) > MAX_HELD) {
				return -1;
			}
			Node load = nodes.get(j);
			List<Node> waiting = new ArrayList<>(nodes.subList(i + 1, j));
			nodes.subList(from, j + 1).clear();
			for (Node node : value) {
				node.before += under;
				node.least += under;
			}
			if (--this.reads[local] > 0) {
				Node tee = Node.of(Instruction.TEE_LOCAL, local);
				tee.before = load.before + 1;
				tee.least = load.before;
				value.add(tee);
			}
			nodes.addAll(from, value);
			nodes.addAll(from, waiting);
			this.changed = true;
			return from;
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
