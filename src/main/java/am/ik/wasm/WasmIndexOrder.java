package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.PriorityQueue;
import java.util.Set;

import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * Renumbers the defined functions and the defined globals by how often the module names
 * them: an index is an unsigned LEB128 wherever it is named, one byte below 128 and two
 * below 16,384, so the callees a module calls most take the short ones. The ones that
 * take indices of one length keep the order they had among themselves: a body moved away
 * from the bodies it resembles costs the compressor the repetition it found there, so
 * only what changes length moves. Imports keep their indices (they come first in their
 * index space); a global whose initializer reads another defined global still follows it.
 * A permutation: the bodies, initializers, exports and the start function are rewritten,
 * nothing is dropped. The last step over a finished module, beside
 * {@link WasmLocalOrder}'s renumbering of each function's locals.
 */
public final class WasmIndexOrder {

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_TABLE = 4;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_START = 8;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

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
	 * Renumbers the module's defined functions and globals.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the renumbered module; the input itself when nothing moves or the module
	 * holds a table or an element section, whose function indices this pass does not read
	 */
	public static Reordered reorder(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		for (Section s : sections) {
			if (s.id() == SEC_TABLE) {
				return new Reordered(module, null);
			}
		}
		@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		@Nullable Section globalSec = WasmSections.find(sections, SEC_GLOBAL);
		@Nullable Section importSec = WasmSections.find(sections, SEC_IMPORT);
		@Nullable Section exportSec = WasmSections.find(sections, SEC_EXPORT);
		@Nullable Section startSec = WasmSections.find(sections, SEC_START);
		int importedFuncs = 0;
		int importedGlobals = 0;
		if (importSec != null) {
			for (WasmSections.ImportEntry e : WasmSections.parseImports(importSec.payload())) {
				if (e.kind() == WasmSections.KIND_FUNC) {
					importedFuncs++;
				}
				else if (e.kind() == WasmSections.KIND_GLOBAL) {
					importedGlobals++;
				}
			}
		}
		int[] defTypes = functionSec == null ? new int[0] : WasmSections.parseFunctionSection(functionSec.payload());
		List<byte[]> entries = codeSec == null ? List.of() : WasmSections.parseCodeEntries(codeSec.payload());
		byte[] globalBytes = globalSec == null ? new byte[0] : globalSec.payload();
		List<WasmSections.GlobalEntry> globals = globalSec == null ? List.of()
				: WasmSections.scanGlobalEntries(globalBytes);
		int totalFuncs = importedFuncs + entries.size();
		int totalGlobals = importedGlobals + globals.size();
		long[] funcUses = new long[totalFuncs];
		long[] globalUses = new long[totalGlobals];
		List<List<Ref>> bodyRefs = new ArrayList<>(entries.size());
		for (byte[] entry : entries) {
			List<Ref> refs = WasmSections.scanFinishedBody(entry);
			bodyRefs.add(refs);
			count(refs, funcUses, globalUses);
		}
		// A global's initializer may read only a global before it.
		List<List<Integer>> readers = new ArrayList<>(globals.size());
		int[] pending = new int[globals.size()];
		for (int g = 0; g < globals.size(); g++) {
			readers.add(new ArrayList<>(0));
		}
		for (int g = 0; g < globals.size(); g++) {
			count(globals.get(g).refs(), funcUses, globalUses);
			for (Ref r : globals.get(g).refs()) {
				if (r.kind() == RefKind.GLOBAL && r.index() >= importedGlobals) {
					readers.get(r.index() - importedGlobals).add(g);
					pending[g]++;
				}
			}
		}
		int[] funcRemap = cheaper(tiered(importedFuncs, funcUses), funcUses);
		int[] globalTiers = tiered(importedGlobals, globalUses);
		int[] globalRemap = cheaper(follows(globalTiers, importedGlobals, readers) ? globalTiers
				: order(importedGlobals, globalUses, readers, pending), globalUses);
		if (identity(funcRemap) && identity(globalRemap)) {
			return new Reordered(module, null);
		}
		@Nullable Section elementSec = WasmSections.find(sections, SEC_ELEMENT);
		int[] declaredFuncs = elementSec == null ? new int[0]
				: WasmSections.scanDeclarativeElementSection(elementSec.payload());
		int[] defOf = inverse(funcRemap, importedFuncs);
		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, entries.size());
		WasmSections.writeU(code, entries.size());
		for (int d : defOf) {
			WasmSections.writeU(functions, defTypes[d]);
			byte[] entry = applyRefs(entries.get(d), bodyRefs.get(d), funcRemap, globalRemap);
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		ByteArrayOutputStream globalPayload = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(globalPayload, globals.size());
		for (int g : inverse(globalRemap, importedGlobals)) {
			WasmSections.GlobalEntry e = globals.get(g);
			List<Ref> refs = new ArrayList<>(e.refs().size());
			for (Ref r : e.refs()) {
				refs.add(new Ref(r.start() - e.start(), r.end() - e.start(), r.index(), r.kind()));
			}
			WasmSections.writeRaw(globalPayload,
					applyRefs(WasmSections.slice(globalBytes, e.start(), e.end()), refs, funcRemap, globalRemap));
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			switch (s.id()) {
				case SEC_FUNCTION -> rebuilt.add(new Section(SEC_FUNCTION, functions.toByteArray()));
				case SEC_CODE -> rebuilt.add(new Section(SEC_CODE, code.toByteArray()));
				case SEC_GLOBAL -> rebuilt.add(new Section(SEC_GLOBAL, globalPayload.toByteArray()));
				case SEC_EXPORT -> rebuilt.add(new Section(SEC_EXPORT,
						WasmSections.rebuildExportSection(s.payload(), funcRemap, globalRemap, Set.of())));
				case SEC_START ->
					rebuilt.add(new Section(SEC_START, WasmSections.rebuildStartSection(s.payload(), funcRemap)));
				case SEC_ELEMENT -> rebuilt.add(new Section(SEC_ELEMENT,
						WasmSections.rebuildDeclarativeElementSection(declaredFuncs, funcRemap)));
				default -> rebuilt.add(s);
			}
		}
		return new Reordered(WasmSections.assemble(rebuilt), identity(funcRemap) ? null : funcRemap);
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
		java.util.Arrays.sort(byUse, (a, b) -> Long.compare(uses[imported + b], uses[imported + a]));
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

	// The defined entries in their new order, as their old positions.
	private static int[] inverse(int[] remap, int imported) {
		int[] out = new int[remap.length - imported];
		for (int i = imported; i < remap.length; i++) {
			out[remap[i] - imported] = i - imported;
		}
		return out;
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

	private static byte[] applyRefs(byte[] buf, List<Ref> refs, int[] funcRemap, int[] globalRemap) {
		if (refs.isEmpty()) {
			return buf;
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		int cursor = 0;
		for (Ref r : refs) {
			if (r.kind() != RefKind.FUNC && r.kind() != RefKind.GLOBAL) {
				continue;
			}
			WasmSections.writeRaw(out, WasmSections.slice(buf, cursor, r.start()));
			WasmSections.writeU(out, (r.kind() == RefKind.FUNC ? funcRemap : globalRemap)[r.index()]);
			cursor = r.end();
		}
		WasmSections.writeRaw(out, WasmSections.slice(buf, cursor, buf.length));
		return out.toByteArray();
	}

}
