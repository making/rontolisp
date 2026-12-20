package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.GlobalEntry;
import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A boxed fixnum constant the module builds over and over -- {@code i32.const K;
 * ref.i31}, adjacent in one body -- is built once: an immutable {@code (ref i31)} global
 * of the module initialized with the same two instructions, and every pair a
 * {@code global.get} of it. A {@code ref.i31} has no identity ({@code ref.eq} compares
 * the value it holds), so sharing one box per constant changes nothing a program sees;
 * the pass runs at every optimizing level, over the shaken module, in front of
 * {@link WasmIndexOrder} whose renumbering gives the most-used constants a one-byte
 * index. Measured on the Spring Workers: {@code .kb/optimize-dead-code-elimination.md},
 * "A boxed constant once".
 */
public final class WasmI31Constants {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_CODE = 10;

	// The global entry's bytes around the constant's signed LEB: valtype (ref i31) =
	// 0x64 0x6c, immutable, the initializer's i32.const opcode and ref.i31 and end.
	private static final int GLOBAL_ENTRY_OVERHEAD = 2 + 1 + 1 + 2 + 1;

	private WasmI31Constants() {
	}

	/**
	 * Hoists the boxed constants that pay for a global into immutable globals.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module with those boxes hoisted; the input itself when none pays
	 */
	public static byte[] hoist(byte[] module) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section importSec = WasmSections.find(sections, SEC_IMPORT);
		@Nullable Section globalSec = WasmSections.find(sections, SEC_GLOBAL);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (typeSec == null || codeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		@Nullable Section functionSec = WasmSections.find(sections, 3);
		int[] defTypes = functionSec == null ? new int[0] : WasmSections.parseFunctionSection(functionSec.payload());
		int importedFuncs = WasmSections.importedFunctionCount(module);
		int importedGlobals = 0;
		if (importSec != null) {
			for (WasmSections.ImportEntry e : WasmSections.parseImports(importSec.payload())) {
				if (e.kind() == WasmSections.KIND_GLOBAL) {
					importedGlobals++;
				}
			}
		}
		byte[] globalPayload = globalSec == null ? new byte[0] : globalSec.payload();
		List<GlobalEntry> globals = globalSec == null ? List.of() : WasmSections.scanGlobalEntries(globalPayload);
		int definedGlobals = globals.size();
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());

		// Every defined global's uses, read as WasmIndexOrder reads them: the bodies and
		// the initializers of the globals.
		int bodies = entries.size();
		int importedGlobalCount = importedGlobals;
		int definedGlobalCount = definedGlobals;
		long[] existingUses = new long[definedGlobals];
		Object[] scanned = new Object[bodies];
		WasmParallel.forEach(bodies, WasmParallel.threads(),
				d -> scanned[d] = WasmSections.scanFinishedBody(entries.get(d)));
		for (int d = 0; d < bodies; d++) {
			for (Ref r : refsOf(scanned[d])) {
				if (r.kind() == RefKind.GLOBAL && r.index() >= importedGlobalCount
						&& r.index() < importedGlobalCount + definedGlobalCount) {
					existingUses[r.index() - importedGlobalCount]++;
				}
			}
		}
		for (GlobalEntry g : globals) {
			for (Ref r : g.refs()) {
				if (r.kind() == RefKind.GLOBAL && r.index() >= importedGlobals
						&& r.index() < importedGlobals + definedGlobals) {
					existingUses[r.index() - importedGlobals]++;
				}
			}
		}

		// The adjacent i32.const K; ref.i31 pairs of every body the code model reads.
		// Each body is decoded and scanned on its own; the sites and the counts are
		// gathered in ordinal order.
		Object[] foundSites = new Object[bodies];
		Object[] foundCounts = new Object[bodies];
		WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
			byte[] entry = entries.get(d);
			if (!mayBox(entry)) {
				return;
			}
			List<Instr> code;
			try {
				code = WasmCodeModel.decode(entry, types).code();
			}
			catch (RuntimeException ex) {
				// An opcode outside the model's subset: the body keeps its boxes.
				return;
			}
			List<Site> found = new ArrayList<>();
			Map<Integer, Integer> local = new HashMap<>();
			for (int i = 1; i < code.size(); i++) {
				Instr in = code.get(i);
				Instr before = code.get(i - 1);
				if (in.op == Instruction.GC_PREFIX && in.sub == Instruction.I31_REF_NEW
						&& before.op == Instruction.I32_CONST && before.end == in.start) {
					if (i + 1 < code.size() && boxesCallArgument(code.get(i + 1), defTypes, importedFuncs, types)) {
						// Left to WasmI31Arguments, which unboxes the call's argument.
						continue;
					}
					int k = (int) before.a;
					found.add(new Site(before.start, in.end, k));
					local.merge(k, 1, Integer::sum);
				}
			}
			foundSites[d] = found;
			foundCounts[d] = local;
		});
		List<@Nullable List<Site>> sites = new ArrayList<>(bodies);
		Map<Integer, Integer> counts = new HashMap<>();
		for (int d = 0; d < bodies; d++) {
			@Nullable List<Site> found = foundSites[d] instanceof List ? sitesOf(foundSites[d]) : null;
			sites.add(found == null || found.isEmpty() ? null : found);
			if (foundCounts[d] instanceof Map) {
				for (Map.Entry<Integer, Integer> e : countsOf(foundCounts[d]).entrySet()) {
					counts.merge(e.getKey(), e.getValue(), Integer::sum);
				}
			}
		}
		if (counts.isEmpty()) {
			return module;
		}

		// The constants worth a global, most used first, dropping each that stops paying
		// once its index and the globals it displaces are counted.
		List<Integer> order = new ArrayList<>(counts.keySet());
		order.sort(Comparator.<Integer>comparingInt(k -> -counts.getOrDefault(k, 0)).thenComparingInt(k -> k));
		List<Integer> chosen = new ArrayList<>(order);
		while (true) {
			int[] remap = pickRemap(allUses(existingUses, chosen, counts), importedGlobals);
			List<Integer> next = new ArrayList<>();
			for (int pos = 0; pos < chosen.size(); pos++) {
				int k = chosen.get(pos);
				int index = remap[definedGlobals + pos];
				long uses = counts.getOrDefault(k, 0);
				long profit = uses * (signedLeb(k) + 2L - sizeU(index)) - (signedLeb(k) + GLOBAL_ENTRY_OVERHEAD);
				if (profit > 0) {
					next.add(k);
				}
			}
			if (next.size() == chosen.size()) {
				break;
			}
			chosen = next;
			if (chosen.isEmpty()) {
				return module;
			}
		}
		// The exact estimate against the module as WasmIndexOrder would settle it
		// without the globals: the sites, the existing globals' operands, the new
		// entries, and the global section's size field.
		int[] remap = pickRemap(allUses(existingUses, chosen, counts), importedGlobals);
		long sitesOld = 0;
		long sitesNew = 0;
		long added = 0;
		for (int pos = 0; pos < chosen.size(); pos++) {
			int k = chosen.get(pos);
			long uses = counts.getOrDefault(k, 0);
			sitesOld += uses * (signedLeb(k) + 3L);
			sitesNew += uses * (1 + sizeU(remap[definedGlobals + pos]));
			added += signedLeb(k) + GLOBAL_ENTRY_OVERHEAD;
		}
		long existingNew = operandCost(existingUses, remap);
		long existingBase = operandCost(existingUses, pickRemap(existingUses, importedGlobals));
		long sectionDelta = globalSec == null ? 1 + sizeU(1 + (int) added) + 1
				: sizeU(globalPayload.length + (int) added) - sizeU(globalPayload.length);
		long delta = (existingNew - existingBase) + (sitesNew - sitesOld) + added + sectionDelta;
		if (delta >= 0) {
			return module;
		}

		Map<Integer, Integer> globalOf = new HashMap<>();
		ByteArrayOutputStream newGlobals = new UnsynchronizedByteArrayOutputStream();
		for (int pos = 0; pos < chosen.size(); pos++) {
			int k = chosen.get(pos);
			globalOf.put(k, importedGlobals + definedGlobals + pos);
			newGlobals.write(0x64);
			newGlobals.write(0x6C);
			newGlobals.write(0x00);
			newGlobals.write(Instruction.I32_CONST);
			WasmSections.writeS(newGlobals, k);
			newGlobals.write(Instruction.GC_PREFIX);
			newGlobals.write(Instruction.I31_REF_NEW);
			newGlobals.write(Instruction.END);
		}
		byte[] newGlobalPayload;
		if (globalSec == null) {
			ByteArrayOutputStream payload = new UnsynchronizedByteArrayOutputStream();
			WasmSections.writeU(payload, chosen.size());
			WasmSections.writeRaw(payload, newGlobals.toByteArray());
			newGlobalPayload = payload.toByteArray();
		}
		else {
			ByteArrayOutputStream payload = new UnsynchronizedByteArrayOutputStream();
			WasmSections.writeU(payload, definedGlobals + chosen.size());
			if (!globals.isEmpty()) {
				WasmSections.writeRaw(payload, WasmSections.slice(globalPayload, globals.get(0).start(),
						globals.get(definedGlobals - 1).end()));
			}
			WasmSections.writeRaw(payload, newGlobals.toByteArray());
			newGlobalPayload = payload.toByteArray();
		}
		Object[] done = new Object[bodies];
		WasmParallel.forEach(bodies, WasmParallel.threads(),
				d -> done[d] = rewrite(entries.get(d), sites.get(d), globalOf));
		ByteArrayOutputStream codes = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(codes, bodies);
		for (int d = 0; d < bodies; d++) {
			byte[] rewritten = (byte[]) done[d];
			WasmSections.writeU(codes, rewritten.length);
			WasmSections.writeRaw(codes, rewritten);
		}
		List<Section> rebuilt = new ArrayList<>(sections.size() + 1);
		boolean placed = false;
		for (Section s : sections) {
			if (!placed && globalSec == null && s.id() > SEC_GLOBAL) {
				rebuilt.add(new Section(SEC_GLOBAL, newGlobalPayload));
				placed = true;
			}
			if (s.id() == SEC_GLOBAL) {
				rebuilt.add(new Section(SEC_GLOBAL, newGlobalPayload));
			}
			else if (s.id() == SEC_CODE) {
				rebuilt.add(new Section(SEC_CODE, codes.toByteArray()));
			}
			else {
				rebuilt.add(s);
			}
		}
		if (!placed && globalSec == null) {
			rebuilt.add(new Section(SEC_GLOBAL, newGlobalPayload));
		}
		return WasmSections.assemble(rebuilt);
	}

	@SuppressWarnings("unchecked")
	private static List<Ref> refsOf(Object scanned) {
		return (List<Ref>) scanned;
	}

	@SuppressWarnings("unchecked")
	private static List<Site> sitesOf(Object found) {
		return (List<Site>) found;
	}

	@SuppressWarnings("unchecked")
	private static Map<Integer, Integer> countsOf(Object found) {
		return (Map<Integer, Integer>) found;
	}

	/**
	 * A boxed constant: where {@code i32.const K} starts, where {@code ref.i31} ends, and
	 * K.
	 */
	private record Site(int start, int end, int k) {
	}

	// The uses array WasmIndexOrder sees once the chosen constants are appended in
	// their order: the existing globals' uses, then each chosen constant's sites.
	private static long[] allUses(long[] existingUses, List<Integer> chosen, Map<Integer, Integer> counts) {
		long[] uses = Arrays.copyOf(existingUses, existingUses.length + chosen.size());
		for (int pos = 0; pos < chosen.size(); pos++) {
			Integer used = counts.get(chosen.get(pos));
			uses[existingUses.length + pos] = used == null ? 0 : used;
		}
		return uses;
	}

	// Where WasmIndexOrder's tiered renumbering puts each defined global, or the
	// identity order where that costs no more: tiers of equal index length, declaration
	// order kept inside a tier.
	private static int[] pickRemap(long[] uses, int importedGlobals) {
		int defined = uses.length;
		Integer[] byUse = new Integer[defined];
		for (int d = 0; d < defined; d++) {
			byUse[d] = d;
		}
		Arrays.sort(byUse, (a, b) -> Long.compare(uses[b], uses[a]));
		int[] length = new int[defined];
		for (int rank = 0; rank < defined; rank++) {
			length[byUse[rank]] = sizeU(importedGlobals + rank);
		}
		int[] tiered = new int[defined];
		int next = importedGlobals;
		for (int size = 1; next < importedGlobals + defined; size++) {
			for (int d = 0; d < defined; d++) {
				if (length[d] == size) {
					tiered[d] = next++;
				}
			}
		}
		int[] identity = new int[defined];
		for (int d = 0; d < defined; d++) {
			identity[d] = importedGlobals + d;
		}
		return operandCost(uses, tiered) < operandCost(uses, identity) ? tiered : identity;
	}

	private static long operandCost(long[] uses, int[] remap) {
		long total = 0;
		for (int d = 0; d < uses.length; d++) {
			total += uses[d] * sizeU(remap[d]);
		}
		return total;
	}

	private static int signedLeb(int value) {
		int size = 1;
		int v = value;
		while (true) {
			boolean sign = (v & 0x40) != 0;
			v >>= 7;
			if ((v == 0 && !sign) || (v == -1 && sign)) {
				return size;
			}
			size++;
		}
	}

	private static int sizeU(int value) {
		int size = 1;
		for (int v = value >>> 7; v != 0; v >>>= 7) {
			size++;
		}
		return size;
	}

	// Whether a box is the last argument of a call of a function that takes parameters:
	// WasmI31Arguments moves that box into its callee.
	private static boolean boxesCallArgument(Instr next, int[] defTypes, int importedFuncs, TypeSection types) {
		if (next.op != Instruction.CALL && next.op != Instruction.RETURN_CALL) {
			return false;
		}
		int callee = (int) next.a;
		if (callee < importedFuncs || callee - importedFuncs >= defTypes.length) {
			return false;
		}
		return !types.func(defTypes[callee - importedFuncs]).params().isEmpty();
	}

	// Whether an entry holds a ref.i31's two bytes at all: most do not, and are not
	// decoded.
	private static boolean mayBox(byte[] entry) {
		for (int i = 0; i + 1 < entry.length; i++) {
			if ((entry[i] & 0xFF) == Instruction.GC_PREFIX && entry[i + 1] == Instruction.I31_REF_NEW) {
				return true;
			}
		}
		return false;
	}

	// The entry with each pair of a chosen constant replaced by a global.get of it.
	private static byte[] rewrite(byte[] entry, @Nullable List<Site> found, Map<Integer, Integer> globalOf) {
		if (found == null) {
			return entry;
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length);
		int copied = 0;
		for (Site site : found) {
			Integer global = globalOf.get(site.k());
			if (global == null) {
				continue;
			}
			out.write(entry, copied, site.start() - copied);
			out.write(Instruction.GET_GLOBAL);
			WasmSections.writeU(out, global);
			copied = site.end();
		}
		out.write(entry, copied, entry.length - copied);
		return out.toByteArray();
	}

}
