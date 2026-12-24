package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import am.ik.wasm.WasmBodyTree.Node;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.StructType;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A field read again, read once. {@code local.get L; ref.cast (ref T); struct.get T f},
 * of a local the body never assigns and a field no {@code struct.set} of the module
 * stores, answers the same value every time it runs: where one such read stands in front
 * of another in a frame -- straight in the frame's own instructions, so that the other
 * runs only behind it -- the first keeps its value in a local ({@code local.tee}) and the
 * other is {@code local.get} of it, 2 B where 9 stood, with no cast and no load. A read
 * whose cast branches where it fails, {@code br_on_cast_fail}, is one too: behind a read
 * of the same local its cast does not fail, and what stands behind it runs only where its
 * own did not.
 *
 * <p>
 * rontolisp's speed levels read an instance's slots this way, through a declared
 * {@code this} and, with the branch, through any other reference and where they store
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

	/** A read: the list it stands in and its first instruction. */
	private record Site(List<Node> nodes, Node first) {
	}

	/** A read others stand behind, and those. */
	private static final class First {

		final Site site;

		final List<Site> behind = new ArrayList<>();

		First(Site site) {
			this.site = site;
		}

	}

	/** One body. */
	private static final class Body {

		private final WasmBodyTree tree;

		private final TypeSection types;

		private final Set<List<Integer>> stored;

		/** Whether a field of a type may be stored, as far as asked. */
		private final Map<List<Integer>, Boolean> storable = new HashMap<>();

		private final int params;

		/** The locals the body assigns. */
		private final BitSet assigned = new BitSet();

		/** The first reads of each (local, type, field), in the order found. */
		private final Map<List<Integer>, List<First>> firsts = new LinkedHashMap<>();

		Body(WasmBodyTree tree, TypeSection types, Set<List<Integer>> stored, int params) {
			this.tree = tree;
			this.types = types;
			this.stored = stored;
			this.params = params;
		}

		// The locals the body declares with the new ones behind them, or null where
		// nothing is read once.
		@Nullable List<ValType> rewrite() {
			assigned(this.tree.root.body);
			find(this.tree.root.body, Map.of());
			List<ValType> locals = new ArrayList<>(this.tree.locals.subList(this.params, this.tree.locals.size()));
			boolean any = false;
			for (Map.Entry<List<Integer>, List<First>> of : this.firsts.entrySet()) {
				// A read behind is its three instructions less a local.get, its first 2
				// more, the local some 3.
				int gain = -3;
				for (First first : of.getValue()) {
					gain -= first.behind.isEmpty() ? 0 : 2;
					for (Site site : first.behind) {
						int at = index(site);
						gain += WasmBodyTree.size(site.nodes().subList(at, at + 3)) - 2;
					}
				}
				if (gain <= 0) {
					continue;
				}
				List<Integer> key = of.getKey();
				StructType struct = (StructType) this.types.types().get(key.get(1));
				ValType storage = struct.fields().get(key.get(2)).storage();
				int local = this.params + locals.size();
				locals.add(storage.isRef() ? new ValType(0x63, storage.heap(), true) : storage);
				for (First first : of.getValue()) {
					if (first.behind.isEmpty()) {
						continue;
					}
					List<Node> nodes = first.site.nodes();
					nodes.add(index(first.site) + 3, Node.of(Instruction.TEE_LOCAL, local));
					for (Site site : first.behind) {
						int at = index(site);
						site.nodes().subList(at, at + 3).clear();
						site.nodes().add(at, Node.of(Instruction.GET_LOCAL, local));
					}
				}
				any = true;
			}
			return any ? locals : null;
		}

		private static int index(Site site) {
			int at = 0;
			while (site.nodes().get(at) != site.first()) {
				at++;
			}
			return at;
		}

		private void assigned(List<Node> nodes) {
			for (Node node : nodes) {
				if (node.is(Instruction.SET_LOCAL) || node.is(Instruction.TEE_LOCAL)) {
					this.assigned.set((int) node.in.a);
				}
				if (node.frame != null) {
					for (List<Node> arm : node.frame.arms()) {
						assigned(arm);
					}
				}
			}
		}

		// The reads of a frame's arm: one stands behind another where that one is an
		// instruction of this arm or of an arm around it, in front. What runs there ran
		// behind it: nothing enters a frame but at its start.
		private void find(List<Node> nodes, Map<List<Integer>, First> around) {
			Map<List<Integer>, First> known = around;
			for (int i = 0; i < nodes.size(); i++) {
				Node node = nodes.get(i);
				if (node.frame != null) {
					for (List<Node> arm : node.frame.arms()) {
						find(arm, known);
					}
					continue;
				}
				if (i + 2 >= nodes.size() || nodes.get(i + 1).frame != null || nodes.get(i + 2).frame != null
						|| !read(node.in, nodes.get(i + 1).in, nodes.get(i + 2).in)
						|| this.assigned.get((int) node.in.a)) {
					continue;
				}
				Instr get = nodes.get(i + 2).in;
				if (this.storable.computeIfAbsent(List.of((int) get.a, (int) get.b),
						of -> stored(this.types, this.stored, of.get(0), of.get(1)))) {
					continue;
				}
				List<Integer> key = List.of((int) node.in.a, (int) get.a, (int) get.b);
				Site site = new Site(nodes, node);
				@Nullable First first = known.get(key);
				if (first != null) {
					first.behind.add(site);
				}
				else {
					first = new First(site);
					if (known == around) {
						known = new HashMap<>(around);
					}
					known.put(key, first);
					this.firsts.computeIfAbsent(key, made -> new ArrayList<>()).add(first);
				}
				i += 2;
			}
		}

	}

}
