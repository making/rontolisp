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
import am.ik.wasm.WasmCodeModel.StructType;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A field read again, read once. {@code local.get L; ref.cast (ref T); struct.get T f},
 * of a field no {@code struct.set} of the module stores, answers the same value every
 * time it runs while L holds what it held: where such a read has run on every path to
 * another, L not assigned since, it keeps its value in a local ({@code local.tee}) and
 * the other is {@code local.get} of it, 2 B where 9 stood, with no cast and no load. A
 * read whose cast branches where it fails, {@code br_on_cast_fail}, is one too: behind a
 * read of the same local its cast does not fail, and what stands behind it runs only
 * where its own did not.
 *
 * <p>
 * A test of such a field is read once as well: {@code block (result R) local.get L;
 * br_on_cast_fail 0 .. (ref T); struct.get T f; i32.const K; i32.eq; br 1 end; drop;
 * i32.const 0}, the last of a frame's arm, asks whether the field of what L holds is K
 * and answers 0 for what is no T. Where a test of the same local and field has run on
 * every path to another, it keeps the field in a local -- for what is no T a constant no
 * test of the body compares the field with -- and the other is {@code local.get;
 * i32.const K; i32.eq}.
 *
 * <p>
 * rontolisp's speed levels read an instance's slots this way, through a declared
 * {@code this} and, with the branch, through any other reference and where they store,
 * and test an instance's class by its layout's address
 * ({@code .kb/optimize-dead-code-elimination.md}, "A field read again, read once"). In
 * place: a body gains a local, and nothing is renumbered. A block whose branches all went
 * this way is left for {@link WasmUntargetedBlocks}.
 */
public final class WasmFieldsOnce {

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	/** The sub-opcodes of {@code struct.get}, {@code struct.set} and {@code ref.cast}. */
	private static final int STRUCT_GET = 0x02;

	private static final int STRUCT_SET = 0x05;

	private static final int REF_CAST = 0x16;

	/** The sub-opcode of {@code br_on_cast_fail}. */
	private static final int CAST_FAIL = 0x19;

	private WasmFieldsOnce() {
	}

	/**
	 * Reads once what every body the code model reads reads again.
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
		int threads = WasmParallel.threads();
		// The fields a struct.set stores, each its struct type and index, a slot a range
		// of bodies; and the bodies with two reads to make one of. Read off the
		// instructions' bounds, which every body of a shaken module has: one the code
		// model does not read stores fields too.
		int ranges = WasmParallel.rangeCount(bodies, threads);
		List<Set<List<Integer>>> storedBy = new ArrayList<>();
		for (int r = 0; r < ranges; r++) {
			storedBy.add(new HashSet<>());
		}
		boolean[] unread = new boolean[ranges];
		BitSet[] twiceBy = new BitSet[ranges];
		WasmParallel.forRanges(bodies, threads, (slot, from, to) -> {
			BitSet twice = new BitSet();
			twiceBy[slot] = twice;
			for (int d = from; d < to; d++) {
				byte[] entry = entries.get(d);
				int[] starts;
				try {
					int[] p = { 0 };
					int groups = WasmSections.readU(entry, p);
					for (int i = 0; i < groups; i++) {
						WasmSections.readU(entry, p);
						WasmSections.skipValType(entry, p);
					}
					starts = WasmSections.instructionStarts(entry, p[0], true);
				}
				catch (RuntimeException ex) {
					unread[slot] = true;
					return;
				}
				int reads = 0;
				for (int i = 0; i + 1 < starts.length; i++) {
					if ((entry[starts[i]] & 0xFF) != Instruction.GC_PREFIX) {
						continue;
					}
					int[] p = { starts[i] + 1 };
					int sub = WasmSections.readU(entry, p);
					if (sub == STRUCT_SET) {
						int type = WasmSections.readU(entry, p);
						storedBy.get(slot).add(List.of(type, WasmSections.readU(entry, p)));
					}
					else if (sub == STRUCT_GET && i >= 2 && (entry[starts[i - 2]] & 0xFF) == Instruction.GET_LOCAL
							&& (entry[starts[i - 1]] & 0xFF) == Instruction.GC_PREFIX) {
						int type = WasmSections.readU(entry, p);
						int[] q = { starts[i - 1] + 1 };
						int cast = WasmSections.readU(entry, q);
						if (cast == REF_CAST && WasmSections.readS(entry, q) == type) {
							reads++;
						}
						else if (cast == CAST_FAIL) {
							// flags, the label, the operand's heap type, the cast's
							int flags = entry[q[0]++] & 0xFF;
							WasmSections.readU(entry, q);
							WasmSections.readS(entry, q);
							if ((flags & 0x02) == 0 && WasmSections.readS(entry, q) == type) {
								reads++;
							}
						}
					}
				}
				twice.set(d, reads >= 2);
			}
		});
		Set<List<Integer>> stored = new HashSet<>();
		for (int r = 0; r < ranges; r++) {
			if (unread[r]) {
				return module;
			}
			stored.addAll(storedBy.get(r));
		}
		byte[][] done = new byte[bodies][];
		WasmParallel.forRanges(bodies, threads, (slot, from, to) -> {
			for (int d = from; d < to; d++) {
				byte[] entry = entries.get(d);
				done[d] = entry;
				if (!twiceBy[slot].get(d)) {
					continue;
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
					continue;
				}
				@Nullable List<ValType> locals = new Body(tree, types, stored, type.params().size()).rewrite();
				if (locals != null) {
					byte[] out = tree.write(locals);
					if (out.length < entry.length) {
						done[d] = out;
					}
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

	// local.get; ref.cast (ref T) or br_on_cast_fail to (ref T); struct.get T f.
	private static boolean read(Instr local, Instr cast, Instr get) {
		if (local.op != Instruction.GET_LOCAL || cast.op != Instruction.GC_PREFIX || get.op != Instruction.GC_PREFIX
				|| get.sub != STRUCT_GET) {
			return false;
		}
		if (cast.sub == REF_CAST) {
			return cast.a >= 0 && get.a == cast.a;
		}
		WasmCodeModel.CastBranch branch = cast.cast;
		return cast.sub == CAST_FAIL && branch != null && !branch.toNullable() && branch.to() == get.a;
	}

	// Whether a struct.set of the module may store the field of an object of the type.
	// One of another struct type does where the two types can hold the same objects: one
	// declared under the other, or the same type declared twice. Then the fields of the
	// shorter are the first of the longer, a field that is stored of the same type in
	// both; anything else keeps the two apart.
	private static boolean stored(TypeSection types, Set<List<Integer>> stored, int type, int field) {
		if (!(types.types().get(type) instanceof StructType read) || field >= read.fields().size()) {
			return true;
		}
		for (List<Integer> set : stored) {
			if (set.get(1) != field || !(types.types().get(set.get(0)) instanceof StructType written)) {
				continue;
			}
			int shared = Math.min(read.fields().size(), written.fields().size());
			boolean same = shared > field;
			for (int i = 0; same && i < shared; i++) {
				WasmCodeModel.FieldType a = read.fields().get(i);
				WasmCodeModel.FieldType b = written.fields().get(i);
				same = a.mutable() == b.mutable() && (!a.mutable() || a.storage().equals(b.storage()));
			}
			if (same) {
				return true;
			}
		}
		return false;
	}

	/** A read or a test of a field: where it stands and what it weighs. */
	private static final class Site {

		/** The list it stands in, and the first of its three nodes there. */
		final List<Node> nodes;

		final Node first;

		/** A test's: the frame its answer leaves, whose arm it ends; null for a read. */
		final @Nullable Frame answers;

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
		 * not assigned since; null for one that has to read.
		 */
		@Nullable Set<Site> from;

		/** Whether it stays as it is though others ran in front of it. */
		boolean stays;

		/** How many of the sites to read the local name it among theirs. */
		int uses;

		Site(List<Node> nodes, Node first, @Nullable Frame answers, @Nullable List<Node> holder, int saved, int kept) {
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
	 * The sites of one (local, type, field, kind) others ran in front of, and what their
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

		/** A key's last number: a read of the field, or a test of it. */
		private static final int READ = 0;

		private static final int TEST = 1;

		/** The constants one byte holds, of which a test's local takes one for no T. */
		private static final int CONSTANTS = 64;

		private final WasmBodyTree tree;

		private final TypeSection types;

		private final Set<List<Integer>> stored;

		/** Whether a field of a type may be stored, as far as asked. */
		private final Map<List<Integer>, Boolean> storable = new HashMap<>();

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
		 * What has been read on every path that leaves a frame by a branch, as far as
		 * walked.
		 */
		private final Map<Frame, Map<List<Integer>, Set<Site>>> left = new IdentityHashMap<>();

		/** The sites others ran in front of, by key, in the order found. */
		private final Map<List<Integer>, Again> again = new LinkedHashMap<>();

		/** The constants a key's tests compare the field with. */
		private final Map<List<Integer>, Set<Long>> compared = new HashMap<>();

		Body(WasmBodyTree tree, TypeSection types, Set<List<Integer>> stored, int params) {
			this.tree = tree;
			this.types = types;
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
			// The most saved first: a local of a type the body declares none of
			// behind its last costs its declaration, the next of that type nothing.
			paying.sort((a, b) -> Integer.compare(b.gain, a.gain));
			Map<ValType, List<Again>> byType = new LinkedHashMap<>();
			for (Again of : paying) {
				// A test's local holds the field, an i32 it is compared as.
				ValType type = ValType.I32;
				if (of.key.get(3) == READ) {
					StructType struct = (StructType) this.types.types().get(of.key.get(1));
					ValType storage = struct.fields().get(of.key.get(2)).storage();
					type = storage.isRef() ? new ValType(0x63, storage.heap(), true) : storage;
				}
				@Nullable List<Again> same = byType.get(type);
				if (same == null) {
					boolean declared = !locals.isEmpty() && locals.get(locals.size() - 1).equals(type);
					if (of.gain <= (declared ? 0 : 1 + WasmBodyTree.typeSize(List.of(type)))) {
						continue;
					}
					same = new ArrayList<>();
					byType.put(type, same);
				}
				same.add(of);
			}
			if (byType.isEmpty()) {
				return null;
			}
			// The type of the body's last local first, to share its declaration.
			List<ValType> order = new ArrayList<>(byType.keySet());
			if (!locals.isEmpty() && order.remove(locals.get(locals.size() - 1))) {
				order.add(0, locals.get(locals.size() - 1));
			}
			for (ValType type : order) {
				for (Again of : Objects.requireNonNull(byType.get(type))) {
					int local = this.params + locals.size();
					locals.add(type);
					Set<Site> keeping = new LinkedHashSet<>();
					for (Site site : of.sites) {
						if (!site.stays) {
							keeping.addAll(Objects.requireNonNull(site.from));
						}
					}
					int none = of.key.get(3) == TEST ? none(of.key) : 0;
					for (Site site : keeping) {
						keeps(site, local, none);
					}
					for (Site site : of.sites) {
						if (!site.stays) {
							takes(site, local);
						}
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

		// Has a site keep what it reads in the local. A test's block answers the field,
		// or the constant for what is no T, and the comparison stands behind it.
		private void keeps(Site site, int local, int none) {
			int at = site.index();
			if (site.answers == null) {
				site.nodes.add(at + 3, Node.of(Instruction.TEE_LOCAL, local));
				return;
			}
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

		// Has a site read the local.
		private static void takes(Site site, int local) {
			int at = site.index();
			List<Node> reads = new ArrayList<>(List.of(Node.of(Instruction.GET_LOCAL, local)));
			if (site.answers != null) {
				List<Node> body = Objects.requireNonNull(site.nodes.get(at).frame).body;
				reads.add(body.get(3));
				reads.add(body.get(4));
			}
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
			if (of.key.get(3) == TEST && none(of.key) >= CONSTANTS) {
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

		private boolean storable(Instr get) {
			return this.storable.computeIfAbsent(List.of((int) get.a, (int) get.b),
					of -> stored(this.types, this.stored, of.get(0), of.get(1)));
		}

		// Walks a frame's arm with what has been read on every path to its start: by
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
				@Nullable List<Integer> key = i + 2 < nodes.size() ? key(node, nodes.get(i + 1), nodes.get(i + 2)) : null;
				if (key != null) {
					Site site = new Site(nodes, node, null, null,
							WasmBodyTree.size(nodes.subList(i, i + 3)) - this.index, this.index);
					@Nullable Set<Site> from = read.get(key);
					if (from != null) {
						// Its cast does not fail: the local holds what one of those read.
						site.from = from;
						this.again.computeIfAbsent(key, Again::new).sites.add(site);
					}
					else {
						leave(nodes.get(i + 1), read);
						read.put(key, Set.of(site));
					}
					i += 2;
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

		// The key of three instructions that read a field no instruction stores, which
		// they read the same of again while the local holds what it held; null for any
		// others.
		private @Nullable List<Integer> key(Node local, Node cast, Node get) {
			if (cast.frame != null || get.frame != null || !WasmFieldsOnce.read(local.in, cast.in, get.in)
					|| storable(get.in)) {
				return null;
			}
			return List.of((int) local.in.a, (int) get.in.a, (int) get.in.b, READ);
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
			if (!WasmFieldsOnce.read(body.get(0).in, body.get(1).in, body.get(2).in) || body.get(1).in.sub != CAST_FAIL
					|| body.get(1).targets[0] != block || !body.get(3).is(Instruction.I32_CONST)
					|| !body.get(4).is(Instruction.I32_EQ) || !body.get(5).is(Instruction.BR)
					|| body.get(5).targets[0] != in || storable(body.get(2).in)) {
				return false;
			}
			Instr get = body.get(2).in;
			List<Integer> key = List.of((int) body.get(0).in.a, (int) get.a, (int) get.b, TEST);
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

		// A frame, entered with what has been read; answers what has been where it ends.
		// `holder` is the list its node stands in.
		private @Nullable Map<List<Integer>, Set<Site>> enter(List<Node> holder, Frame frame,
				Map<List<Integer>, Set<Site>> read) {
			BitSet assigns = Objects.requireNonNull(this.assigned.get(frame));
			if (frame.landings.length > 0) {
				// An exception leaves from anywhere in the body: what was read in
				// front of it, of the locals the body does not assign.
				Map<List<Integer>, Set<Site>> thrown = new HashMap<>(read);
				thrown.keySet().removeIf(key -> assigns.get(key.get(0)));
				for (Frame landing : frame.landings) {
					leave(landing, thrown);
				}
			}
			if (frame.op == Instruction.LOOP) {
				// A turn starts with what was read in front of the loop, of the locals no
				// turn assigns.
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

		// A branch leaves for the frames it names with what has been read: a loop takes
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

		// What has been read on both of two paths, null for one that none takes: the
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
