package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A call between two stores of constants to one global -- {@code i32.const K;
 * global.set G; call F; i32.const C; global.set G} -- becomes a call of a function of
 * {@code F}'s own type doing all of it: the function stores {@code K}, passes its
 * parameters on, calls {@code F}, stores {@code C} and answers what {@code F} answers. A
 * call after the first store alone (a callee that never returns, or clears the global
 * itself) is wrapped the same way without the second. One function per callee, global and
 * constants, made where the sites it replaces pay for it.
 * <p>
 * The arguments are on the stack before the first store in both forms, and a
 * {@code local.get} reads nothing a store could change, so the order of what runs is the
 * same. The rontolisp backend's operator register is such a global: a helper that may
 * reject an operand runs with the operator's row in it, so its type error names the
 * operator. A frame more on the call, so the caller names the functions written for their
 * bytes. It appends functions and renumbers none.
 */
public final class WasmBracketedCalls {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	private WasmBracketedCalls() {
	}

	/**
	 * What a function made here does: the callee, the global and the stores around it.
	 */
	private record Key(int callee, int global, int set, boolean cleared, int clear) {
	}

	/** One site: the defined function holding it, its instructions' byte span. */
	private record Site(int defined, int start, int end, Key key) {
	}

	/**
	 * Replaces the sites the rules above pay for.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param sized whether a function, by its index, is one whose sites are replaced
	 * @return the module with those sites calling the functions appended; the input
	 * itself when none pays
	 */
	public static byte[] outline(byte[] module, IntPredicate sized) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (typeSec == null || functionSec == null || codeSec == null) {
			return module;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		int[] defTypes = WasmSections.parseFunctionSection(functionSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		if (entries.size() != defTypes.length) {
			return module;
		}
		List<Integer> importTypes = importedFunctionTypes(sections);
		int imported = importTypes.size();
		// Each body's sites are found on their own; they are gathered in ordinal order.
		int bodies = entries.size();
		Object[] found = new Object[bodies];
		WasmParallel.forEach(bodies, WasmParallel.threads(), d -> {
			List<Site> own = new ArrayList<>();
			List<Instr> code = sized.test(imported + d) ? WasmCodeModel.decode(entries.get(d), types).code()
					: List.of();
			for (int j = 0; j + 2 < code.size(); j++) {
				Instr set = code.get(j);
				Instr store = code.get(j + 1);
				Instr call = code.get(j + 2);
				if (set.op != Instruction.I32_CONST || store.op != Instruction.SET_GLOBAL
						|| call.op != Instruction.CALL) {
					continue;
				}
				boolean cleared = j + 4 < code.size() && code.get(j + 3).op == Instruction.I32_CONST
						&& code.get(j + 4).op == Instruction.SET_GLOBAL && code.get(j + 4).a == store.a;
				Instr last = code.get(j + (cleared ? 4 : 2));
				Key key = new Key((int) call.a, (int) store.a, (int) set.a, cleared,
						cleared ? (int) code.get(j + 3).a : 0);
				own.add(new Site(d, set.start, last.end, key));
				j += cleared ? 4 : 2;
			}
			found[d] = own;
		});
		List<Site> sites = new ArrayList<>();
		// The bytes every site of a key saves before the call that replaces it, and the
		// count of its sites, in the order the keys first appear.
		Map<Key, int[]> tally = new LinkedHashMap<>();
		for (int d = 0; d < bodies; d++) {
			for (Site site : sitesOf(found[d])) {
				sites.add(site);
				int[] t = tally.computeIfAbsent(site.key(), k -> new int[2]);
				t[0] += site.end() - site.start();
				t[1]++;
			}
		}
		// A call of a made function is coded with the largest index any could take.
		int callBytes = 1 + sizeU(imported + entries.size() + tally.size());
		Map<Key, Integer> made = new LinkedHashMap<>();
		List<byte[]> madeBodies = new ArrayList<>();
		List<Integer> madeTypes = new ArrayList<>();
		for (Map.Entry<Key, int[]> e : tally.entrySet()) {
			Key key = e.getKey();
			int type = key.callee() < imported ? importTypes.get(key.callee()) : defTypes[key.callee() - imported];
			byte[] body = wrapper(key, types.func(type).params().size());
			int cost = sizeU(type) + sizeU(body.length) + body.length;
			if (e.getValue()[0] - e.getValue()[1] * callBytes <= cost) {
				continue;
			}
			made.put(key, imported + entries.size() + madeBodies.size());
			madeBodies.add(body);
			madeTypes.add(type);
		}
		if (made.isEmpty()) {
			return module;
		}
		List<byte[]> rewritten = new ArrayList<>(entries);
		int from = 0;
		while (from < sites.size()) {
			int d = sites.get(from).defined();
			int to = from;
			while (to < sites.size() && sites.get(to).defined() == d) {
				to++;
			}
			byte[] entry = entries.get(d);
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			int copied = 0;
			for (Site site : sites.subList(from, to)) {
				Integer wrapper = made.get(site.key());
				if (wrapper == null) {
					continue;
				}
				out.write(entry, copied, site.start() - copied);
				out.write(Instruction.CALL);
				WasmSections.writeU(out, wrapper);
				copied = site.end();
			}
			if (copied > 0) {
				out.write(entry, copied, entry.length - copied);
				rewritten.set(d, out.toByteArray());
			}
			from = to;
		}
		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, defTypes.length + madeTypes.size());
		for (int t : defTypes) {
			WasmSections.writeU(functions, t);
		}
		for (int t : madeTypes) {
			WasmSections.writeU(functions, t);
		}
		ByteArrayOutputStream codes = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(codes, rewritten.size() + madeBodies.size());
		for (List<byte[]> list : List.of(rewritten, madeBodies)) {
			for (byte[] entry : list) {
				WasmSections.writeU(codes, entry.length);
				WasmSections.writeRaw(codes, entry);
			}
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			switch (s.id()) {
				case SEC_FUNCTION -> rebuilt.add(new Section(SEC_FUNCTION, functions.toByteArray()));
				case SEC_CODE -> rebuilt.add(new Section(SEC_CODE, codes.toByteArray()));
				default -> rebuilt.add(s);
			}
		}
		return WasmSections.assemble(rebuilt);
	}

	@SuppressWarnings("unchecked")
	private static List<Site> sitesOf(Object found) {
		return (List<Site>) found;
	}

	// The function a key stands for: no locals of its own, the stores around the call of
	// the callee over its parameters.
	private static byte[] wrapper(Key key, int params) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		out.write(0);
		out.write(Instruction.I32_CONST);
		WasmSections.writeS(out, key.set());
		out.write(Instruction.SET_GLOBAL);
		WasmSections.writeU(out, key.global());
		for (int p = 0; p < params; p++) {
			out.write(Instruction.GET_LOCAL);
			WasmSections.writeU(out, p);
		}
		out.write(Instruction.CALL);
		WasmSections.writeU(out, key.callee());
		if (key.cleared()) {
			out.write(Instruction.I32_CONST);
			WasmSections.writeS(out, key.clear());
			out.write(Instruction.SET_GLOBAL);
			WasmSections.writeU(out, key.global());
		}
		out.write(Instruction.END);
		return out.toByteArray();
	}

	private static List<Integer> importedFunctionTypes(List<Section> sections) {
		@Nullable Section imports = WasmSections.find(sections, SEC_IMPORT);
		List<Integer> out = new ArrayList<>();
		if (imports == null) {
			return out;
		}
		for (WasmSections.ImportEntry e : WasmSections.parseImports(imports.payload())) {
			if (e.kind() == 0) {
				out.add(e.refs().get(0).index());
			}
		}
		return out;
	}

	private static int sizeU(int value) {
		int size = 1;
		for (int v = value >>> 7; v != 0; v >>>= 7) {
			size++;
		}
		return size;
	}

}
