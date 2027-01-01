package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import am.ik.wasm.WasmBodyTree.Frame;
import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * The calls that do not come back. A function no path of which comes to its end or to a
 * {@code return} never returns, and nothing behind a call of it runs: what stands there
 * in the call's frame goes, and what stands behind that frame where nothing else leads
 * there. An {@code unreachable} says so in its place, but where what the call leaves is
 * what the frame is to leave.
 */
public final class WasmDeadEnds {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	/** The functions that never return. */
	private final BitSet never;

	private final WasmFrameEnds.Context context;

	/** What a body loses, null where the walk only looks. */
	private final @Nullable Cut cut;

	/** The frames a branch or a catch that may run names. */
	private final Set<Frame> named = Collections.newSetFromMap(new IdentityHashMap<>());

	/** The functions that never return a way through the body ends at a call of. */
	private final BitSet ends = new BitSet();

	/** Whether the function comes back other than by its body's end. */
	private boolean returns;

	private boolean changed;

	/** What becomes of the code behind a call that does not come back. */
	enum Cut {

		/** An {@code unreachable}. */
		MARKED,

		/** Nothing where the body is valid without one. */
		BARE

	}

	private WasmDeadEnds(BitSet never, WasmFrameEnds.Context context, @Nullable Cut cut) {
		this.never = never;
		this.context = context;
		this.cut = cut;
	}

	/**
	 * Puts an {@code unreachable} behind every call that does not come back in place of
	 * what stands there, which the passes behind this one take for a transfer.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module; the input itself where every such call has one
	 */
	public static byte[] mark(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (typeSec == null || functionSec == null || codeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		int[] functionTypes = WasmSections.functionTypes(sections);
		byte[][] entries = WasmSections.parseCodeEntries(codeSec.payload()).toArray(new byte[0][]);
		byte[][] marked = cut(entries, new WasmFrameEnds.Context(types, functionTypes,
				functionTypes.length - entries.length, WasmCodeModel.globalTypes(sections)), Cut.MARKED,
				WasmParallel.threads());
		if (Arrays.equals(marked, entries)) {
			return module;
		}
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream(codeSec.payload().length);
		WasmSections.writeU(code, marked.length);
		for (byte[] entry : marked) {
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(s.id() == SEC_CODE ? new Section(SEC_CODE, code.toByteArray()) : s);
		}
		return WasmSections.assemble(rebuilt);
	}

	/**
	 * Takes what does not run out of the bodies.
	 * @param entries the code entries of the module
	 * @param context the module
	 * @param cut what is to stand there instead
	 * @param threads the threads to spread them over
	 * @return the entries, the same array for a body nothing goes of
	 */
	static byte[][] cut(byte[][] entries, WasmFrameEnds.Context context, Cut cut, int threads) {
		int imported = context.imported();
		@Nullable WasmBodyTree[] trees = new WasmBodyTree[entries.length];
		WasmParallel.forEach(entries.length, threads, d -> trees[d] = read(entries[d], imported + d, context));
		BitSet never = never(trees, context, threads);
		byte[][] left = entries.clone();
		WasmParallel.forEach(entries.length, threads, d -> {
			WasmBodyTree tree = trees[d];
			if (tree != null) {
				WasmDeadEnds walk = new WasmDeadEnds(never, context, cut);
				walk.falls(tree.root.body, tree.root);
				if (walk.changed) {
					left[d] = tree.write();
				}
			}
		});
		return left;
	}

	/**
	 * A body as a tree, measured.
	 * @param entry the code entry
	 * @param function the function's index
	 * @param context the module
	 * @return the tree, or null for a body the code model does not read
	 */
	static @Nullable WasmBodyTree read(byte[] entry, int function, WasmFrameEnds.Context context) {
		return WasmBodyRefusal.attempt(null, () -> {
			WasmBodyTree tree = WasmBodyTree.of(entry, context.function(function), context.types(),
					context.functionTypes());
			return tree != null && tree.measure() ? tree : null;
		});
	}

	/**
	 * The functions that never return: all of them until a path back is found, so that
	 * one that does nothing but call itself is one.
	 * @param trees the bodies, measured; null for one the code model does not read, which
	 * is taken to return
	 * @param context the module
	 * @param threads the threads to spread them over
	 * @return the functions, by index
	 */
	static BitSet never(@Nullable WasmBodyTree[] trees, WasmFrameEnds.Context context, int threads) {
		int imported = context.imported();
		BitSet never = new BitSet();
		for (int d = 0; d < trees.length; d++) {
			never.set(imported + d, trees[d] != null);
		}
		// The functions to walk: each once, then again when one a walk of it ended at is
		// found to return. And those that wait for each.
		BitSet left = (BitSet) never.clone();
		Map<Integer, BitSet> waiting = new HashMap<>();
		while (!left.isEmpty()) {
			int[] asked = left.stream().toArray();
			@Nullable BitSet[] ends = new BitSet[asked.length];
			WasmParallel.forEach(asked.length, threads, k -> {
				WasmBodyTree tree = Objects.requireNonNull(trees[asked[k] - imported]);
				WasmDeadEnds walk = new WasmDeadEnds(never, context, null);
				boolean back = walk.falls(tree.root.body, tree.root) || walk.returns || walk.named.contains(tree.root);
				ends[k] = back ? null : walk.ends;
			});
			left.clear();
			for (int k = 0; k < asked.length; k++) {
				@Nullable BitSet at = ends[k];
				if (at == null) {
					never.clear(asked[k]);
					left.or(waiting.getOrDefault(asked[k], new BitSet()));
				}
				else {
					for (int f = at.nextSetBit(0); f >= 0; f = at.nextSetBit(f + 1)) {
						waiting.computeIfAbsent(f, called -> new BitSet()).set(asked[k]);
						left.set(asked[k], left.get(asked[k]) || !never.get(f));
					}
				}
			}
			left.and(never);
		}
		return never;
	}

	// Whether control comes to the end of a frame's arm.
	private boolean falls(List<Node> nodes, Frame in) {
		for (int i = 0; i < nodes.size(); i++) {
			Node node = nodes.get(i);
			if (!(node.frame != null ? falls(node.frame) : falls(node))) {
				if (this.cut != null) {
					end(nodes, i, in, this.cut);
				}
				return false;
			}
		}
		return true;
	}

	private boolean falls(Frame frame) {
		boolean falls = frame.op == Instruction.IF && frame.other == null;
		for (List<Node> arm : frame.arms()) {
			falls |= falls(arm, frame);
		}
		Collections.addAll(this.named, frame.landings);
		return falls || frame.op != Instruction.LOOP && this.named.contains(frame);
	}

	private boolean falls(Node node) {
		Collections.addAll(this.named, node.targets);
		boolean tail = node.is(Instruction.RETURN_CALL);
		boolean ends = (tail || node.is(Instruction.CALL)) && this.never.get((int) node.in.a);
		if (ends) {
			this.ends.set((int) node.in.a);
		}
		this.returns |= tail && !ends || node.is(Instruction.RETURN_CALL_REF)
				|| node.is(Instruction.RETURN_CALL_INDIRECT);
		return !ends && !node.transfers();
	}

	// Has the arm end with the node at i, which nothing falls out of.
	private void end(List<Node> nodes, int i, Frame in, Cut cut) {
		Node node = nodes.get(i);
		List<Node> behind = nodes.subList(i + 1, nodes.size());
		boolean ends = node.transfers() || cut == Cut.BARE && node.least == in.base && leaves(node).equals(in.results);
		if (ends ? behind.isEmpty() : behind.size() == 1 && behind.get(0).is(Instruction.UNREACHABLE)) {
			return;
		}
		behind.clear();
		if (!ends) {
			nodes.add(Node.of(Instruction.UNREACHABLE, -1));
		}
		this.changed = true;
	}

	private List<ValType> leaves(Node node) {
		return node.frame != null ? node.frame.results : this.context.function((int) node.in.a).results();
	}

}
