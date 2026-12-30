package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Objects;

import am.ik.wasm.WasmBodyTree.Frame;
import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmCodeModel.ArrayType;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.GlobalType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.StructType;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * What stands at the end of a frame, or right behind it, in fewer bytes, over a body's
 * frames as a tree ({@link WasmBodyTree}) and the heights of its operand stack:
 * <ul>
 * <li>a branch to where control goes without it, and the one an {@code if} without an
 * {@code else} ends in: what follows the {@code if} is its {@code else};</li>
 * <li>a branch to the end of a frame that is the last thing in another of its type names
 * the other, so {@link WasmUntargetedBlocks} finds the frame unnamed;</li>
 * <li>a {@code call} in front of a {@code return}, outside every {@code try_table}: a
 * {@code return_call};</li>
 * <li>a block only a {@code br_if} of its own ends leaves: an {@code if} of the negation
 * around what follows it; and an {@code if} a frame ends in, of the one arm a negated
 * condition runs: the {@code br_if} of the condition in front of the arm;</li>
 * <li>an {@code if} that does nothing but leave, with values it hands on otherwise: a
 * {@code br_if};</li>
 * <li>the instructions both arms of an {@code if} end in, or an arm that leaves and what
 * follows the {@code if}, once, behind its {@code end};</li>
 * <li>a value dropped behind a frame's end, dropped in front of it where that removes
 * more than it adds; one nothing but a {@code drop} takes, not made; and one a branch, a
 * {@code return} or a throw discards, not dropped;</li>
 * <li>a condition two tests make, {@code (if a b 0)}: joined by an {@code i32.and} where
 * {@code b} is a few instructions doing nothing else, and each test asking for itself
 * where an {@code if} without an {@code else} or a {@code br_if} asks;</li>
 * <li>a constant the {@code if}s of a frame leave with, or tests nested in each other's
 * arms answer with: pushed once in front of the first, and a {@code br_if} each;</li>
 * <li>a store into a local nothing reads, not made; an operand another waits for in a
 * local, computed where it is taken, and a value loaded back in its frame, held on the
 * stack in between ({@link WasmOperandOrder}): the rules leave more of all three.</li>
 * </ul>
 * Where they find no more, the locals of a body they changed ({@link WasmLocalSink}): the
 * stores no path reads any more and the locals read once; then the rules again. The
 * passes that look for the shape of an arm run in front of it.
 */
public final class WasmFrameEnds {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	/** More than a body takes: each round leaves fewer bytes than the one before it. */
	private static final int ROUNDS = 64;

	/** More bytes than a drop saves. */
	private static final int MANY = 1 << 16;

	/**
	 * The values a frame's instructions leave on the stack for a transfer to discard: an
	 * engine's baseline compiler keeps each in the function's machine frame.
	 */
	private static final int KEPT = 8;

	private WasmFrameEnds() {
	}

	/** A body's module: what its instructions' indices mean. */
	record Context(TypeSection types, int[] functionTypes, int imported, List<GlobalType> globals) {

		FuncType function(int index) {
			return this.types.func(this.functionTypes[index]);
		}

	}

	/**
	 * Shortens every body the code model reads.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module with the shorter bodies; the input itself when it has none
	 */
	public static byte[] shorten(byte[] module) {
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
		int imported = functionTypes.length - entries.size();
		Context context = new Context(types, functionTypes, imported, WasmCodeModel.globalTypes(sections));
		int bodies = entries.size();
		byte[][] done = new byte[bodies][];
		WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
			byte[] entry = entries.get(d);
			try {
				done[d] = shorten(entry, context.function(imported + d), context);
			}
			catch (RuntimeException ex) {
				// A body outside the code model's subset stays as it is.
				done[d] = entry;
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
	 * Shortens one body.
	 * @param entry the code entry
	 * @param type the function's type
	 * @param context the module's
	 * @return the shorter entry; the input itself where the rules find nothing
	 * @throws RuntimeException where the code model does not read the body
	 */
	static byte[] shorten(byte[] entry, FuncType type, Context context) {
		byte[] out = entry;
		for (int round = 0; round < ROUNDS; round++) {
			byte[] next = round(out, type, context);
			if (next == out && out != entry) {
				// Then the locals: the frames' ends and the operands' order leave stores
				// no path reads.
				next = WasmLocalSink.sinkBody(out, context.types(), type.params().size(), true);
			}
			if (next == out) {
				break;
			}
			out = next;
		}
		return out;
	}

	private static byte[] round(byte[] entry, FuncType type, Context context) {
		@Nullable WasmBodyTree tree = read(entry, type, context);
		if (tree == null) {
			return entry;
		}
		boolean changed = new Body(tree, context).shorten();
		if (WasmOperandOrder.order(tree, context.globals(), true) || changed) {
			byte[] next = written(tree, type, context);
			if (next.length < entry.length) {
				return next;
			}
			tree = Objects.requireNonNull(read(entry, type, context));
		}
		// Where the rules find no more: they compare heights, which a value that stays on
		// the stack changes. The drop that goes may have kept two instructions apart that
		// they read together.
		if (!new Body(tree, context).leave()) {
			return entry;
		}
		WasmOperandOrder.order(tree, context.globals(), true);
		byte[] next = written(tree, type, context);
		return next.length < entry.length ? next : entry;
	}

	// The body as a tree, measured; null where no rule reads it.
	private static @Nullable WasmBodyTree read(byte[] entry, FuncType type, Context context) {
		WasmBodyTree tree = WasmBodyTree.of(entry, type, context.types(), context.functionTypes());
		return tree != null && tree.measure() ? tree : null;
	}

	private static byte[] written(WasmBodyTree tree, FuncType type, Context context) {
		return WasmUntargetedBlocks.unwrap(tree.write(), type, context.types());
	}

	/** One round over one body. */
	private static final class Body {

		private final WasmBodyTree tree;

		private final Context context;

		/** Whether a rule changed the body since it was last measured. */
		private boolean changed;

		/** Whether any rule changed it. */
		private boolean shortened;

		Body(WasmBodyTree tree, Context context) {
			this.tree = tree;
			this.context = context;
		}

		boolean shorten() {
			Frame root = this.tree.root;
			BitSet read = new BitSet();
			reads(root.body, read);
			unused(root.body, read);
			conditions(root.body);
			measured();
			ends(root, root.body, false);
			measured();
			around(root.body);
			measured();
			tails(root, root.body);
			measured();
			drops(root.body);
			measured();
			chains(root, root.body);
			measured();
			exits(root, root.body);
			return measured();
		}

		// Measures the body where a rule has changed it: the next one reads heights and
		// ends as the ones before it left them. Answers whether any has.
		private boolean measured() {
			if (this.changed) {
				this.tree.measure();
				this.changed = false;
				this.shortened = true;
			}
			return this.shortened;
		}

		// --- values a transfer takes along ------------------------------------------

		boolean leave() {
			leave(this.tree.root, this.tree.root.body, false);
			return measured();
		}

		// A branch, a return and a throw leave whatever stands under what they take: a
		// value nothing takes needs no drop in front of one, unless what follows the
		// drop takes values from under it.
		private void leave(Frame frame, List<Node> nodes, boolean inTry) {
			for (Node node : nodes) {
				if (node.frame != null) {
					for (List<Node> arm : node.frame.arms()) {
						leave(node.frame, arm, inTry || node.frame.op == Instruction.TRY_TABLE);
					}
				}
			}
			int last = nodes.size() - 1;
			if (last <= 0 || nodes.get(last).before == WasmBodyTree.UNREACHABLE) {
				return;
			}
			Node end = nodes.get(last);
			@Nullable Frame out = frame.end();
			boolean returns = out == this.tree.root;
			boolean call = returns && !inTry && end.is(Instruction.CALL) && end.in.a >= this.context.imported()
					&& this.context.function((int) end.in.a).results().equals(this.tree.root.results);
			int floor = end.transfers() || call ? end.least : frame.base;
			int kept = KEPT - (floor - frame.base);
			List<Integer> drops = new ArrayList<>();
			// The last ones, which stand there the shortest.
			for (int i = last - 1; i >= 0 && drops.size() < kept; i--) {
				Node node = nodes.get(i);
				if (node.is(Instruction.DROP) && node.least <= floor) {
					drops.add(i);
				}
				floor = Math.min(floor, node.least);
			}
			if (drops.isEmpty()) {
				return;
			}
			if (!end.transfers()) {
				if (call) {
					nodes.set(last, Node.of(Instruction.RETURN_CALL, (int) end.in.a));
				}
				else if (out != null && drops.size() > (returns ? 1 : 2)) {
					nodes.add(Node.of(Instruction.BR, -1, out));
				}
				else {
					return;
				}
			}
			for (int at : drops) {
				nodes.remove(at);
			}
			this.changed = true;
		}

		// --- values nothing takes ---------------------------------------------------

		private static void reads(List<Node> nodes, BitSet read) {
			for (Node node : nodes) {
				if (node.is(Instruction.GET_LOCAL)) {
					read.set((int) node.in.a);
				}
				if (node.frame != null) {
					node.frame.arms().forEach(arm -> reads(arm, read));
				}
			}
		}

		// A store into a local nothing reads is a drop, and a drop goes with what
		// computed its value, where that does nothing else.
		private void unused(List<Node> nodes, BitSet read) {
			for (int i = 0; i < nodes.size(); i++) {
				Node node = nodes.get(i);
				if (node.frame != null) {
					node.frame.arms().forEach(arm -> unused(arm, read));
				}
				else if (node.is(Instruction.TEE_LOCAL) && !read.get((int) node.in.a)) {
					nodes.remove(i--);
					this.changed = true;
					continue;
				}
				else if (node.is(Instruction.SET_LOCAL) && !read.get((int) node.in.a)) {
					Node drop = Node.of(Instruction.DROP, -1);
					drop.before = node.before;
					drop.least = node.least;
					nodes.set(i, drop);
					node = drop;
					this.changed = true;
				}
				if (!node.is(Instruction.DROP) || i == 0 || node.before == WasmBodyTree.UNREACHABLE) {
					continue;
				}
				int from = i;
				while (from > 0 && nodes.get(from - 1).computes()) {
					from--;
					if (nodes.get(from).before == node.least) {
						break;
					}
				}
				if (from < i && nodes.get(from).before == node.least) {
					nodes.subList(from, i + 1).clear();
					i = from - 1;
					this.changed = true;
				}
				else if (from < i && nodes.get(i - 1).in.op == 0xFB && nodes.get(i - 1).in.sub == 0x1C) {
					nodes.remove(--i);
					this.changed = true;
				}
				else if (nodes.get(i - 1).is(Instruction.TEE_LOCAL)) {
					nodes.set(i - 1, Node.of(Instruction.SET_LOCAL, (int) nodes.get(i - 1).in.a));
					nodes.remove(i--);
					this.changed = true;
				}
			}
		}

		// --- a condition two tests make --------------------------------------------

		private void conditions(List<Node> nodes) {
			for (int i = 0; i < nodes.size(); i++) {
				for (int at = split(nodes, i); at >= 0; at = split(nodes, i)) {
					i = at;
					this.changed = true;
				}
				Frame frame = nodes.get(i).frame;
				if (frame != null) {
					i = empty(nodes, i, frame);
					frame.arms().forEach(this::conditions);
				}
			}
		}

		// An if with nothing in an arm; answers where it stands.
		private int empty(List<Node> nodes, int i, Frame test) {
			if (test.op != Instruction.IF || !test.results.equals(test.params)) {
				return i;
			}
			List<Node> other = test.other;
			if (other != null && other.isEmpty()) {
				test.other = null;
				this.changed = true;
			}
			if (!test.body.isEmpty()) {
				return i;
			}
			if (test.other == null) {
				nodes.set(i, Node.of(Instruction.DROP, -1));
				this.changed = true;
				return i;
			}
			int at = opposite(nodes, i);
			if (at >= 0) {
				test.body = test.other;
				test.other = null;
				this.changed = true;
				return at;
			}
			return i;
		}

		// Negates the condition in front of `at`; answers where what stood there stands.
		private static int negate(List<Node> nodes, int at) {
			int opposite = opposite(nodes, at);
			if (opposite >= 0) {
				return opposite;
			}
			nodes.add(at, Node.of(Instruction.I32_EQZ, -1));
			return at + 1;
		}

		// The same where that takes no instruction more: a negation goes, an integer
		// comparison is the opposite one. Answers -1 where it does.
		private static int opposite(List<Node> nodes, int at) {
			Node condition = at > 0 ? nodes.get(at - 1) : null;
			if (condition != null && condition.is(Instruction.I32_EQZ)) {
				nodes.remove(at - 1);
				return at - 1;
			}
			int comparison = condition == null ? -1 : WasmPeephole.opposite(condition.in.op);
			if (condition == null || comparison < 0) {
				return -1;
			}
			Node opposite = Node.of(comparison, -1);
			opposite.before = condition.before;
			opposite.least = condition.least;
			nodes.set(at - 1, opposite);
			return at;
		}

		// A test at i, `if (result i32)` with a constant in one arm, whose value the
		// instruction behind it asks for, or its negation: where the constant answers
		// "no" to an if, the other arm's test and the if stand in the frame; where it
		// answers "yes" to a br_if, there is one behind each test. Answers where to go
		// on, -1 for nothing done.
		private int split(List<Node> nodes, int i) {
			Frame test = nodes.get(i).frame;
			if (test == null || test.op != Instruction.IF || test.other == null || test.uses > 0
					|| !test.params.isEmpty() || test.results.size() != 1 || !test.results.get(0).isI32()) {
				return -1;
			}
			Node constant = constant(test.other);
			boolean inOther = constant != null;
			if (constant == null) {
				constant = constant(test.body);
			}
			if (constant == null) {
				return -1;
			}
			List<Node> computed = inOther ? test.body : test.other;
			int joined = join(nodes, i, computed, constant.in.a, inOther);
			if (joined >= 0) {
				return joined;
			}
			int at = i + 1;
			boolean negated = at < nodes.size() && nodes.get(at).is(Instruction.I32_EQZ);
			if (negated) {
				at++;
			}
			if (at >= nodes.size()) {
				return -1;
			}
			Node asker = nodes.get(at);
			boolean yes = (constant.in.a != 0) != negated;
			if (asker.is(Instruction.BR_IF) && yes) {
				// The first test leaves where the constant stood, the second as before.
				nodes.set(i, asker.again());
				nodes.addAll(i + 1, computed);
				return inOther ? negate(nodes, i) : i;
			}
			boolean alone = asker.frame != null && asker.is(Instruction.IF) && asker.frame.other == null
					&& asker.frame.params.isEmpty();
			if (yes || !alone && !(asker.is(Instruction.BR_IF) && asker.targets[0].carries().isEmpty())) {
				return -1;
			}
			List<Node> inside = new ArrayList<>(computed);
			for (int k = i + 1; k <= at; k++) {
				inside.add(nodes.remove(i + 1));
			}
			test.body = inside;
			test.other = null;
			test.yields(List.of());
			return inOther ? i : negate(nodes, i);
		}

		// Two tests of which the second does nothing else, and in few bytes: both made,
		// and joined bit by bit. Where the constant answers for a false first test, that
		// one is negated for an `or`, as for an `and` where it answers for a true one.
		private static int join(List<Node> nodes, int i, List<Node> computed, long constant, boolean inOther) {
			if (constant != 0 && constant != 1 || i == 0 || computed.isEmpty() || computed.size() > 4
					|| !truth(computed, computed.size() - 1)) {
				return -1;
			}
			for (Node node : computed) {
				if (!node.computes()) {
					return -1;
				}
			}
			boolean negated = inOther == (constant != 0);
			boolean first = truth(nodes, i - 1);
			if (!negated && !first) {
				return -1;
			}
			nodes.remove(i);
			nodes.addAll(i, computed);
			nodes.add(i + computed.size(), Node.of(constant != 0 ? Instruction.I32_OR : Instruction.I32_AND, -1));
			if (negated && i > 1 && nodes.get(i - 1).is(Instruction.I32_EQZ) && truth(nodes, i - 2)) {
				nodes.remove(i - 1);
				return i - 1;
			}
			if (negated) {
				nodes.add(i, Node.of(Instruction.I32_EQZ, -1));
			}
			return i;
		}

		// Whether what the node at `at` leaves is 0 or 1.
		private static boolean truth(List<Node> nodes, int at) {
			Node node = nodes.get(at);
			Instr in = node.in;
			if (node.frame != null) {
				List<Node> other = node.frame.other;
				return in.op == Instruction.IF && other != null && node.frame.uses == 0 && !node.frame.body.isEmpty()
						&& !other.isEmpty() && truth(node.frame.body, node.frame.body.size() - 1)
						&& truth(other, other.size() - 1);
			}
			return in.op >= 0x45 && in.op <= 0x66 || in.op == Instruction.REF_IS_NULL || in.op == Instruction.REF_EQ
					|| in.op == 0xFB && (in.sub == 0x14 || in.sub == 0x15)
					|| in.op == Instruction.I32_CONST && (in.a == 0 || in.a == 1) || in.op == Instruction.I32_AND
							&& at > 0 && nodes.get(at - 1).is(Instruction.I32_CONST) && nodes.get(at - 1).in.a == 1;
		}

		// The integer constant an arm is, or null.
		private static @Nullable Node constant(List<Node> arm) {
			return arm.size() == 1 && arm.get(0).is(Instruction.I32_CONST) ? arm.get(0) : null;
		}

		// --- branches to where control goes ----------------------------------------

		private void ends(Frame frame, List<Node> nodes, boolean inTry) {
			for (Node node : nodes) {
				for (int t = 0; t < node.targets.length; t++) {
					node.targets[t] = retarget(node.targets[t]);
				}
				Frame inner = node.frame;
				if (inner != null) {
					for (int c = 0; c < inner.landings.length; c++) {
						inner.landings[c] = retarget(inner.landings[c]);
					}
					for (List<Node> arm : inner.arms()) {
						ends(inner, arm, inTry || inner.op == Instruction.TRY_TABLE);
					}
				}
			}
			for (int i = 0; i < nodes.size(); i++) {
				Frame test = nodes.get(i).frame;
				if (test != null && onlyLeaves(test)) {
					nodes.set(i, Node.of(Instruction.BR_IF, -1, test.body.get(0).targets));
					this.changed = true;
				}
			}
			Frame out = frame.end();
			if (out != null) {
				lastIf(frame, nodes, out);
			}
			int last = nodes.size() - 1;
			if (last >= 0 && out != null && nodes.get(last).leavesFor(out)
					&& nodes.get(last).before == frame.base + frame.results.size()) {
				nodes.remove(last--);
				this.changed = true;
			}
			if (last > 0 && !inTry && nodes.get(last).leavesFor(this.tree.root)
					&& nodes.get(last - 1).is(Instruction.CALL)) {
				int callee = (int) nodes.get(last - 1).in.a;
				if (callee >= this.context.imported()
						&& this.context.function(callee).results().equals(this.tree.root.results)) {
					Node call = Node.of(Instruction.RETURN_CALL, callee);
					call.before = nodes.get(last - 1).before;
					call.least = call.before;
					nodes.remove(last--);
					nodes.set(last, call);
					this.changed = true;
				}
			}
			// An if's branch to the end of this frame, where what follows the if goes
			// too.
			for (int i = nodes.size() - 2; i >= 0 && out != null && out != this.tree.root; i--) {
				Frame test = nodes.get(i).frame;
				if (test == null || !opens(test, frame) || test.body.isEmpty()) {
					continue;
				}
				Node leaving = test.body.get(test.body.size() - 1);
				if (leaving.leavesFor(out) && leaving.before == test.base + frame.results.size()) {
					test.body.remove(test.body.size() - 1);
					elseOf(test, frame, nodes, i);
				}
			}
		}

		// Whether an if does nothing but leave, with values it hands on otherwise.
		private static boolean onlyLeaves(Frame test) {
			if (test.op != Instruction.IF || test.other != null || test.body.size() != 1
					|| !test.body.get(0).is(Instruction.BR) && !test.body.get(0).is(Instruction.RETURN)) {
				return false;
			}
			List<ValType> along = test.body.get(0).targets[0].carries();
			int under = test.params.size() - along.size();
			return under >= 0 && test.params.subList(under, test.params.size()).equals(along);
		}

		// An if the frame ends in, of one arm, which the condition's negation runs: the
		// branch to the frame's end the condition itself asks, and the arm behind it.
		private void lastIf(Frame frame, List<Node> nodes, Frame out) {
			int at = nodes.size() - 1;
			Frame test = at > 0 ? nodes.get(at).frame : null;
			if (test == null || test.op != Instruction.IF || test.uses > 0
					|| nodes.get(at).before == WasmBodyTree.UNREACHABLE || !test.params.equals(frame.results)
					|| !test.results.equals(frame.results)) {
				return;
			}
			List<Node> arm = test.body;
			if (test.other == null) {
				at = opposite(nodes, at);
			}
			else {
				at = arm.isEmpty() ? at : -1;
				arm = test.other;
			}
			if (at >= 0) {
				nodes.set(at, Node.of(Instruction.BR_IF, -1, out));
				nodes.addAll(arm);
				this.changed = true;
			}
		}

		// Whether what follows the if in the frame can be its else.
		private static boolean opens(Frame test, Frame frame) {
			return test.op == Instruction.IF && test.other == null && test.uses == 0 && test.params.isEmpty()
					&& test.base == frame.base;
		}

		private void elseOf(Frame test, Frame frame, List<Node> nodes, int i) {
			List<Node> rest = nodes.subList(i + 1, nodes.size());
			test.other = new ArrayList<>(rest);
			rest.clear();
			test.yields(frame.results);
			test.around = frame;
			this.changed = true;
		}

		// The outermost frame a branch to the frame's end can name for it, which has the
		// branch among its uses then.
		private static Frame retarget(Frame target) {
			Frame end = target.op == Instruction.LOOP ? target : Objects.requireNonNull(target.end());
			target.uses--;
			end.uses++;
			return end;
		}

		// --- blocks left by a condition -------------------------------------------

		// A block that only a br_if or two of its own frames leave, for where what
		// follows them ends too: an if of the negation around what follows each.
		private void around(List<Node> nodes) {
			for (Node node : nodes) {
				Frame frame = node.frame;
				if (frame == null) {
					continue;
				}
				if (frame.op == Instruction.BLOCK && frame.uses > 0 && frame.results.isEmpty()
						&& frame.params.isEmpty()) {
					List<List<Node>> left = new ArrayList<>();
					leavers(frame, left);
					int cost = 0;
					int uses = 0;
					for (List<Node> list : left) {
						for (int i = 0; i < list.size() - 1; i++) {
							if (list.get(i).is(Instruction.BR_IF) && list.get(i).targets[0] == frame
									&& list.get(i).least == frame.base) {
								uses++;
								cost += i == 0 ? 2 : list.get(i - 1).is(Instruction.I32_EQZ) ? 0
										: WasmPeephole.opposite(list.get(i - 1).in.op) >= 0 ? 1 : 2;
							}
						}
					}
					if (uses == frame.uses && cost < 3) {
						for (List<Node> list : left) {
							for (int i = list.size() - 2; i >= 0; i--) {
								if (list.get(i).is(Instruction.BR_IF) && list.get(i).targets[0] == frame) {
									List<Node> rest = list.subList(i + 1, list.size());
									Node test = Frame.open(Instruction.IF, List.of(), rest);
									rest.clear();
									list.set(i, test);
									i = Math.min(i, negate(list, i));
								}
							}
						}
						frame.uses = 0;
						this.changed = true;
					}
				}
				frame.arms().forEach(this::around);
			}
		}

		// The lists whose end is the frame's, each holding the next at its end.
		private static void leavers(Frame frame, List<List<Node>> into) {
			for (List<Node> arm : frame.arms()) {
				into.add(arm);
				Frame last = arm.isEmpty() ? null : arm.get(arm.size() - 1).frame;
				if (last != null && last.results.isEmpty()) {
					leavers(last, into);
				}
			}
		}

		// --- arms that end the same ------------------------------------------------

		// The last first: of tests in a row the last ones' arms often end in more than
		// all of them do, and what the first took would stand behind another frame than
		// the one the next leave.
		private void tails(Frame frame, List<Node> nodes) {
			for (int i = nodes.size() - 1; i >= 0; i--) {
				Frame test = nodes.get(i).frame;
				if (test == null) {
					continue;
				}
				for (List<Node> arm : test.arms()) {
					tails(test, arm);
				}
				if (test.op != Instruction.IF || !test.params.isEmpty() || test.uses > 0) {
					continue;
				}
				List<Node> other = test.other;
				if (other != null) {
					List<Node> moved = tail(test, test.body, other, test, 0);
					if (moved != null) {
						nodes.addAll(i + 1, moved);
						if (test.body.isEmpty() && other.isEmpty()) {
							nodes.set(i, Node.of(Instruction.DROP, -1));
						}
						this.changed = true;
					}
				}
				else if (!test.body.isEmpty() && i + 1 < nodes.size()) {
					leavingTail(frame, nodes, i, test);
				}
			}
		}

		// The same for an if whose arm leaves, and what follows it in the frame: both
		// leave with the same instructions, or the arm goes where the frame's end is.
		private void leavingTail(Frame frame, List<Node> nodes, int i, Frame test) {
			Node last = test.body.get(test.body.size() - 1);
			@Nullable Frame end = frame.end();
			boolean over = !nodes.get(nodes.size() - 1).transfers();
			if (over ? end == null || !last.leavesFor(end) || test.base != frame.base : !last.transfers()) {
				return;
			}
			for (int k = i + 1; k < nodes.size(); k++) {
				if (nodes.get(k).before == WasmBodyTree.UNREACHABLE || nodes.get(k).least < test.base) {
					return;
				}
			}
			List<Node> arm = new ArrayList<>(test.body);
			List<Node> rest = new ArrayList<>(nodes.subList(i + 1, nodes.size()));
			// The else, less the branch that goes.
			int cost = 1;
			if (over) {
				arm.remove(arm.size() - 1);
				cost -= end == this.tree.root ? 1 : 2;
			}
			List<Node> moved = tail(test, arm, rest, frame, cost);
			if (moved != null) {
				test.body = arm;
				test.other = rest;
				nodes.subList(i + 1, nodes.size()).clear();
				nodes.addAll(moved);
				this.changed = true;
			}
		}

		// What both arms end in, taken from them; null for nothing, for what takes more
		// than one value an arm computes, and for what saves no more than `cost`. What
		// it leaves is what `frame` leaves.
		private @Nullable List<Node> tail(Frame test, List<Node> a, List<Node> b, Frame frame, int cost) {
			int k = 0;
			while (k < a.size() && k < b.size()
					&& WasmBodyTree.same(a.get(a.size() - 1 - k), b.get(b.size() - 1 - k), test)) {
				k++;
			}
			for (; k > 0; k--) {
				int x = a.size() - k;
				int y = b.size() - k;
				int height = a.get(x).before;
				if (height == WasmBodyTree.UNREACHABLE || height != b.get(y).before || height > test.base + 1) {
					continue;
				}
				List<Node> moved = new ArrayList<>(a.subList(x, a.size()));
				List<ValType> left = List.of();
				if (height > test.base) {
					ValType wanted = x > 0 && y > 0 ? wanted(moved, test.base, frame, a.get(x - 1), b.get(y - 1))
							: null;
					if (wanted == null) {
						continue;
					}
					left = List.of(wanted);
				}
				if (WasmBodyTree.size(moved) + WasmBodyTree.typeSize(test.results) <= WasmBodyTree.typeSize(left)
						+ cost) {
					continue;
				}
				a.subList(x, a.size()).clear();
				b.subList(y, b.size()).clear();
				test.yields(left);
				return moved;
			}
			return null;
		}

		// The type of the value at `at` on the stack in front of the instructions: what
		// the first to take it wants, or, where that takes any, what both producers
		// push; what `frame` leaves there where none does.
		private @Nullable ValType wanted(List<Node> nodes, int at, Frame frame, Node producer, Node other) {
			for (Node node : nodes) {
				int fromTop = node.before - 1 - at;
				if (node.transfers()) {
					List<ValType> taken = taken(node);
					return fromTop < taken.size() ? taken.get(taken.size() - 1 - fromTop) : pushed(producer, other);
				}
				if (node.least > at) {
					continue;
				}
				if (node.in.isConditionalBranch() && fromTop > 0) {
					// Under its own operand, what it takes along when it goes.
					List<ValType> along = node.targets[0].carries();
					return along.get(WasmStackHeights.under(node.in, along) - fromTop);
				}
				if (node.frame != null) {
					return node.is(Instruction.IF) && fromTop == 0 ? ValType.I32 : null;
				}
				ValType operand = operand(node.in, fromTop);
				return operand != null ? operand : pushed(producer, other);
			}
			int result = at - frame.base;
			return result >= 0 && result < frame.results.size() ? frame.results.get(result) : null;
		}

		private List<ValType> taken(Node node) {
			return switch (node.in.op) {
				case Instruction.RETURN -> this.tree.root.results;
				case Instruction.BR -> node.targets[0].carries();
				case Instruction.RETURN_CALL -> this.context.function((int) node.in.a).params();
				default -> List.of();
			};
		}

		// The type of an operand, counted from the top of the stack.
		private @Nullable ValType operand(Instr in, int fromTop) {
			TypeSection types = this.context.types();
			if (in.op >= 0x45 && in.op <= 0xC4) {
				return numeric(in.op);
			}
			return switch (in.op) {
				case Instruction.CALL -> {
					List<ValType> params = this.context.function((int) in.a).params();
					yield params.get(params.size() - 1 - fromTop);
				}
				case Instruction.SET_LOCAL, Instruction.TEE_LOCAL -> this.tree.locals.get((int) in.a);
				case Instruction.SET_GLOBAL -> this.context.globals().get((int) in.a).type();
				case Instruction.BR_IF -> ValType.I32;
				case Instruction.REF_EQ -> ValType.abstractRef(0x6D);
				case 0xFB -> switch (in.sub) {
					case 0x02, 0x03, 0x04, 0x05, 0x0B, 0x0C, 0x0D, 0x0E -> {
						// struct.get*, struct.set, array.get*, array.set: the object
						// under the index and the value.
						int object = in.sub == 0x05 ? 1 : in.sub == 0x0E ? 2 : in.sub >= 0x0B ? 1 : 0;
						if (fromTop == object) {
							yield new ValType(0x63, (int) in.a, true);
						}
						if (in.sub == 0x05) {
							yield value(
									((StructType) types.types().get((int) in.a)).fields().get((int) in.b).storage());
						}
						yield in.sub == 0x0E && fromTop == 0
								? value(((ArrayType) types.types().get((int) in.a)).elem().storage()) : ValType.I32;
					}
					case 0x00 -> {
						StructType struct = (StructType) types.types().get((int) in.a);
						yield value(struct.fields().get(struct.fields().size() - 1 - fromTop).storage());
					}
					case 0x1C -> ValType.I32;
					default -> null;
				};
				default -> null;
			};
		}

		// The type a numeric instruction's operands have.
		private static ValType numeric(int op) {
			if (op <= 0x4F || op >= 0x67 && op <= 0x78 || op == 0xAC || op == 0xAD || op == 0xB2 || op == 0xB3
					|| op == 0xB7 || op == 0xB8 || op == 0xBE || op == 0xC0 || op == 0xC1) {
				return ValType.I32;
			}
			if (op <= 0x5A || op >= 0x79 && op <= 0x8A || op == 0xA7 || op == 0xB4 || op == 0xB5 || op == 0xB9
					|| op == 0xBA || op == 0xBF || op >= 0xC2) {
				return ValType.I64;
			}
			return op <= 0x60 || op >= 0x8B && op <= 0x98 || op == 0xA8 || op == 0xA9 || op == 0xAE || op == 0xAF
					|| op == 0xBB || op == 0xBC ? ValType.F32 : ValType.F64;
		}

		// What a field holds, on the stack.
		private static ValType value(ValType storage) {
			return storage.code() == 0x77 || storage.code() == 0x78 ? ValType.I32 : storage;
		}

		// The type both push, null where they differ or are not known.
		private @Nullable ValType pushed(Node a, Node b) {
			ValType type = pushed(a);
			return type != null && type.equals(pushed(b)) ? type : null;
		}

		private @Nullable ValType pushed(Node node) {
			if (node.frame != null) {
				return node.frame.results.size() == 1 ? node.frame.results.get(0) : null;
			}
			return switch (node.in.op) {
				case Instruction.CALL -> {
					List<ValType> results = this.context.function((int) node.in.a).results();
					yield results.size() == 1 ? results.get(0) : null;
				}
				case Instruction.GET_LOCAL, Instruction.TEE_LOCAL -> this.tree.locals.get((int) node.in.a);
				case Instruction.GET_GLOBAL -> this.context.globals().get((int) node.in.a).type();
				case Instruction.REF_NULL -> new ValType(0x63, (int) node.in.a, true);
				case Instruction.I32_CONST -> ValType.I32;
				default -> null;
			};
		}

		// --- a run of tests answering a constant -----------------------------------

		// Tests nested in each other's arms at the end of a frame, the other arms the
		// same constant: the constant first, and a br_if behind each test.
		private void chains(Frame frame, List<Node> nodes) {
			spread(frame, nodes);
			for (Node node : nodes) {
				if (node.frame != null) {
					for (List<Node> arm : node.frame.arms()) {
						chains(node.frame, arm);
					}
				}
			}
		}

		private void spread(Frame frame, List<Node> nodes) {
			int last = nodes.size() - 1;
			@Nullable Frame out = frame.end();
			if (last <= 0 || out == null || nodes.get(last).before == WasmBodyTree.UNREACHABLE
					|| nodes.get(last).least != frame.base) {
				return;
			}
			int uses = out.uses;
			@Nullable Node constant = null;
			List<Node> spread = new ArrayList<>();
			List<Node> list = nodes;
			int saving = 0;
			while (true) {
				Node node = list.get(list.size() - 1);
				Frame test = node.frame;
				if (test == null || test.op != Instruction.IF || test.other == null || test.uses > 0
						|| !test.params.isEmpty() || test.results.size() != 1 || !test.results.get(0).isI32()
						|| list.size() < 2) {
					break;
				}
				Node own = constant(test.other);
				boolean inOther = own != null;
				if (own == null) {
					own = constant(test.body);
				}
				if (own == null || constant != null && !WasmBodyTree.same(own, constant, test)) {
					break;
				}
				constant = own;
				spread.addAll(list.subList(0, list.size() - 1));
				saving += 2 + WasmBodyTree.size(own);
				if (inOther) {
					saving += spread.size() - negate(spread, spread.size());
				}
				spread.add(Node.of(Instruction.BR_IF, -1, out));
				list = inOther ? test.body : test.other;
			}
			// In front of the first test's own instructions.
			int from = constant == null || saving <= WasmBodyTree.size(constant) + 1 ? -1
					: WasmBodyTree.start(nodes, last);
			if (from < 0) {
				// The branches are not made after all.
				out.uses = uses;
				return;
			}
			spread.add(Node.of(Instruction.DROP, -1));
			spread.addAll(list);
			spread.add(from, constant);
			nodes.clear();
			nodes.addAll(spread);
			this.changed = true;
		}

		// --- leaving with a constant -----------------------------------------------

		// The ifs in a frame that only leave with one constant for one place: the
		// constant pushed in front of the first one's condition, where nothing in the
		// frame has a use of its own for the stack under it, and a br_if each.
		private void exits(Frame frame, List<Node> nodes) {
			for (int i = 0; i < nodes.size(); i++) {
				Frame test = nodes.get(i).frame;
				if (test == null) {
					continue;
				}
				for (List<Node> arm : test.arms()) {
					exits(test, arm);
				}
				if (constantExit(test)) {
					i = exits(frame, nodes, i);
				}
			}
		}

		private boolean constantExit(Frame test) {
			return test.op == Instruction.IF && test.other == null && test.uses == 0 && test.params.isEmpty()
					&& test.body.size() == 2 && test.body.get(0).constant(this.context.globals())
					&& (test.body.get(1).is(Instruction.BR) || test.body.get(1).is(Instruction.RETURN))
					&& test.body.get(1).targets[0].carries().size() == 1;
		}

		private int exits(Frame frame, List<Node> nodes, int first) {
			Frame test = Objects.requireNonNull(nodes.get(first).frame);
			Node constant = test.body.get(0);
			Frame target = test.body.get(1).targets[0];
			int base = test.base;
			// In front of the condition.
			int from = WasmBodyTree.start(nodes, first);
			if (from < 0) {
				return first;
			}
			int last = first;
			int saving = 0;
			List<Integer> found = new ArrayList<>();
			int k = first;
			for (; k < nodes.size() && nodes.get(k).before != WasmBodyTree.UNREACHABLE; k++) {
				Node node = nodes.get(k);
				Frame other = node.frame;
				if (other != null && other.base == base && constantExit(other)
						&& WasmBodyTree.same(constant, other.body.get(0), other)
						&& other.body.get(1).targets[0] == target) {
					saving += WasmBodyTree.size(node) - 2;
					found.add(k);
					last = k;
				}
				else if (node.least < base) {
					break;
				}
			}
			int size = WasmBodyTree.size(constant);
			Node end = nodes.get(nodes.size() - 1);
			boolean through = k == nodes.size();
			// What the frame ends in: the constant itself, or a transfer, which leaves
			// what lies under its operands; else a drop behind the last if.
			boolean result = through && !end.transfers() && target.results.equals(frame.results) && base == frame.base
					&& WasmBodyTree.same(constant, end, target) && last < nodes.size() - 1;
			boolean dropped = !result && !(through && end.transfers());
			saving += result ? size : dropped ? -1 : 0;
			if (saving <= size) {
				return first;
			}
			if (result) {
				nodes.remove(nodes.size() - 1);
			}
			for (int at : found) {
				nodes.set(at, Node.of(Instruction.BR_IF, -1, target));
			}
			if (dropped) {
				nodes.add(last + 1, Node.of(Instruction.DROP, -1));
			}
			nodes.add(from, constant);
			this.changed = true;
			return last + 1;
		}

		// --- values dropped behind a frame -----------------------------------------

		private void drops(List<Node> nodes) {
			for (int i = 0; i < nodes.size(); i++) {
				Frame frame = nodes.get(i).frame;
				if (frame == null) {
					continue;
				}
				if (i + 1 < nodes.size() && nodes.get(i + 1).is(Instruction.DROP) && sinkable(frame)
						&& 1 + saving(frame) > 0) {
					sink(frame);
					nodes.remove(i + 1);
					this.changed = true;
				}
				frame.arms().forEach(this::drops);
			}
		}

		private static boolean sinkable(Frame frame) {
			return frame.results.size() == 1 && frame.params.isEmpty() && frame.op != 0
					&& (frame.op != Instruction.IF || frame.other != null);
		}

		// The bytes less where nothing leaves the frame with its value, but for the drop
		// behind it; a branch that may stay makes it more than the drop is worth.
		private int saving(Frame frame) {
			int saving = 0;
			for (List<Node> arm : frame.arms()) {
				saving += saving(arm, frame) + savingAt(arm, arm.size());
			}
			return saving;
		}

		// The same at the branches to the frame in the nodes.
		private int saving(List<Node> nodes, Frame frame) {
			if (frame.uses == 0 || frame.op == Instruction.LOOP) {
				return 0;
			}
			int saving = 0;
			for (int i = 0; i < nodes.size(); i++) {
				Node node = nodes.get(i);
				for (Frame target : node.targets) {
					if (target == frame) {
						// What stands under a branch goes with it.
						saving += node.is(Instruction.BR) ? Math.max(0, savingAt(nodes, i)) : -MANY;
					}
				}
				if (node.frame != null) {
					for (Frame landing : node.frame.landings) {
						if (landing == frame) {
							saving -= MANY;
						}
					}
					for (List<Node> arm : node.frame.arms()) {
						saving += saving(arm, frame);
					}
				}
			}
			return saving;
		}

		// The bytes less where the value in front of `end` is not left there.
		private int savingAt(List<Node> nodes, int end) {
			if (end == nodes.size() && end > 0 && nodes.get(end - 1).transfers()) {
				return 0;
			}
			if (end == 0) {
				return -MANY;
			}
			Node producer = nodes.get(end - 1);
			if (producer.pushes()) {
				return WasmBodyTree.size(producer);
			}
			if (producer.is(Instruction.TEE_LOCAL)) {
				return 0;
			}
			return producer.frame != null && sinkable(producer.frame) ? Math.max(-1, saving(producer.frame)) : -1;
		}

		private void sink(Frame frame) {
			for (List<Node> arm : frame.arms()) {
				if (arm.isEmpty() || !arm.get(arm.size() - 1).transfers()) {
					sinkAt(arm, arm.size());
				}
				if (frame.uses > 0 && frame.op != Instruction.LOOP) {
					sink(arm, frame);
				}
			}
			frame.yields(List.of());
		}

		private void sink(List<Node> nodes, Frame frame) {
			for (int i = nodes.size() - 1; i >= 0; i--) {
				Node node = nodes.get(i);
				if (node.leavesFor(frame)) {
					if (savingAt(nodes, i) > 0) {
						i -= sinkAt(nodes, i);
					}
				}
				else if (node.frame != null) {
					for (List<Node> arm : node.frame.arms()) {
						sink(arm, frame);
					}
				}
			}
		}

		// Leaves nothing in front of `end`; answers how many nodes went.
		private int sinkAt(List<Node> nodes, int end) {
			Node producer = nodes.get(end - 1);
			if (producer.pushes()) {
				nodes.remove(end - 1);
				return 1;
			}
			if (producer.is(Instruction.TEE_LOCAL)) {
				nodes.set(end - 1, Node.of(Instruction.SET_LOCAL, (int) producer.in.a));
			}
			else if (producer.frame != null && sinkable(producer.frame) && saving(producer.frame) > -1) {
				sink(producer.frame);
			}
			else {
				nodes.add(end, Node.of(Instruction.DROP, -1));
			}
			return 0;
		}

	}

}
