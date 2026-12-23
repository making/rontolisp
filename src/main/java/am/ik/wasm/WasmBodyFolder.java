package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

import org.jspecify.annotations.Nullable;

/**
 * Language-independent duplicate-body folder for a core WebAssembly module: when two or
 * more defined functions declare the same type index and carry byte-for-byte identical
 * code entries, all but the first are dropped and every reference to a dropped one is
 * redirected to the survivor. Runs as the tail of {@link WasmTreeShaker#shakeWithRemap},
 * so every artifact the tree shaker touches gets it and the composed renumbering still
 * describes the emitted module.
 * <p>
 * Folding shares CODE, never identity. A dropped function's index disappears, but nothing
 * in the module shapes this pass accepts can observe a function's identity through its
 * code index: the only function references are {@code call} / {@code ref.func} immediates
 * (redirecting a call to an identical body is behavior-preserving by construction, and
 * nothing can compare {@code funcref} values), and a first-class function value is a
 * struct whose dispatch id is plain {@code i32} DATA -- two definitions that fold keep
 * distinct ids and distinct structs, their dispatch arms just {@code call} the same body.
 * Exports and the start section are redirected the same way; two exports aliasing one
 * function index are valid, and a component wrapper reaches core functions by export name
 * only.
 * <p>
 * The pass iterates to a fixpoint: redirecting calls can make two caller bodies that
 * differed only in their (now folded) targets identical in turn. Each pass strictly
 * reduces the defined-function count, so termination is structural. Two declared types
 * fold only when they are CANONICALLY the same under wasm-GC type canonicalization -- the
 * same index, or the same position in byte-identical {@code rec}-group entries neither of
 * which references its own members (byte-identical entries reference identical EXTERNAL
 * indices, so their closures are equal; an internal reference resolves relative to its
 * own group, where byte equality proves nothing) -- which keeps every redirected
 * {@code call} typed exactly as before. The distinction matters on a backend that
 * declares one type entry per function ({@code --no-gc}), where duplicate signatures are
 * duplicate entries.
 */
final class WasmBodyFolder {

	private WasmBodyFolder() {
	}

	// Section ids (subset this pass rewrites; everything else is copied through).
	private static final int SEC_CUSTOM = 0;

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_TABLE = 4;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_START = 8;

	private static final int SEC_ELEMENT = 9;

	private static final int SEC_CODE = 10;

	/**
	 * The fold's outcome: the folded module and its old-to-new function index mapping.
	 */
	record Fold(byte[] module, int[] remap) {
	}

	/**
	 * Folds duplicate bodies to a fixpoint, composing the passes' renumberings so the
	 * result maps the INPUT module's function indices to the folded one's (a folded
	 * function maps to its survivor's index, never to -1).
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the folded module with its renumbering, or {@code null} when the module
	 * holds no two functions to fold
	 */
	static @Nullable Fold fold(byte[] module) {
		int @Nullable [] folded = null; // input-module index -> folded-module index
		while (true) {
			@Nullable Pass pass = foldOnce(module);
			if (pass == null) {
				break;
			}
			module = pass.module();
			folded = folded == null ? pass.remap() : compose(folded, pass.remap());
		}
		return folded == null ? null : new Fold(module, folded);
	}

	/**
	 * Names the first of the functions {@link #fold} would make one in every call of one
	 * of them, for the passes in front of the shake that tell functions by what they
	 * call. The others stay as they are, for the shake to drop where nothing else names
	 * them.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param reachable the bodies the shake may keep, one flag per code entry: no call
	 * becomes one of another
	 * @param kept the functions something names by index: their calls stay theirs, and no
	 * other call becomes one
	 * @return the module with those calls; the input itself where none differs
	 */
	static byte[] redirectCalls(byte[] module, boolean[] reachable, IntPredicate kept) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		WasmSections.@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (codeSec == null || WasmSections.find(sections, SEC_TABLE) != null) {
			return module;
		}
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		int imported = WasmSections.importedFunctionCount(module);
		int[] first = firstOf(module, imported + entries.size(),
				f -> !kept.test(f) && (f < imported || reachable[f - imported]));
		boolean changed = false;
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream(codeSec.payload().length);
		WasmSections.writeU(code, entries.size());
		for (byte[] entry : entries) {
			List<WasmSections.Ref> calls = new ArrayList<>();
			for (WasmSections.Ref r : WasmSections.scanBody(entry)) {
				if (r.kind() == WasmSections.RefKind.FUNC && first[r.index()] != r.index() && !kept.test(r.index())
						&& isCall(entry, r)) {
					calls.add(r);
				}
			}
			byte[] redirected = calls.isEmpty() ? entry : redirectFuncRefs(entry, calls, first);
			changed |= redirected != entry;
			WasmSections.writeU(code, redirected.length);
			WasmSections.writeRaw(code, redirected);
		}
		if (!changed) {
			return module;
		}
		List<WasmSections.Section> rebuilt = new ArrayList<>(sections.size());
		for (WasmSections.Section s : sections) {
			rebuilt.add(s.id() == SEC_CODE ? new WasmSections.Section(SEC_CODE, code.toByteArray()) : s);
		}
		return WasmSections.assemble(rebuilt);
	}

	/**
	 * Each function's first: of the functions {@link #fold} makes one with it, the first
	 * the predicate takes, itself when it takes none.
	 * @param module a core WASM module
	 * @param total the functions it has, imported ones included
	 * @param taken the functions that may stand for others, by index
	 * @return the functions, by index
	 */
	private static int[] firstOf(byte[] module, int total, IntPredicate taken) {
		int[] first = new int[total];
		for (int f = 0; f < total; f++) {
			first[f] = f;
		}
		@Nullable Fold fold = fold(module);
		if (fold == null) {
			return first;
		}
		int[] remap = fold.remap();
		Map<Integer, Integer> stands = new HashMap<>();
		for (int f = 0; f < total; f++) {
			if (taken.test(f)) {
				stands.putIfAbsent(remap[f], f);
			}
		}
		for (int f = 0; f < total; f++) {
			first[f] = stands.getOrDefault(remap[f], f);
		}
		return first;
	}

	private static boolean isCall(byte[] entry, WasmSections.Ref r) {
		int op = entry[r.start() - 1] & 0xff;
		return op == Instruction.CALL || op == Instruction.RETURN_CALL;
	}

	private static int[] compose(int[] first, int[] second) {
		int[] composed = new int[first.length];
		for (int i = 0; i < first.length; i++) {
			composed[i] = second[first[i]];
		}
		return composed;
	}

	/** One fold pass: the rewritten module and its old-to-new function index mapping. */
	private record Pass(byte[] module, int[] remap) {
	}

	// Performs one fold pass, or returns null when no two defined functions share a
	// canonically-equal declared type and identical code bytes.
	private static @Nullable Pass foldOnce(byte[] module) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		WasmSections.@Nullable Section typeSec = null;
		WasmSections.@Nullable Section functionSec = null;
		WasmSections.@Nullable Section codeSec = null;
		WasmSections.@Nullable Section elementSec = null;
		for (WasmSections.Section s : sections) {
			// A table holds function references this pass does not rewrite; a
			// declarative element segment is rewritten with the functions it names.
			if (s.id() == SEC_TABLE) {
				throw new IllegalStateException("WasmBodyFolder: unhandled section id " + s.id());
			}
			if (s.id() == SEC_TYPE) {
				typeSec = s;
			}
			else if (s.id() == SEC_FUNCTION) {
				functionSec = s;
			}
			else if (s.id() == SEC_CODE) {
				codeSec = s;
			}
			else if (s.id() == SEC_ELEMENT) {
				elementSec = s;
			}
		}
		if (typeSec == null || functionSec == null || codeSec == null) {
			return null;
		}
		int numImports = WasmSections.importedFunctionCount(module);
		int[] defTypeIdx = WasmSections.parseFunctionSection(functionSec.payload());
		List<byte[]> codeEntries = WasmSections.parseCodeEntries(codeSec.payload());
		String[] typeKeys = typeEquivalenceKeys(typeSec.payload());
		int numDefined = codeEntries.size();
		// survivor[i] = the first defined function with i's declared type and body.
		Map<BodyKey, Integer> firstOf = new HashMap<>();
		int[] survivor = new int[numDefined];
		boolean any = false;
		for (int i = 0; i < numDefined; i++) {
			@Nullable Integer first = firstOf.putIfAbsent(new BodyKey(typeKeys[defTypeIdx[i]], codeEntries.get(i)), i);
			survivor[i] = first == null ? i : first;
			any |= first != null;
		}
		if (!any) {
			return null;
		}
		int totalFuncs = numImports + numDefined;
		int[] remap = new int[totalFuncs];
		for (int i = 0; i < numImports; i++) {
			remap[i] = i;
		}
		int next = numImports;
		for (int i = 0; i < numDefined; i++) {
			if (survivor[i] == i) {
				remap[numImports + i] = next++;
			}
		}
		for (int i = 0; i < numDefined; i++) {
			if (survivor[i] != i) {
				remap[numImports + i] = remap[numImports + survivor[i]];
			}
		}
		int[] declaredFuncs = elementSec == null ? new int[0]
				: WasmSections.scanDeclarativeElementSection(elementSec.payload());
		List<WasmSections.Section> rebuilt = new ArrayList<>(sections.size());
		for (WasmSections.Section s : sections) {
			switch (s.id()) {
				case SEC_FUNCTION ->
					rebuilt.add(new WasmSections.Section(SEC_FUNCTION, rebuildFunctionSection(defTypeIdx, survivor)));
				case SEC_CODE ->
					rebuilt.add(new WasmSections.Section(SEC_CODE, rebuildCodeSection(codeEntries, survivor, remap)));
				case SEC_EXPORT -> rebuilt
					.add(new WasmSections.Section(SEC_EXPORT, WasmSections.rebuildExportSection(s.payload(), remap)));
				case SEC_START -> rebuilt
					.add(new WasmSections.Section(SEC_START, WasmSections.rebuildStartSection(s.payload(), remap)));
				case SEC_ELEMENT -> rebuilt.add(new WasmSections.Section(SEC_ELEMENT,
						WasmSections.rebuildDeclarativeElementSection(declaredFuncs, remap)));
				case SEC_GLOBAL -> rebuilt.add(new WasmSections.Section(SEC_GLOBAL,
						redirectFuncRefs(s.payload(), WasmSections.scanGlobalSection(s.payload()), remap)));
				case SEC_CUSTOM -> {
					// A `name` section maps function indices to names, and this pass has
					// just renumbered them (same rationale as the tree shaker's drop).
					if (!"name".equals(WasmSections.customSectionName(s.payload()))) {
						rebuilt.add(s);
					}
				}
				default -> rebuilt.add(s);
			}
		}
		return new Pass(WasmSections.assemble(rebuilt), remap);
	}

	private static byte[] rebuildFunctionSection(int[] defTypeIdx, int[] survivor) {
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		int count = 0;
		for (int i = 0; i < defTypeIdx.length; i++) {
			if (survivor[i] == i) {
				count++;
			}
		}
		WasmSections.writeU(body, count);
		for (int i = 0; i < defTypeIdx.length; i++) {
			if (survivor[i] == i) {
				WasmSections.writeU(body, defTypeIdx[i]);
			}
		}
		return body.toByteArray();
	}

	private static byte[] rebuildCodeSection(List<byte[]> codeEntries, int[] survivor, int[] remap) {
		List<byte[]> kept = new ArrayList<>();
		for (int i = 0; i < codeEntries.size(); i++) {
			if (survivor[i] != i) {
				continue;
			}
			byte[] entry = codeEntries.get(i);
			kept.add(redirectFuncRefs(entry, WasmSections.scanBody(entry), remap));
		}
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(body, kept.size());
		for (byte[] entry : kept) {
			WasmSections.writeU(body, entry.length);
			WasmSections.writeRaw(body, entry);
		}
		return body.toByteArray();
	}

	// Splices only the FUNCTION references; type immediates keep their bytes verbatim
	// (folding drops no type, so there is nothing to renumber there).
	private static byte[] redirectFuncRefs(byte[] buf, List<WasmSections.Ref> refs, int[] remap) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		int cursor = 0;
		for (WasmSections.Ref r : refs) {
			if (r.kind() != WasmSections.RefKind.FUNC) {
				continue;
			}
			WasmSections.writeRaw(out, WasmSections.slice(buf, cursor, r.start()));
			WasmSections.writeU(out, remap[r.index()]);
			cursor = r.end();
		}
		if (cursor == 0) {
			return buf;
		}
		WasmSections.writeRaw(out, WasmSections.slice(buf, cursor, buf.length));
		return out.toByteArray();
	}

	/**
	 * One canonical-identity key per type index. Same key means the two indices expand to
	 * the same canonical type, so a {@code call} validated against one is validated
	 * identically against the other: a {@code rec}-group entry that never references its
	 * own members is keyed by its raw bytes and the member's position (byte-identical
	 * entries name identical external indices, so equal bytes close over equal types),
	 * while a self-referential group is keyed by its own first index -- within it, byte
	 * equality cannot prove canonical equality, so only the index itself matches.
	 */
	static String[] typeEquivalenceKeys(byte[] payload) {
		List<WasmSections.TypeEntry> entries = WasmSections.parseTypeSection(payload);
		int totalTypes = 0;
		for (WasmSections.TypeEntry e : entries) {
			totalTypes += e.typeCount();
		}
		String[] keys = new String[totalTypes];
		for (WasmSections.TypeEntry e : entries) {
			boolean selfReferential = false;
			for (WasmSections.Ref r : e.refs()) {
				if (r.index() >= e.firstTypeIndex() && r.index() < e.firstTypeIndex() + e.typeCount()) {
					selfReferential = true;
					break;
				}
			}
			String group = selfReferential ? "@" + e.firstTypeIndex()
					: HexFormat.of().formatHex(payload, e.start(), e.end());
			for (int k = 0; k < e.typeCount(); k++) {
				keys[e.firstTypeIndex() + k] = group + "#" + k;
			}
		}
		return keys;
	}

	// Equality = the declared type's canonical-identity key plus the raw code-entry bytes
	// (locals and instruction stream).
	private record BodyKey(String typeKey, byte[] body) {

		@Override
		public boolean equals(Object other) {
			return other instanceof BodyKey k && k.typeKey.equals(this.typeKey) && Arrays.equals(k.body, this.body);
		}

		@Override
		public int hashCode() {
			return 31 * this.typeKey.hashCode() + Arrays.hashCode(this.body);
		}

	}

}
