package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import am.ik.wasm.WasmBodyTree.Frame;
import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * The misses of a body's null tests and casts, landing in one place. A reference tested
 * for null whose null a call that does not come back answers -- {@code block (result T)
 * X; br_on_non_null 0; call F; end} -- and a cast whose failure such a call takes --
 * {@code block X; br_on_cast_fail 0; Y end call F}, Y leaving the block, most often for
 * the end of one more block around the two -- spell the blocks and the call at every
 * site. One block around the body and the call once behind it take the misses of every
 * site in it: a site is {@code X; br_on_null L}, or {@code X; br_on_cast_fail L; Y},
 * where its landing pays for itself.
 *
 * <p>
 * The branch runs nothing between the site and the landing, so the call sees what it saw
 * at the site. A {@code try_table}'s body has a landing of its own: behind the
 * {@code try_table} the call would throw past its catches.
 *
 * <p>
 * rontolisp's speed levels test a Java reference this way where it is dereferenced and
 * read a structure's slot inline behind such a cast
 * ({@code .kb/optimize-dead-code-elimination.md}, "The misses of a body, one landing").
 * In place, renumbering nothing.
 */
public final class WasmMissLandings {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	/** The sub-opcode of {@code br_on_cast_fail}. */
	private static final int CAST_FAIL = 0x19;

	private WasmMissLandings() {
	}

	/**
	 * Gives the misses of every body the code model reads their landings.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module with the landings; the input itself when no body gains one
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
		int[] functionTypes = WasmSections.functionTypes(sections);
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		int bodies = entries.size();
		int imported = functionTypes.length - bodies;
		WasmFrameEnds.Context context = new WasmFrameEnds.Context(types, functionTypes, imported,
				WasmCodeModel.globalTypes(sections));
		int threads = WasmParallel.threads();
		@Nullable WasmBodyTree[] trees = new WasmBodyTree[bodies];
		WasmParallel.forEach(bodies, threads, d -> {
			try {
				WasmBodyTree tree = WasmBodyTree.of(entries.get(d), context.function(imported + d), types,
						functionTypes);
				trees[d] = tree != null && tree.measure() ? tree : null;
			}
			catch (RuntimeException ex) {
				// A body outside the code model's subset stays as it is.
			}
		});
		BitSet never = WasmDeadEnds.never(trees, context, threads);
		byte[][] done = new byte[bodies][];
		WasmParallel.forEach(bodies, threads, d -> {
			byte[] entry = entries.get(d);
			done[d] = entry;
			WasmBodyTree tree = trees[d];
			if (tree != null && new Body(tree, never, context).rewrite()) {
				byte[] out = tree.write();
				if (out.length < entry.length) {
					done[d] = out;
				}
			}
		});
		boolean changed = false;
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream(codeSec.payload().length);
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

	/** A null test or a cast with its miss: the block the two stand in. */
	private static final class Site {

		/** The conditional branch: {@code br_on_non_null} or {@code br_on_cast_fail}. */
		final Node branch;

		/**
		 * The block around a cast's that only the read's branch out names, which goes
		 * with the site; null where there is none.
		 */
		final @Nullable Frame outer;

		/** What a failed cast leaves for its miss, null for a null test. */
		final @Nullable ValType carried;

		/** What the miss runs, its call last. */
		final List<Node> miss;

		/** Whether the miss takes the value the cast failed on. */
		final boolean takes;

		/** The bytes the site is shorter by with a landing. */
		final int saving;

		@Nullable Landing landing;

		Site(Node branch, @Nullable Frame outer, @Nullable ValType carried, List<Node> miss, boolean takes,
				int saving) {
			this.branch = branch;
			this.outer = outer;
			this.carried = carried;
			this.miss = miss;
			this.takes = takes;
			this.saving = saving;
		}

		/** What tells a landing from another: the value it takes and what it runs. */
		String key() {
			StringBuilder key = new StringBuilder();
			if (this.carried != null) {
				key.append(this.carried.code())
					.append(' ')
					.append(this.carried.heap())
					.append(this.carried.nullable() ? " null " : " ")
					.append(this.takes ? "taken " : "left ");
			}
			for (Node node : this.miss) {
				key.append(HexFormat.of().formatHex(node.bytes())).append(' ');
			}
			return key.toString();
		}

	}

	/** The one place the misses of a frame's sites run. */
	private static final class Landing {

		/** The site whose miss it runs. */
		final Site first;

		/** The block around the frame's body, which the sites' branches leave. */
		final Node block;

		/** The bytes its sites are shorter by. */
		int saving;

		boolean taken;

		Landing(Site first) {
			this.first = first;
			this.block = Frame.open(Instruction.BLOCK, first.carried == null ? List.of() : List.of(first.carried),
					List.of());
		}

	}

	/** One body. */
	private static final class Body {

		private final WasmBodyTree tree;

		private final BitSet never;

		private final WasmFrameEnds.Context context;

		/** The sites, by the block each is. */
		private final Map<Frame, Site> sites = new IdentityHashMap<>();

		/** The blocks around the cast sites that left, to go behind them. */
		private final Map<Frame, Boolean> opened = new IdentityHashMap<>();

		/**
		 * The landings of the function's body and of each try_table's, in the order
		 * found.
		 */
		private final Map<Frame, Map<String, Landing>> landings = new LinkedHashMap<>();

		Body(WasmBodyTree tree, BitSet never, WasmFrameEnds.Context context) {
			this.tree = tree;
			this.never = never;
			this.context = context;
		}

		boolean rewrite() {
			find(this.tree.root, this.tree.root, null, this.tree.root.body);
			boolean any = false;
			for (Map.Entry<Frame, Map<String, Landing>> of : this.landings.entrySet()) {
				any |= pays(of.getKey(), of.getValue());
			}
			if (!any) {
				return false;
			}
			leave(this.tree.root.body);
			for (Map.Entry<Frame, Map<String, Landing>> of : this.landings.entrySet()) {
				land(of.getKey(), of.getValue());
			}
			return true;
		}

		// The sites of the nodes of a frame's arm, each counted for the landing of the
		// frame a call at the site throws out of: the try_table around it, else the
		// function's body. `given` is the node in front of the frame.
		private void find(Frame around, Frame in, @Nullable Node given, List<Node> nodes) {
			for (int i = 0; i < nodes.size(); i++) {
				Node node = nodes.get(i);
				Frame frame = node.frame;
				if (frame == null) {
					continue;
				}
				@Nullable Node before = i > 0 ? nodes.get(i - 1) : null;
				for (List<Node> arm : frame.arms()) {
					find(frame.op == Instruction.TRY_TABLE ? frame : around, frame, before, arm);
				}
				@Nullable Site site = nullTest(node, frame);
				if (site == null) {
					// A block's parameter is what stands in front of the block.
					boolean handed = i == 0 && in.op == Instruction.BLOCK && in.params.size() == 1;
					site = cast(nodes, i, in, handed ? given : before);
				}
				if (site == null) {
					continue;
				}
				Site found = site;
				Landing landing = this.landings.computeIfAbsent(around, frameOf -> new LinkedHashMap<>())
					.computeIfAbsent(found.key(), key -> new Landing(found));
				landing.saving += found.saving;
				found.landing = landing;
				this.sites.put(frame, found);
			}
		}

		// block (result T) X; br_on_non_null 0; M; end, the branch the block's only one.
		private @Nullable Site nullTest(Node node, Frame block) {
			if (block.op != Instruction.BLOCK || block.other != null || !block.params.isEmpty()
					|| block.results.size() != 1 || block.uses != 1) {
				return null;
			}
			List<Node> body = block.body;
			int at = 0;
			while (at < body.size()
					&& !(body.get(at).is(Instruction.BR_ON_NON_NULL) && body.get(at).targets[0] == block)) {
				at++;
			}
			// The reference is all the block holds there: nothing stays under it where
			// it goes on.
			if (at == body.size() || body.get(at).before != block.base + 1) {
				return null;
			}
			@Nullable List<Node> miss = miss(body.subList(at + 1, body.size()));
			if (miss == null || taken(miss) != 0) {
				return null;
			}
			// The block, its type and end, the branch and the miss, against a branch.
			int saving = WasmBodyTree.size(node) - WasmBodyTree.size(body.subList(0, at)) - 2;
			return new Site(body.get(at), null, null, miss, false, saving);
		}

		// block X; br_on_cast_fail 0; Y end M, the cast the block's only branch, Y
		// leaving it and M all that stands behind it; the cast's operand may be the
		// block's parameter.
		private @Nullable Site cast(List<Node> nodes, int i, Frame in, @Nullable Node before) {
			Node node = nodes.get(i);
			Frame block = Objects.requireNonNull(node.frame);
			if (block.op != Instruction.BLOCK || block.other != null || block.results.size() != 1 || block.uses != 1
					|| block.params.size() > 1 || block.body.size() < 2) {
				return null;
			}
			List<Node> body = block.body;
			Node last = body.get(body.size() - 1);
			if (!last.transfers()) {
				return null;
			}
			int at = 0;
			while (at < body.size() && !(body.get(at).in.isCastBranch() && body.get(at).in.sub == CAST_FAIL
					&& body.get(at).targets[0] == block)) {
				at++;
			}
			if (at == body.size() || !block.params.isEmpty() && at != 0) {
				return null;
			}
			List<Node> behind = nodes.subList(i + 1, nodes.size());
			@Nullable List<Node> miss = miss(behind);
			if (miss == null) {
				return null;
			}
			int taken = taken(miss);
			if (taken != 0 && taken != 1) {
				return null;
			}
			// A miss that reads again the local the cast's operand was read from takes
			// the operand: nothing runs between the two reads.
			if (taken == 0 && miss.size() == 2 && !block.params.isEmpty() && before != null
					&& before.is(Instruction.GET_LOCAL) && miss.get(0).is(Instruction.GET_LOCAL)
					&& miss.get(0).in.a == before.in.a) {
				miss = List.of(miss.get(1));
				taken = 1;
			}
			// The block, its type and end, and the miss.
			int saving = WasmBodyTree.size(node) - WasmBodyTree.size(body) + WasmBodyTree.size(behind);
			// The block around the two goes too where the read's branch to its end is
			// all that names it and takes all it holds: its type and end, and the branch.
			boolean around = in.op == Instruction.BLOCK && in.other == null && in.uses == 1 && last.is(Instruction.BR)
					&& last.targets[0] == in && last.before == in.base + in.results.size();
			if (around) {
				saving += 2 + WasmBodyTree.typeSize(in.results) + WasmBodyTree.size(last);
			}
			return new Site(body.get(at), around ? in : null, block.results.get(0), miss, taken == 1, saving);
		}

		// What stands behind a site's branch where it is a miss: values pushed, a call
		// that does not come back, and at most a trap behind it, which is left out.
		private @Nullable List<Node> miss(List<Node> behind) {
			int count = behind.size();
			if (count > 0 && behind.get(count - 1).is(Instruction.UNREACHABLE)) {
				count--;
			}
			if (count == 0) {
				return null;
			}
			Node call = behind.get(count - 1);
			if (call.frame != null || !call.is(Instruction.CALL) || !this.never.get((int) call.in.a)) {
				return null;
			}
			for (int i = 0; i < count - 1; i++) {
				if (!behind.get(i).pushes()) {
					return null;
				}
			}
			return new ArrayList<>(behind.subList(0, count));
		}

		// The values a miss takes off the stack it finds.
		private int taken(List<Node> miss) {
			return callee(miss).params().size() - (miss.size() - 1);
		}

		private WasmCodeModel.FuncType callee(List<Node> miss) {
			return this.context.function((int) miss.get(miss.size() - 1).in.a);
		}

		// Whether a frame's landings pay: each for its block, its miss and a trap, all
		// for the branch that leaves the body in front of them.
		private boolean pays(Frame around, Map<String, Landing> landings) {
			List<Node> body = around.body;
			boolean leaves = !body.isEmpty() && body.get(body.size() - 1).transfers();
			int gain = leaves ? 0 : around == this.tree.root ? -1 : -2;
			List<Landing> paying = new ArrayList<>();
			for (Landing landing : landings.values()) {
				int cost = 2 + WasmBodyTree.typeSize(Objects.requireNonNull(landing.block.frame).results)
						+ WasmBodyTree.size(landing.first.miss) + 1;
				if (landing.saving > cost) {
					paying.add(landing);
					gain += landing.saving - cost;
				}
			}
			if (gain <= 0) {
				return false;
			}
			for (Landing landing : paying) {
				landing.taken = true;
			}
			return true;
		}

		// Has every site of a landing taken leave for it, the inner sites first.
		private void leave(List<Node> nodes) {
			for (int i = 0; i < nodes.size(); i++) {
				Frame frame = nodes.get(i).frame;
				if (frame == null) {
					continue;
				}
				for (List<Node> arm : frame.arms()) {
					leave(arm);
				}
				if (this.opened.remove(frame) != null) {
					// What it held, but the branch to its end.
					List<Node> held = frame.body.subList(0, frame.body.size() - 1);
					nodes.remove(i);
					nodes.addAll(i, held);
					i += held.size() - 1;
					continue;
				}
				@Nullable Site site = this.sites.get(frame);
				if (site == null || !Objects.requireNonNull(site.landing).taken) {
					continue;
				}
				Frame landing = Objects.requireNonNull(Objects.requireNonNull(site.landing).block.frame);
				List<Node> body = frame.body;
				int at = 0;
				while (body.get(at) != site.branch) {
					at++;
				}
				List<Node> made = new ArrayList<>(body.subList(0, at));
				if (site.carried == null) {
					made.add(Node.of(Instruction.BR_ON_NULL, -1, landing));
					nodes.remove(i);
					nodes.addAll(i, made);
					i += made.size() - 1;
					continue;
				}
				// The cast's block and the miss behind it, which the arm ends with.
				made.add(site.branch.to(landing));
				made.addAll(body.subList(at + 1, body.size()));
				nodes.subList(i, nodes.size()).clear();
				nodes.addAll(made);
				if (site.outer != null) {
					this.opened.put(site.outer, Boolean.TRUE);
				}
				return;
			}
		}

		// Puts a frame's body in the blocks of its landings, each miss behind its block.
		private void land(Frame around, Map<String, Landing> landings) {
			List<Landing> taken = new ArrayList<>();
			for (Landing landing : landings.values()) {
				if (landing.taken) {
					taken.add(landing);
				}
			}
			if (taken.isEmpty()) {
				return;
			}
			List<Node> body = new ArrayList<>(around.body);
			if (body.isEmpty() || !body.get(body.size() - 1).transfers()) {
				body.add(Node.of(Instruction.BR, -1, around));
			}
			for (int k = 0; k < taken.size(); k++) {
				Landing landing = taken.get(k);
				Site first = landing.first;
				Objects.requireNonNull(landing.block.frame).body.addAll(body);
				body = new ArrayList<>();
				body.add(landing.block);
				body.addAll(first.miss);
				// The call does not come back: a trap says so where what it leaves is
				// not what the frame around is to leave.
				List<ValType> left = new ArrayList<>();
				if (first.carried != null && !first.takes) {
					left.add(first.carried);
				}
				left.addAll(callee(first.miss).results());
				List<ValType> wanted = k + 1 < taken.size()
						? Objects.requireNonNull(taken.get(k + 1).block.frame).results : around.results;
				if (!left.equals(wanted)) {
					body.add(Node.of(Instruction.UNREACHABLE, -1));
				}
			}
			around.body.clear();
			around.body.addAll(body);
		}

	}

}
