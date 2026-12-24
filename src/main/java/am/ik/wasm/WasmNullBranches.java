package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import am.ik.wasm.WasmBodyTree.Frame;
import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.GlobalType;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A reference tested for null and then read again from the local that kept it, as the
 * branch that keeps it on the stack: {@code X; local.tee L; ref.is_null; if (result T) Y
 * else local.get L end} is {@code block (result T) X; br_on_non_null 0; Y; end}, and so
 * where the {@code if} leaves, or stores its value in {@code L}, in front of the
 * {@code local.get L}. Where a null is answered with a constant at the end of a frame,
 * the constant comes first: {@code C; X; br_on_null T} and what the {@code else} did with
 * the reference. A local nothing else reads is not written any more. In front of the
 * merge of the locals ({@link WasmLocalCoalesce}), which gives such a local other values
 * to hold.
 */
public final class WasmNullBranches {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	private WasmNullBranches() {
	}

	/**
	 * Rewrites the tests of every body the code model reads.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module with the branches; the input itself when it has none
	 */
	public static byte[] rewrite(byte[] module) {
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
		int bodies = entries.size();
		int imported = functionTypes.length - bodies;
		byte[][] done = new byte[bodies][];
		WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
			byte[] entry = entries.get(d);
			done[d] = entry;
			try {
				FuncType type = types.func(functionTypes[imported + d]);
				WasmBodyTree tree = WasmBodyTree.of(entry, type, types, functionTypes);
				if (tree != null && tree.measure() && new Body(tree, globals).rewrite()) {
					byte[] out = tree.write();
					if (out.length < entry.length) {
						done[d] = out;
					}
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
			count(tree.root.body, this.reads);
		}

		private static void count(List<Node> nodes, int[] reads) {
			for (Node node : nodes) {
				if (node.is(Instruction.GET_LOCAL)) {
					reads[(int) node.in.a]++;
				}
				if (node.frame != null) {
					for (List<Node> arm : node.frame.arms()) {
						count(arm, reads);
					}
				}
			}
		}

		boolean rewrite() {
			rewrite(this.tree.root, this.tree.root.body, false);
			return this.changed;
		}

		private void rewrite(Frame frame, List<Node> nodes, boolean inTry) {
			for (int i = 0; i < nodes.size(); i++) {
				Frame inner = nodes.get(i).frame;
				if (inner == null) {
					continue;
				}
				for (List<Node> arm : inner.arms()) {
					rewrite(inner, arm, inTry || inner.op == Instruction.TRY_TABLE);
				}
				i = test(frame, nodes, i, inTry);
			}
		}

		// The if at i behind a null test of a local; answers where to go on.
		private int test(Frame frame, List<Node> nodes, int i, boolean inTry) {
			Frame test = Objects.requireNonNull(nodes.get(i).frame);
			int at = i - 1;
			boolean negated = at >= 0 && nodes.get(at).is(Instruction.I32_EQZ);
			if (negated) {
				at--;
			}
			if (test.op != Instruction.IF || test.uses > 0 || !test.params.isEmpty() || test.results.size() > 1
					|| at < 1 || !nodes.get(at).is(Instruction.REF_IS_NULL)) {
				return i;
			}
			Node kept = nodes.get(at - 1);
			if (!kept.is(Instruction.TEE_LOCAL) && !kept.is(Instruction.GET_LOCAL)) {
				return i;
			}
			int local = (int) kept.in.a;
			boolean tee = kept.is(Instruction.TEE_LOCAL);
			List<Node> onNull = negated ? test.other : test.body;
			List<Node> onValue = negated ? test.body : test.other;
			if (onNull == null) {
				return i;
			}
			// The value's instructions, the tee behind them where something else reads
			// the local.
			int from = tee ? WasmBodyTree.start(nodes, at - 1) : at - 1;
			if (from < 0) {
				return i;
			}
			List<Node> value = new ArrayList<>(nodes.subList(from, tee ? at - 1 : at));
			int behind = i + 1;
			ValType type = this.tree.locals.get(local);
			// The block, its type, the branch and the end.
			int block = 4 + WasmBodyTree.typeSize(List.of(type));
			boolean store = false;
			boolean keep = false;
			if (onValue != null && !onValue.isEmpty()) {
				if (!reads(onValue.get(0), local)) {
					return i;
				}
				if (onValue.size() > 1) {
					return used(frame, nodes, i, from, value, onNull, onValue, kept);
				}
				type = test.results.get(0);
				keep = tee && --this.reads[local] > 0;
			}
			else {
				boolean read = behind < nodes.size() && reads(nodes.get(behind), local);
				Node last = onNull.isEmpty() ? null : onNull.get(onNull.size() - 1);
				if (last == null) {
					return i;
				}
				if (last.transfers()) {
					if (!read) {
						return i;
					}
					keep = tee && this.reads[local] > 1;
					if ((tee ? 8 : 6) <= block + (keep ? 2 : 0)) {
						return i;
					}
					this.reads[local]--;
					behind++;
				}
				else if (last.is(Instruction.SET_LOCAL) && last.in.a == local && (tee || read)) {
					onNull = onNull.subList(0, onNull.size() - 1);
					int others = this.reads[local] - (read ? 1 : 0);
					store = others > 0;
					// What the arm reads is the null, and what a place it goes to on its
					// way.
					int[] own = new int[this.reads.length];
					count(onNull, own);
					keep = tee && (own[local] > 0 || others > 0 && (inTry || branches(onNull)));
					if (!read && !store || (tee ? 8 : 6) + (read ? 2 : 0) <= block + (keep ? 2 : 0) + (store ? 2 : 0)) {
						return i;
					}
					if (read) {
						this.reads[local]--;
						behind++;
					}
				}
				else {
					return i;
				}
			}
			List<Node> body = new ArrayList<>(value);
			if (keep) {
				body.add(kept);
			}
			Node opened = Frame.open(Instruction.BLOCK, List.of(type), body);
			Frame made = Objects.requireNonNull(opened.frame);
			made.body.add(Node.of(Instruction.BR_ON_NON_NULL, -1, made));
			made.body.addAll(onNull);
			boolean readBehind = behind > i + 1;
			nodes.subList(from, behind).clear();
			nodes.add(from, opened);
			if (store) {
				nodes.add(from + 1, Node.of(readBehind ? Instruction.TEE_LOCAL : Instruction.SET_LOCAL, local));
			}
			measured(opened, kept, value);
			this.changed = true;
			return from;
		}

		// Whether a branch stands in the nodes.
		private static boolean branches(List<Node> nodes) {
			for (Node node : nodes) {
				if (node.targets.length > 0) {
					return true;
				}
				if (node.frame != null) {
					for (List<Node> arm : node.frame.arms()) {
						if (branches(arm)) {
							return true;
						}
					}
				}
			}
			return false;
		}

		private static boolean reads(Node node, int local) {
			return node.is(Instruction.GET_LOCAL) && node.in.a == local;
		}

		// The heights around what a block now holds.
		private static void measured(Node block, Node kept, List<Node> value) {
			int height = value.isEmpty() ? kept.before : value.get(0).before;
			block.before = height;
			block.least = height;
		}

		// The same where the other arm goes on with the reference. A constant for a null
		// comes first and leaves with the branch; anything else stands behind a block
		// the null leaves, where the arm leaves too or the frame ends behind the if.
		private int used(Frame frame, List<Node> nodes, int i, int from, List<Node> value, List<Node> onNull,
				List<Node> onValue, Node kept) {
			int local = (int) kept.in.a;
			boolean tee = kept.is(Instruction.TEE_LOCAL);
			boolean keep = tee && this.reads[local] > 1;
			Frame test = Objects.requireNonNull(nodes.get(i).frame);
			List<Node> rest = new ArrayList<>(onValue.subList(1, onValue.size()));
			boolean leaves = rest.get(rest.size() - 1).transfers();
			@Nullable Frame end = i == nodes.size() - 1 && test.base == frame.base ? frame.end() : null;
			boolean constant = onNull.size() == 1 && onNull.get(0).constant(this.globals);
			if (test.results.isEmpty() ? !leaves && end == null || constant : !constant && !leaves && end == null) {
				return i;
			}
			// What the two spell besides the arms: a tee or a get, the test, the if, the
			// else, the get and the end, against the get, the tee, the branch, a block
			// around them and the branch the arm leaves with.
			int saving = 9 - (tee ? 0 : 2) - (keep ? 2 : 0) - 2;
			Frame made = null;
			if (!constant || end == null) {
				saving -= 3;
			}
			if (!leaves) {
				saving -= end == this.tree.root ? 1 : 2;
			}
			if (saving <= 0) {
				return i;
			}
			if (tee) {
				this.reads[local]--;
			}
			List<Node> list = new ArrayList<>();
			if (constant) {
				list.add(onNull.get(0));
			}
			list.addAll(value);
			if (keep) {
				list.add(kept);
			}
			Node block = null;
			if (!constant || end == null) {
				block = Frame.open(Instruction.BLOCK, constant ? test.results : List.of(), list);
				made = Objects.requireNonNull(block.frame);
				list = made.body;
			}
			Frame target = made != null ? made : Objects.requireNonNull(end);
			list.add(Node.of(Instruction.BR_ON_NULL, -1, target));
			list.addAll(rest);
			if (!leaves) {
				list.add(Node.of(Instruction.BR, -1, constant ? target : Objects.requireNonNull(end)));
			}
			nodes.subList(from, i + 1).clear();
			if (block != null) {
				measured(block, kept, value);
				nodes.add(from, block);
				if (!constant) {
					nodes.addAll(from + 1, onNull);
				}
			}
			else {
				nodes.addAll(from, list);
			}
			this.changed = true;
			return from;
		}

	}

}
