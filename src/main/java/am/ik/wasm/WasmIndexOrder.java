package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.stream.IntStream;

import am.ik.wasm.WasmSections.ElementSegment;
import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * Renumbers the defined functions, the defined globals and the types by how often the
 * module names them: an index is an unsigned LEB128 wherever it is named, one byte below
 * 128 and two below 16,384, so the callees a module calls most take the short ones. A
 * type named as a heap type or a block type is a signed LEB128, one byte below 64. The
 * ones that take indices of one length keep the order they had among themselves: a body
 * moved away from the bodies it resembles costs the compressor the repetition it found
 * there, so only what changes length moves. Imports keep their indices (they come first
 * in their index space); a global whose initializer reads another defined global still
 * follows it. The bodies, initializers, exports and the start function are rewritten, a
 * permutation; what goes is a type or a global nothing names, which the passes behind the
 * shake leave where they take its last use. The last step over a finished module, beside
 * {@link WasmLocalOrder}'s renumbering of each function's locals.
 */
public final class WasmIndexOrder {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_TABLE = 4;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_START = 8;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	private static final int SEC_TAG = 13;

	private WasmIndexOrder() {
	}

	/**
	 * The renumbered module and where each function went.
	 *
	 * @param module the module
	 * @param funcRemap old function index to new, imports included; null when the
	 * functions kept their order
	 */
	public record Reordered(byte[] module, int @Nullable [] funcRemap) {
	}

	/**
	 * Renumbers the module's defined functions, globals and types.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the renumbered module; the input itself when nothing moves or the module
	 * holds a table or an element segment of a form the passes do not write
	 */
	public static Reordered reorder(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section tableSec = WasmSections.find(sections, SEC_TABLE);
		@Nullable Section elementSec = WasmSections.find(sections, SEC_ELEMENT);
		@Nullable List<ElementSegment> elements = elementSec == null ? List.of()
				: WasmSections.parseElements(elementSec.payload());
		if (elements == null || tableSec != null && !WasmSections.isFunctionTable(tableSec.payload())) {
			return new Reordered(module, null);
		}
		@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		@Nullable Section globalSec = WasmSections.find(sections, SEC_GLOBAL);
		@Nullable Section importSec = WasmSections.find(sections, SEC_IMPORT);
		@Nullable Section exportSec = WasmSections.find(sections, SEC_EXPORT);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section tagSec = WasmSections.find(sections, SEC_TAG);
		List<WasmSections.ImportEntry> imports = importSec == null ? List.of()
				: WasmSections.parseImports(importSec.payload());
		int importedFuncs = 0;
		int importedGlobals = 0;
		for (WasmSections.ImportEntry e : imports) {
			if (e.kind() == WasmSections.KIND_FUNC) {
				importedFuncs++;
			}
			else if (e.kind() == WasmSections.KIND_GLOBAL) {
				importedGlobals++;
			}
		}
		int[] defTypes = functionSec == null ? new int[0] : WasmSections.parseFunctionSection(functionSec.payload());
		List<byte[]> entries = codeSec == null ? List.of() : WasmSections.parseCodeEntries(codeSec.payload());
		byte[] globalBytes = globalSec == null ? new byte[0] : globalSec.payload();
		List<WasmSections.GlobalEntry> globals = globalSec == null ? List.of()
				: WasmSections.scanGlobalEntries(globalBytes);
		List<WasmSections.TypeEntry> typeEntries = typeSec == null ? List.of()
				: WasmSections.parseTypeSection(typeSec.payload());
		List<Ref> tagRefs = tagSec == null ? List.of() : WasmSections.scanTagSection(tagSec.payload());
		int totalFuncs = importedFuncs + entries.size();
		int totalGlobals = importedGlobals + globals.size();
		int totalTypes = 0;
		for (WasmSections.TypeEntry e : typeEntries) {
			totalTypes += e.typeCount();
		}
		long[] funcUses = new long[totalFuncs];
		long[] globalUses = new long[totalGlobals];
		Uses typeUses = new Uses(totalTypes);
		for (int t : defTypes) {
			typeUses.unsigned[t]++;
		}
		for (WasmSections.ImportEntry e : imports) {
			typeUses.count(e.refs());
		}
		typeUses.count(tagRefs);
		List<List<Ref>> bodyRefs = new ArrayList<>(entries.size());
		for (byte[] entry : entries) {
			List<Ref> refs = WasmSections.scanFinishedBody(entry);
			bodyRefs.add(refs);
			count(refs, funcUses, globalUses);
			typeUses.count(refs);
		}
		elements = declaredOnce(elements);
		for (ElementSegment segment : elements) {
			for (int f : segment.funcs()) {
				funcUses[f]++;
			}
		}
		// A global's initializer may read only a global before it: one pass from the last
		// finds the ones nothing names. One naming a function declares it, and stays.
		List<List<Integer>> readers = new ArrayList<>(globals.size());
		int[] pending = new int[globals.size()];
		for (int g = 0; g < globals.size(); g++) {
			readers.add(new ArrayList<>(0));
		}
		BitSet exportedGlobals = new BitSet();
		Arrays.stream(WasmSections.exported(exportSec, WasmSections.KIND_GLOBAL)).forEach(exportedGlobals::set);
		BitSet unnamed = new BitSet();
		for (int g = globals.size() - 1; g >= 0; g--) {
			List<Ref> refs = globals.get(g).refs();
			if (globalUses[importedGlobals + g] == 0 && !exportedGlobals.get(importedGlobals + g)
					&& refs.stream().noneMatch(r -> r.kind() == RefKind.FUNC)) {
				unnamed.set(importedGlobals + g);
				continue;
			}
			count(refs, funcUses, globalUses);
			typeUses.count(refs);
			for (Ref r : refs) {
				if (r.kind() == RefKind.GLOBAL && r.index() >= importedGlobals) {
					readers.get(r.index() - importedGlobals).add(g);
					pending[g]++;
				}
			}
		}
		int[] funcRemap = cheaper(tiered(importedFuncs, funcUses), funcUses);
		int[] globalTiers = tiered(importedGlobals, globalUses);
		int[] globalRemap = without(unnamed, cheaper(follows(globalTiers, importedGlobals, readers) ? globalTiers
				: order(importedGlobals, globalUses, readers, pending), globalUses));
		List<WasmSections.TypeEntry> named = named(typeEntries, typeUses);
		int[] typeRemap = typeOrder(named, typeUses);
		if (identity(funcRemap) && identity(globalRemap) && identity(typeRemap)) {
			return new Reordered(module, null);
		}
		Remaps remaps = new Remaps(funcRemap, globalRemap, typeRemap);
		List<ElementSegment> renamed = new ArrayList<>(elements.size());
		for (ElementSegment segment : elements) {
			IntStream funcs = Arrays.stream(segment.funcs()).map(f -> funcRemap[f]);
			renamed.add(new ElementSegment(segment.offset(), (segment.declares() ? funcs.sorted() : funcs).toArray()));
		}
		int[] defOf = inverse(funcRemap, importedFuncs);
		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, entries.size());
		WasmSections.writeU(code, entries.size());
		for (int d : defOf) {
			WasmSections.writeU(functions, typeRemap[defTypes[d]]);
			byte[] entry = applyRefs(entries.get(d), bodyRefs.get(d), remaps);
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		ByteArrayOutputStream globalPayload = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(globalPayload, globals.size() - unnamed.cardinality());
		for (int g : inverse(globalRemap, importedGlobals)) {
			WasmSections.GlobalEntry e = globals.get(g);
			List<Ref> refs = new ArrayList<>(e.refs().size());
			for (Ref r : e.refs()) {
				refs.add(new Ref(r.start() - e.start(), r.end() - e.start(), r.index(), r.kind()));
			}
			WasmSections.writeRaw(globalPayload,
					applyRefs(WasmSections.slice(globalBytes, e.start(), e.end()), refs, remaps));
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			switch (s.id()) {
				case SEC_TYPE -> rebuilt.add(new Section(SEC_TYPE, typeSection(s.payload(), named, remaps)));
				case SEC_IMPORT -> rebuilt.add(new Section(SEC_IMPORT, importSection(imports, remaps)));
				case SEC_TAG -> rebuilt.add(new Section(SEC_TAG, applyRefs(s.payload(), tagRefs, remaps)));
				case SEC_FUNCTION -> rebuilt.add(new Section(SEC_FUNCTION, functions.toByteArray()));
				case SEC_CODE -> rebuilt.add(new Section(SEC_CODE, code.toByteArray()));
				case SEC_GLOBAL -> rebuilt.add(new Section(SEC_GLOBAL, globalPayload.toByteArray()));
				case SEC_EXPORT -> rebuilt.add(new Section(SEC_EXPORT,
						WasmSections.rebuildExportSection(s.payload(), funcRemap, globalRemap, Set.of())));
				case SEC_START ->
					rebuilt.add(new Section(SEC_START, WasmSections.rebuildStartSection(s.payload(), funcRemap)));
				case SEC_ELEMENT -> rebuilt.add(new Section(SEC_ELEMENT, WasmSections.elementPayload(renamed)));
				default -> rebuilt.add(s);
			}
		}
		return new Reordered(WasmSections.assemble(rebuilt), identity(funcRemap) ? null : funcRemap);
	}

	// The segments, a function declared once: not where a slot names it too, which
	// declares it as well.
	private static List<ElementSegment> declaredOnce(List<ElementSegment> elements) {
		BitSet named = new BitSet();
		for (ElementSegment segment : elements) {
			if (!segment.declares()) {
				Arrays.stream(segment.funcs()).forEach(named::set);
			}
		}
		List<ElementSegment> once = new ArrayList<>(elements.size());
		for (ElementSegment segment : elements) {
			once.add(!segment.declares() ? segment
					: new ElementSegment(segment.offset(), Arrays.stream(segment.funcs()).filter(f -> {
						boolean first = !named.get(f);
						named.set(f);
						return first;
					}).toArray()));
		}
		return once;
	}

	private static void count(List<Ref> refs, long[] funcUses, long[] globalUses) {
		for (Ref r : refs) {
			if (r.kind() == RefKind.FUNC) {
				funcUses[r.index()]++;
			}
			else if (r.kind() == RefKind.GLOBAL) {
				globalUses[r.index()]++;
			}
		}
	}

	// Old index to new: the imported ones in place; of the defined ones, the most used
	// take
	// the indices of each LEB128 length while they last -- one byte below 128, two below
	// 16,384 -- and the ones of one length keep the order they had, so most bodies stay
	// beside the ones a compressor found them beside.
	private static int[] tiered(int imported, long[] uses) {
		int defined = uses.length - imported;
		Integer[] byUse = new Integer[defined];
		for (int d = 0; d < defined; d++) {
			byUse[d] = d;
		}
		Arrays.sort(byUse, (a, b) -> Long.compare(uses[imported + b], uses[imported + a]));
		int[] length = new int[defined];
		for (int rank = 0; rank < defined; rank++) {
			length[byUse[rank]] = sizeU(imported + rank);
		}
		int[] remap = new int[uses.length];
		for (int i = 0; i < imported; i++) {
			remap[i] = i;
		}
		int next = imported;
		for (int size = 1; next < uses.length; size++) {
			for (int d = 0; d < defined; d++) {
				if (length[d] == size) {
					remap[imported + d] = next++;
				}
			}
		}
		return remap;
	}

	// Whether every global still follows the ones its initializer reads.
	private static boolean follows(int[] remap, int imported, List<List<Integer>> readers) {
		for (int d = 0; d < readers.size(); d++) {
			for (int reader : readers.get(d)) {
				if (remap[imported + reader] < remap[imported + d]) {
					return false;
				}
			}
		}
		return true;
	}

	// Old index to new: the imported ones in place, then the defined ones most used
	// first, ties in their order, each after the ones it reads (readers, pending).
	private static int[] order(int imported, long[] uses, @Nullable List<List<Integer>> readers,
			int @Nullable [] pending) {
		int[] remap = new int[uses.length];
		for (int i = 0; i < imported; i++) {
			remap[i] = i;
		}
		PriorityQueue<Integer> ready = new PriorityQueue<>((a, b) -> uses[imported + a] != uses[imported + b]
				? Long.compare(uses[imported + b], uses[imported + a]) : Integer.compare(a, b));
		int defined = uses.length - imported;
		for (int d = 0; d < defined; d++) {
			if (pending == null || pending[d] == 0) {
				ready.add(d);
			}
		}
		int next = imported;
		while (!ready.isEmpty()) {
			int d = ready.poll();
			remap[imported + d] = next++;
			if (readers != null && pending != null) {
				for (int reader : readers.get(d)) {
					if (--pending[reader] == 0) {
						ready.add(reader);
					}
				}
			}
		}
		if (next != uses.length) {
			// An initializer cycle cannot validate; leave the order as it is.
			for (int i = 0; i < uses.length; i++) {
				remap[i] = i;
			}
		}
		return remap;
	}

	private static boolean identity(int[] remap) {
		for (int i = 0; i < remap.length; i++) {
			if (remap[i] != i) {
				return false;
			}
		}
		return true;
	}

	// The defined entries that stay in their new order, as their old positions.
	private static int[] inverse(int[] remap, int imported) {
		int[] out = new int[(int) Arrays.stream(remap).filter(to -> to >= 0).count() - imported];
		for (int i = imported; i < remap.length; i++) {
			if (remap[i] >= 0) {
				out[remap[i] - imported] = i - imported;
			}
		}
		return out;
	}

	// The order without the ones that go, -1 each.
	private static int[] without(BitSet gone, int[] remap) {
		if (gone.isEmpty()) {
			return remap;
		}
		BitSet freed = new BitSet();
		gone.stream().forEach(i -> freed.set(remap[i]));
		return IntStream.range(0, remap.length)
			.map(i -> gone.get(i) ? -1 : remap[i] - freed.get(0, remap[i]).cardinality())
			.toArray();
	}

	// The order the uses ask for where it codes them in fewer bytes than the order there
	// is, which a global's initializers may hold it to.
	private static int[] cheaper(int[] remap, long[] uses) {
		long now = 0;
		long then = 0;
		for (int i = 0; i < uses.length; i++) {
			now += uses[i] * sizeU(i);
			then += uses[i] * sizeU(remap[i]);
		}
		if (then < now) {
			return remap;
		}
		int[] same = new int[uses.length];
		for (int i = 0; i < same.length; i++) {
			same[i] = i;
		}
		return same;
	}

	private static int sizeU(int value) {
		int size = 1;
		for (int v = value >>> 7; v != 0; v >>>= 7) {
			size++;
		}
		return size;
	}

	private static byte[] applyRefs(byte[] buf, List<Ref> refs, Remaps remaps) {
		if (refs.isEmpty()) {
			return buf;
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		int cursor = 0;
		for (Ref r : refs) {
			if (r.kind() == RefKind.DATA) {
				continue;
			}
			WasmSections.writeRaw(out, WasmSections.slice(buf, cursor, r.start()));
			switch (r.kind()) {
				case FUNC -> WasmSections.writeU(out, remaps.funcs()[r.index()]);
				case GLOBAL -> WasmSections.writeU(out, remaps.globals()[r.index()]);
				case TYPE_U -> WasmSections.writeU(out, remaps.types()[r.index()]);
				case TYPE_S -> WasmSections.writeS(out, remaps.types()[r.index()]);
				case DATA -> throw new IllegalStateException();
			}
			cursor = r.end();
		}
		WasmSections.writeRaw(out, WasmSections.slice(buf, cursor, buf.length));
		return out.toByteArray();
	}

	private record Remaps(int[] funcs, int[] globals, int[] types) {
	}

	// How often the module names each type: as an unsigned LEB128 (a function's type, a
	// call_indirect's, a struct.new's) and as a signed one (a heap type, a block type).
	private static final class Uses {

		final long[] unsigned;

		final long[] signed;

		Uses(int types) {
			this.unsigned = new long[types];
			this.signed = new long[types];
		}

		void count(List<Ref> refs) {
			for (Ref r : refs) {
				if (r.kind() == RefKind.TYPE_U) {
					this.unsigned[r.index()]++;
				}
				else if (r.kind() == RefKind.TYPE_S) {
					this.signed[r.index()]++;
				}
			}
		}

		boolean names(WasmSections.TypeEntry group) {
			for (int t = group.firstTypeIndex(); t < group.firstTypeIndex() + group.typeCount(); t++) {
				if (this.unsigned[t] + this.signed[t] > 0) {
					return true;
				}
			}
			return false;
		}

		long bytes(int type, int index) {
			return this.unsigned[type] * sizeU(index) + this.signed[type] * sizeS(index);
		}

	}

	// The groups the rest of the module names, and the ones those name, whose uses are
	// counted here: a group names itself and groups in front of it, so one pass from the
	// last finds them.
	private static List<WasmSections.TypeEntry> named(List<WasmSections.TypeEntry> entries, Uses uses) {
		BitSet named = new BitSet();
		for (int g = entries.size() - 1; g >= 0; g--) {
			if (uses.names(entries.get(g))) {
				named.set(g);
				uses.count(entries.get(g).refs());
			}
		}
		return named.stream().mapToObj(entries::get).toList();
	}

	// Old type index to new, -1 for one of no group here. A recursion group moves whole,
	// its members in their order,
	// and follows every group it names (validation reads a type's references against the
	// groups before its own). The groups take the indices by their uses per member, a
	// group named by a more used one taking that one's place in the queue; then, as for
	// functions, the groups that take indices of one length keep the order they had.
	private static int[] typeOrder(List<WasmSections.TypeEntry> entries, Uses uses) {
		int groups = entries.size();
		int types = uses.unsigned.length;
		int[] groupOf = new int[types];
		for (int g = 0; g < groups; g++) {
			WasmSections.TypeEntry e = entries.get(g);
			for (int k = 0; k < e.typeCount(); k++) {
				groupOf[e.firstTypeIndex() + k] = g;
			}
		}
		List<List<Integer>> namedBy = new ArrayList<>(groups);
		int[] pending = new int[groups];
		double[] priority = new double[groups];
		for (int g = 0; g < groups; g++) {
			namedBy.add(new ArrayList<>(0));
			WasmSections.TypeEntry e = entries.get(g);
			long n = 0;
			for (int k = 0; k < e.typeCount(); k++) {
				n += uses.unsigned[e.firstTypeIndex() + k] + uses.signed[e.firstTypeIndex() + k];
			}
			priority[g] = (double) n / e.typeCount();
		}
		for (int g = 0; g < groups; g++) {
			BitSet named = new BitSet();
			for (Ref r : entries.get(g).refs()) {
				int h = groupOf[r.index()];
				if (h != g && !named.get(h)) {
					named.set(h);
					namedBy.get(h).add(g);
					pending[g]++;
				}
			}
		}
		// A group a later one names is named only by later groups: one pass from the
		// last gives each the most its namers ask.
		for (int g = groups - 1; g >= 0; g--) {
			for (int namer : namedBy.get(g)) {
				priority[g] = Math.max(priority[g], priority[namer]);
			}
		}
		PriorityQueue<Integer> ready = new PriorityQueue<>((a, b) -> priority[a] != priority[b]
				? Double.compare(priority[b], priority[a]) : Integer.compare(a, b));
		for (int g = 0; g < groups; g++) {
			if (pending[g] == 0) {
				ready.add(g);
			}
		}
		int[] byUse = new int[groups];
		int placed = 0;
		while (!ready.isEmpty()) {
			int g = ready.poll();
			byUse[placed++] = g;
			for (int namer : namedBy.get(g)) {
				if (--pending[namer] == 0) {
					ready.add(namer);
				}
			}
		}
		int[] same = remapOf(IntStream.range(0, groups).toArray(), entries, types);
		if (placed != groups) {
			return same; // a cycle between groups cannot validate
		}
		// The tier each group's first index falls in: the signed and the unsigned
		// LEB128 lengths change at 64, 128, 8,192 and 16,384.
		int[] tier = new int[groups];
		int next = 0;
		for (int g : byUse) {
			tier[g] = next < 64 ? 0 : next < 128 ? 1 : next < 8192 ? 2 : next < 16384 ? 3 : 4;
			next += entries.get(g).typeCount();
		}
		Integer[] tiered = new Integer[groups];
		for (int g = 0; g < groups; g++) {
			tiered[g] = g;
		}
		Arrays.sort(tiered, (a, b) -> tier[a] != tier[b] ? Integer.compare(tier[a], tier[b]) : a - b);
		int[] best = same;
		long bestBytes = typeBytes(same, uses);
		for (int[] order : List.of(remapOf(Arrays.stream(tiered).mapToInt(Integer::intValue).toArray(), entries, types),
				remapOf(byUse, entries, types))) {
			long bytes = typeBytes(order, uses);
			if (bytes < bestBytes) {
				best = order;
				bestBytes = bytes;
			}
		}
		return best;
	}

	// The type remap of the groups in this order.
	private static int[] remapOf(int[] order, List<WasmSections.TypeEntry> entries, int types) {
		int[] remap = new int[types];
		Arrays.fill(remap, -1);
		int next = 0;
		for (int g : order) {
			WasmSections.TypeEntry e = entries.get(g);
			for (int k = 0; k < e.typeCount(); k++) {
				remap[e.firstTypeIndex() + k] = next++;
			}
		}
		return remap;
	}

	private static long typeBytes(int[] remap, Uses uses) {
		long bytes = 0;
		for (int t = 0; t < remap.length; t++) {
			bytes += uses.bytes(t, remap[t]);
		}
		return bytes;
	}

	// The type section with its groups in their new order, each one's references
	// renumbered.
	private static byte[] typeSection(byte[] payload, List<WasmSections.TypeEntry> entries, Remaps remaps) {
		int[] firstOf = new int[entries.size()];
		for (int g = 0; g < entries.size(); g++) {
			firstOf[g] = remaps.types()[entries.get(g).firstTypeIndex()];
		}
		Integer[] order = new Integer[entries.size()];
		for (int g = 0; g < order.length; g++) {
			order[g] = g;
		}
		Arrays.sort(order, (a, b) -> Integer.compare(firstOf[a], firstOf[b]));
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(out, entries.size());
		for (int g : order) {
			WasmSections.TypeEntry e = entries.get(g);
			List<Ref> refs = new ArrayList<>(e.refs().size());
			for (Ref r : e.refs()) {
				refs.add(new Ref(r.start() - e.start(), r.end() - e.start(), r.index(), r.kind()));
			}
			WasmSections.writeRaw(out, applyRefs(WasmSections.slice(payload, e.start(), e.end()), refs, remaps));
		}
		return out.toByteArray();
	}

	private static byte[] importSection(List<WasmSections.ImportEntry> imports, Remaps remaps) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(out, imports.size());
		for (WasmSections.ImportEntry e : imports) {
			WasmSections.writeRaw(out, applyRefs(e.raw(), e.refs(), remaps));
		}
		return out.toByteArray();
	}

	private static int sizeS(int value) {
		int size = 1;
		for (int v = value; v >= 64; v >>= 7) {
			size++;
		}
		return size;
	}

}
