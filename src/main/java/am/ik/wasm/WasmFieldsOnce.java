package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import am.ik.wasm.WasmBodyTree.Frame;
import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A field tested again, read once. {@code block (result R) local.get L; br_on_cast_fail 0
 * .. (ref T); struct.get T f; i32.const K; i32.eq; br 1 end; drop; i32.const 0}, the last
 * of a frame's arm, asks whether the field of what L holds is K and answers 0 for what is
 * no T. Of a field no {@code struct.set} of the module stores it answers the same every
 * time it runs while L holds what it held: where such a test has run on every path to
 * another of the same field, L not assigned since, it keeps the field in a local
 * ({@code local.tee}) -- for what is no T a constant no test of the body compares the
 * field with -- and the other is {@code local.get; i32.const K; i32.eq}, with no cast and
 * no load.
 *
 * <p>
 * rontolisp's speed levels test an instance's class by its layout's address this way
 * ({@code .kb/optimize-dead-code-elimination.md}, "A field tested again, read once").
 * What a test shares with no other, and every other read of a field, is
 * {@link WasmValuesOnce}'s. In place: a body gains a local, and nothing is renumbered.
 */
public final class WasmFieldsOnce {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	private WasmFieldsOnce() {
	}

	/**
	 * Reads once what every body the code model reads tests again.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module; the input itself when no body gains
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
		@Nullable WasmStoredFields stored = WasmStoredFields.of(entries, types);
		if (stored == null) {
			return module;
		}
		byte[][] done = new byte[bodies][];
		WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
			byte[] entry = entries.get(d);
			done[d] = entry;
			if (!twice(entry)) {
				return;
			}
			WasmCodeModel.FuncType type = types.func(functionTypes[imported + d]);
			@Nullable WasmBodyTree tree = null;
			try {
				tree = WasmBodyTree.of(entry, type, types, functionTypes);
			}
			catch (RuntimeException ex) {
				// A body outside the code model's subset stays as it is.
			}
			if (tree == null) {
				return;
			}
			@Nullable List<ValType> locals = new Body(tree, stored, type.params().size()).rewrite();
			if (locals != null) {
				byte[] out = tree.write(locals);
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

	// Whether a body has two of what every test has: br_on_cast_fail; struct.get;
	// i32.const; i32.eq. Read off the instructions' bounds, which are known of every body
	// once the stored fields are.
	private static boolean twice(byte[] entry) {
		int[] p = { 0 };
		int groups = WasmSections.readU(entry, p);
		for (int i = 0; i < groups; i++) {
			WasmSections.readU(entry, p);
			WasmSections.skipValType(entry, p);
		}
		int[] starts = WasmSections.instructionStarts(entry, p[0], true);
		int tests = 0;
		for (int i = 0; i + 3 < starts.length; i++) {
			if (gc(entry, starts[i], Instruction.BR_ON_CAST_FAIL) && gc(entry, starts[i + 1], Instruction.STRUCT_GET)
					&& (entry[starts[i + 2]] & 0xFF) == Instruction.I32_CONST
					&& (entry[starts[i + 3]] & 0xFF) == Instruction.I32_EQ) {
				tests++;
			}
		}
		return tests >= 2;
	}

	private static boolean gc(byte[] entry, int at, int sub) {
		return (entry[at] & 0xFF) == Instruction.GC_PREFIX && entry[at + 1] == sub;
	}

	// local.get; br_on_cast_fail to (ref T); struct.get T f.
	private static boolean read(Instr local, Instr cast, Instr get) {
		WasmCodeModel.CastBranch branch = cast.cast;
		return local.op == Instruction.GET_LOCAL && cast.op == Instruction.GC_PREFIX
				&& cast.sub == Instruction.BR_ON_CAST_FAIL && branch != null && !branch.toNullable()
				&& get.op == Instruction.GC_PREFIX && get.sub == Instruction.STRUCT_GET && get.a == branch.to();
	}

	/** A test of a field: where it stands and what it weighs. */
	private static final class Site {

		/** The list it stands in, and the first of its three nodes there. */
		final List<Node> nodes;

		final Node first;

		/** The frame its answer leaves, whose arm it ends. */
		final Frame answers;

		/**
		 * The list that frame's node stands in where the frame goes with the test, the
		 * branch of which alone names it; else null.
		 */
		final @Nullable List<Node> holder;

		/** The bytes it is shorter by reading the local. */
		final int saved;

		/** The bytes it is longer by keeping its value for others. */
		final int kept;

		/**
		 * The sites one of which ran last in front of this one on every path, the local
		 * not assigned since; null for one that has to read the field.
		 */
		@Nullable Set<Site> from;

		/** Whether it stays as it is though others ran in front of it. */
		boolean stays;

		/** How many of the sites to read the local name it among theirs. */
		int uses;

		Site(List<Node> nodes, Node first, Frame answers, @Nullable List<Node> holder, int saved, int kept) {
			this.nodes = nodes;
			this.first = first;
			this.answers = answers;
			this.holder = holder;
			this.saved = saved;
			this.kept = kept;
		}

		/** Where its first node stands in its list. */
		int index() {
			int at = 0;
			while (this.nodes.get(at) != this.first) {
				at++;
			}
			return at;
		}

		/** Where the node of the frame its answer leaves stands in the holder. */
		int around() {
			List<Node> in = Objects.requireNonNull(this.holder);
			int at = 0;
			while (in.get(at).frame != this.answers) {
				at++;
			}
			return at;
		}

	}

	/**
	 * The sites of one (local, type, field) others ran in front of, and what their
	 * reading a local saves.
	 */
	private static final class Again {

		final List<Integer> key;

		final List<Site> sites = new ArrayList<>();

		int gain;

		Again(List<Integer> key) {
			this.key = key;
		}

	}

	/** One body. */
	private static final class Body {

		/** The constants one byte holds, of which a test's local takes one for no T. */
		private static final int CONSTANTS = 64;

		private final WasmBodyTree tree;

		private final WasmStoredFields stored;

		private final int params;

		/** The bytes a new local's read or tee takes: its index is past the body's. */
		private final int index;

		/**
		 * The locals the instructions of a frame assign, those of the frames in it too.
		 */
		private final Map<Frame, BitSet> assigned = new IdentityHashMap<>();

		/** The branches and catches that name a frame. */
		private final Map<Frame, Integer> named = new IdentityHashMap<>();

		/**
		 * What has been tested on every path that leaves a frame by a branch, as far as
		 * walked.
		 */
		private final Map<Frame, Map<List<Integer>, Set<Site>>> left = new IdentityHashMap<>();

		/** The sites others ran in front of, by key, in the order found. */
		private final Map<List<Integer>, Again> again = new LinkedHashMap<>();

		/** The constants a key's tests compare the field with. */
		private final Map<List<Integer>, Set<Long>> compared = new HashMap<>();

		Body(WasmBodyTree tree, WasmStoredFields stored, int params) {
			this.tree = tree;
			this.stored = stored;
			this.params = params;
			this.index = tree.locals.size() < 0x80 ? 2 : 3;
		}

		// The locals the body declares with the new ones behind them, or null where
		// nothing is read once.
		@Nullable List<ValType> rewrite() {
			survey(this.tree.root);
			walk(null, this.tree.root, this.tree.root.body, new HashMap<>());
			List<ValType> locals = new ArrayList<>(this.tree.locals.subList(this.params, this.tree.locals.size()));
			List<Again> paying = new ArrayList<>();
			for (Again of : this.again.values()) {
				if (weigh(of) > 0) {
					paying.add(of);
				}
			}
			// The most saved first: the first costs the declaration of the type where the
			// body's last local is of another, the next nothing.
			paying.sort((a, b) -> Integer.compare(b.gain, a.gain));
			boolean declared = !locals.isEmpty() && locals.get(locals.size() - 1).isI32();
			if (paying.isEmpty() || !declared && paying.get(0).gain <= 2) {
				return null;
			}
			for (Again of : paying) {
				int local = this.params + locals.size();
				// It holds the field, an i32 it is compared as.
				locals.add(ValType.I32);
				Set<Site> keeping = new LinkedHashSet<>();
				for (Site site : of.sites) {
					if (!site.stays) {
						keeping.addAll(Objects.requireNonNull(site.from));
					}
				}
				int none = none(of.key);
				for (Site site : keeping) {
					keeps(site, local, none);
				}
				for (Site site : of.sites) {
					if (!site.stays) {
						takes(site, local);
					}
				}
			}
			return locals;
		}

		// The least constant none of a key's tests compares the field with.
		private int none(List<Integer> key) {
			Set<Long> constants = Objects.requireNonNull(this.compared.get(key));
			int none = 0;
			while (constants.contains((long) none)) {
				none++;
			}
			return none;
		}

		// Has a test keep the field in the local: its block answers the field, or the
		// constant for what is no T, and the comparison stands behind it.
		private void keeps(Site site, int local, int none) {
			int at = site.index();
			Node block = site.nodes.get(at);
			List<Node> body = Objects.requireNonNull(block.frame).body;
			List<Node> compares = List.of(Node.of(Instruction.TEE_LOCAL, local), body.get(3), body.get(4));
			Node leaves = body.get(5);
			body.subList(3, 6).clear();
			if (none != 0) {
				site.nodes.set(at + 2, Node.of(Instruction.I32_CONST, none));
			}
			if (site.holder != null) {
				// The frame around answers the field as it answered the test.
				body.add(leaves);
				site.holder.addAll(site.around() + 1, compares);
				return;
			}
			Node field = Frame.open(Instruction.BLOCK, List.of(ValType.I32), site.nodes.subList(at, at + 3));
			body.add(leaves.to(Objects.requireNonNull(field.frame)));
			site.nodes.subList(at, at + 3).clear();
			site.nodes.add(at, field);
			site.nodes.addAll(at + 1, compares);
		}

		// Has a test read the local.
		private static void takes(Site site, int local) {
			int at = site.index();
			List<Node> body = Objects.requireNonNull(site.nodes.get(at).frame).body;
			List<Node> reads = List.of(Node.of(Instruction.GET_LOCAL, local), body.get(3), body.get(4));
			if (site.holder != null) {
				// The frame went with the branch that alone named it.
				int around = site.around();
				site.holder.remove(around);
				site.holder.addAll(around, reads);
				return;
			}
			site.nodes.subList(at, at + 3).clear();
			site.nodes.addAll(at, reads);
		}

		// What the sites of one key save reading a local, the sites in front of them
		// keeping the value: a site that saves no more than the sites only it needs
		// cost stays as it is.
		private int weigh(Again of) {
			for (Site site : of.sites) {
				for (Site from : Objects.requireNonNull(site.from)) {
					from.uses++;
				}
			}
			if (none(of.key) >= CONSTANTS) {
				return 0;
			}
			boolean dropped = true;
			while (dropped) {
				dropped = false;
				for (Site site : of.sites) {
					if (site.stays) {
						continue;
					}
					int own = 0;
					for (Site from : Objects.requireNonNull(site.from)) {
						if (from.uses == 1) {
							own += from.kept;
						}
					}
					if (site.saved <= own) {
						site.stays = true;
						dropped = true;
						for (Site from : Objects.requireNonNull(site.from)) {
							from.uses--;
						}
					}
				}
			}
			Set<Site> keeping = new HashSet<>();
			of.gain = 0;
			for (Site site : of.sites) {
				if (!site.stays) {
					of.gain += site.saved;
					keeping.addAll(Objects.requireNonNull(site.from));
				}
			}
			for (Site site : keeping) {
				of.gain -= site.kept;
			}
			return of.gain;
		}

		// The locals a frame assigns, and the branches that name each frame.
		private BitSet survey(Frame frame) {
			BitSet set = new BitSet();
			for (Frame landing : frame.landings) {
				this.named.merge(landing, 1, Integer::sum);
			}
			for (List<Node> arm : frame.arms()) {
				for (Node node : arm) {
					if (node.is(Instruction.SET_LOCAL) || node.is(Instruction.TEE_LOCAL)) {
						set.set((int) node.in.a);
					}
					for (Frame target : node.targets) {
						this.named.merge(target, 1, Integer::sum);
					}
					if (node.frame != null) {
						set.or(survey(node.frame));
					}
				}
			}
			this.assigned.put(frame, set);
			return set;
		}

		// Walks a frame's arm with what has been tested on every path to its start: by
		// key, the sites one of which ran last, the local not assigned since. Answers the
		// same for the arm's end, null where no path reaches it. `holder` is the list
		// the frame's node stands in.
		private @Nullable Map<List<Integer>, Set<Site>> walk(@Nullable List<Node> holder, Frame in, List<Node> nodes,
				Map<List<Integer>, Set<Site>> read) {
			for (int i = 0; i < nodes.size(); i++) {
				Node node = nodes.get(i);
				Frame frame = node.frame;
				if (frame != null) {
					if (test(holder, in, nodes, i, read)) {
						return read;
					}
					@Nullable Map<List<Integer>, Set<Site>> behind = enter(nodes, frame, read);
					if (behind == null) {
						return null;
					}
					read = behind;
					continue;
				}
				if (node.is(Instruction.SET_LOCAL) || node.is(Instruction.TEE_LOCAL)) {
					int local = (int) node.in.a;
					read.keySet().removeIf(of -> of.get(0) == local);
				}
				leave(node, read);
				if (node.transfers()) {
					return null;
				}
			}
			return read;
		}

		// A test of a field, the last of the arm of a frame that leaves an i32: block
		// (result R) local.get L; br_on_cast_fail 0 .. (ref T); struct.get T f; i32.const
		// K; i32.eq; br (the frame) end; drop; i32.const 0. Either way the frame ends
		// with the answer, and behind it the test has run.
		private boolean test(@Nullable List<Node> holder, Frame in, List<Node> nodes, int i,
				Map<List<Integer>, Set<Site>> read) {
			Frame block = Objects.requireNonNull(nodes.get(i).frame);
			if (i + 3 != nodes.size() || block.op != Instruction.BLOCK || block.other != null || !block.params.isEmpty()
					|| block.results.size() != 1 || block.body.size() != 6 || this.named.getOrDefault(block, 0) != 1
					|| in.op == Instruction.LOOP || in.results.size() != 1 || !in.results.get(0).isI32()) {
				return false;
			}
			Node drop = nodes.get(i + 1);
			Node zero = nodes.get(i + 2);
			if (drop.frame != null || !drop.is(Instruction.DROP) || zero.frame != null
					|| !zero.is(Instruction.I32_CONST) || zero.in.a != 0) {
				return false;
			}
			List<Node> body = block.body;
			for (Node node : body) {
				if (node.frame != null) {
					return false;
				}
			}
			Instr get = body.get(2).in;
			if (!read(body.get(0).in, body.get(1).in, get) || body.get(1).targets[0] != block
					|| !body.get(3).is(Instruction.I32_CONST) || !body.get(4).is(Instruction.I32_EQ)
					|| !body.get(5).is(Instruction.BR) || body.get(5).targets[0] != in
					|| this.stored.stores((int) get.a, (int) get.b)) {
				return false;
			}
			List<Integer> key = List.of((int) body.get(0).in.a, (int) get.a, (int) get.b);
			this.compared.computeIfAbsent(key, of -> new HashSet<>()).add(body.get(3).in.a);
			// A block the test's branch alone names goes with it: its type and its end.
			boolean alone = holder != null && in.op == Instruction.BLOCK && in.params.isEmpty()
					&& this.named.getOrDefault(in, 0) == 1;
			int around = alone ? 2 + WasmBodyTree.typeSize(in.results) : 0;
			int saved = WasmBodyTree.size(nodes.subList(i, i + 3)) + around - this.index
					- WasmBodyTree.size(body.subList(3, 5));
			Site site = new Site(nodes, nodes.get(i), in, alone ? holder : null, saved,
					this.index + (alone ? 0 : 2 + WasmBodyTree.typeSize(in.results)));
			@Nullable Set<Site> from = read.get(key);
			if (from != null) {
				site.from = from;
				this.again.computeIfAbsent(key, Again::new).sites.add(site);
			}
			else {
				read.put(key, Set.of(site));
			}
			return true;
		}

		// A frame, entered with what has been tested; answers what has been where it
		// ends.
		// `holder` is the list its node stands in.
		private @Nullable Map<List<Integer>, Set<Site>> enter(List<Node> holder, Frame frame,
				Map<List<Integer>, Set<Site>> read) {
			BitSet assigns = Objects.requireNonNull(this.assigned.get(frame));
			if (frame.landings.length > 0) {
				// An exception leaves from anywhere in the body: what was tested in
				// front of it, of the locals the body does not assign.
				Map<List<Integer>, Set<Site>> thrown = new HashMap<>(read);
				thrown.keySet().removeIf(key -> assigns.get(key.get(0)));
				for (Frame landing : frame.landings) {
					leave(landing, thrown);
				}
			}
			if (frame.op == Instruction.LOOP) {
				// A turn starts with what was tested in front of the loop, of the locals
				// no turn assigns.
				read.keySet().removeIf(key -> assigns.get(key.get(0)));
				return walk(holder, frame, frame.body, read);
			}
			@Nullable Map<List<Integer>, Set<Site>> behind;
			if (frame.op == Instruction.IF) {
				behind = walk(holder, frame, frame.body, new HashMap<>(read));
				behind = both(behind, frame.other == null ? read : walk(holder, frame, frame.other, read));
			}
			else {
				behind = walk(holder, frame, frame.body, read);
			}
			return both(behind, this.left.remove(frame));
		}

		// A branch leaves for the frames it names with what has been tested: a loop takes
		// it at its start, where it is asked again.
		private void leave(Node node, Map<List<Integer>, Set<Site>> read) {
			for (Frame target : node.targets) {
				leave(target, read);
			}
		}

		private void leave(Frame target, Map<List<Integer>, Set<Site>> read) {
			if (target.op != Instruction.LOOP && target != this.tree.root) {
				this.left.put(target, Objects.requireNonNull(both(new HashMap<>(read), this.left.get(target))));
			}
		}

		// What has been tested on both of two paths, null for one that none takes: the
		// sites of either.
		private static @Nullable Map<List<Integer>, Set<Site>> both(@Nullable Map<List<Integer>, Set<Site>> a,
				@Nullable Map<List<Integer>, Set<Site>> b) {
			if (a == null || b == null) {
				return a == null ? b : a;
			}
			Map<List<Integer>, Set<Site>> out = new HashMap<>();
			for (Map.Entry<List<Integer>, Set<Site>> of : a.entrySet()) {
				@Nullable Set<Site> other = b.get(of.getKey());
				if (other == null) {
					continue;
				}
				if (other.equals(of.getValue())) {
					out.put(of.getKey(), other);
				}
				else {
					Set<Site> either = new LinkedHashSet<>(of.getValue());
					either.addAll(other);
					out.put(of.getKey(), either);
				}
			}
			return out;
		}

	}

}
