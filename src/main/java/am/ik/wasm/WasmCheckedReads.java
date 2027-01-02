package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

import am.ik.wasm.WasmCodeModel.Body;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A call answering an integer and whether it is one, trapping where it is not, then a
 * trap where the integer lies outside a signed field -- {@code call U; i32.eqz; if
 * unreachable end; local.tee T; i64.extendN_s; local.get T; i64.ne; if unreachable end}
 * -- becomes {@code call W; local.set T}: one function per callee and field width doing
 * all of it over the callee's parameters, made where its sites pay for it. Both forms
 * leave the integer in {@code T} and nothing on the stack, and trap where the other does.
 * <p>
 * rontolisp reads a trusted 32-bit integer this way where the bytes count
 * ({@code _fx_val}, then the field's range): a frame more on the read, so the caller
 * names the functions written for their bytes.
 */
public final class WasmCheckedReads {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	private static final int I64_NE = 0x52;

	private WasmCheckedReads() {
	}

	/** What a made function does: the callee and the sign extension of the field. */
	private record Key(int callee, int extend) {
	}

	/** One site: the defined function holding it, the byte span replaced, the local. */
	private record Site(int defined, int start, int end, int local, Key key) {
	}

	/**
	 * Replaces the sites that pay for a function.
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
		// Each body is decoded and scanned on its own; the sites and tallies are gathered
		// in ordinal order.
		int bodyCount = entries.size();
		Object[] scanned = new Object[bodyCount];
		WasmParallel.forEach(bodyCount, WasmParallel.threads(), d -> {
			List<Scan> own = new ArrayList<>();
			byte[] entry = entries.get(d);
			@Nullable Body body = sized.test(imported + d) ? WasmCodeModel.tryDecode(entry, types) : null;
			if (body == null) {
				scanned[d] = own;
				return;
			}
			List<Instr> code = body.code();
			for (int i = 0; i + 11 < code.size(); i++) {
				Instr call = code.get(i);
				if (call.op != Instruction.CALL || !trap(code, i + 1, true)
						|| code.get(i + 5).op != Instruction.TEE_LOCAL || !isExtend(code.get(i + 6).op)
						|| code.get(i + 7).op != Instruction.GET_LOCAL || code.get(i + 7).a != code.get(i + 5).a
						|| code.get(i + 8).op != I64_NE || !trap(code, i + 9, false)) {
					continue;
				}
				int callee = (int) call.a;
				FuncType type = types.func(callee < imported ? importTypes.get(callee) : defTypes[callee - imported]);
				if (type.results().size() != 2 || type.results().get(0).code() != 0x7E
						|| type.results().get(1).code() != 0x7F) {
					continue;
				}
				Key key = new Key(callee, code.get(i + 6).op);
				int local = (int) code.get(i + 5).a;
				int end = code.get(i + 11).end;
				// What a site saves before the call that replaces it, its local.set kept.
				own.add(new Scan(new Site(d, call.start, end, local, key), key, end - call.start - 1 - sizeU(local)));
				i += 11;
			}
			scanned[d] = own;
		});
		List<Site> sites = new ArrayList<>();
		Map<Key, int[]> tally = new LinkedHashMap<>();
		for (int d = 0; d < bodyCount; d++) {
			for (Scan scan : scansOf(scanned[d])) {
				sites.add(scan.site());
				int[] t = tally.computeIfAbsent(scan.key(), k -> new int[2]);
				t[0] += scan.saving();
				t[1]++;
			}
		}
		int callBytes = 1 + sizeU(imported + entries.size() + tally.size());
		Map<Key, Integer> made = new LinkedHashMap<>();
		List<byte[]> madeBodies = new ArrayList<>();
		List<FuncType> madeTypes = new ArrayList<>();
		for (Map.Entry<Key, int[]> e : tally.entrySet()) {
			Key key = e.getKey();
			int callee = key.callee();
			FuncType type = types.func(callee < imported ? importTypes.get(callee) : defTypes[callee - imported]);
			byte[] body = wrapper(key, type.params().size());
			int cost = 2 + sizeU(body.length) + body.length;
			if (e.getValue()[0] - e.getValue()[1] * callBytes <= cost) {
				continue;
			}
			made.put(key, imported + entries.size() + madeBodies.size());
			madeBodies.add(body);
			madeTypes.add(new FuncType(type.params(), List.of(new ValType(0x7E, 0, false))));
		}
		if (made.isEmpty()) {
			return module;
		}
		List<byte[]> appended = new ArrayList<>();
		int[] typeOf = new int[madeTypes.size()];
		for (int m = 0; m < madeTypes.size(); m++) {
			FuncType wanted = madeTypes.get(m);
			int found = -1;
			for (int t = 0; t < types.count() && found < 0; t++) {
				if (types.types().get(t) instanceof FuncType f && f.equals(wanted)
						&& types.groupSize()[types.groupOf()[t]] == 1) {
					found = t;
				}
			}
			for (int a = 0; a < appended.size() && found < 0; a++) {
				if (Arrays.equals(appended.get(a), WasmCodeModel.encodeFuncType(wanted))) {
					found = types.count() + a;
				}
			}
			if (found < 0) {
				found = types.count() + appended.size();
				appended.add(WasmCodeModel.encodeFuncType(wanted));
			}
			typeOf[m] = found;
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
				out.write(Instruction.SET_LOCAL);
				WasmSections.writeU(out, site.local());
				copied = site.end();
			}
			if (copied > 0) {
				out.write(entry, copied, entry.length - copied);
				rewritten.set(d, out.toByteArray());
			}
			from = to;
		}
		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, defTypes.length + madeBodies.size());
		for (int t : defTypes) {
			WasmSections.writeU(functions, t);
		}
		for (int t : typeOf) {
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
				case SEC_TYPE -> rebuilt.add(new Section(SEC_TYPE, WasmSections.appendTypes(s.payload(), appended)));
				case SEC_FUNCTION -> rebuilt.add(new Section(SEC_FUNCTION, functions.toByteArray()));
				case SEC_CODE -> rebuilt.add(new Section(SEC_CODE, codes.toByteArray()));
				default -> rebuilt.add(s);
			}
		}
		return WasmSections.assemble(rebuilt);
	}

	// [at, at + 4): (i32.eqz when `negated`) if (empty) unreachable end -- the
	// comparison's own trap at the second check, which tests the inequality itself.
	private record Scan(Site site, Key key, int saving) {
	}

	@SuppressWarnings("unchecked")
	private static List<Scan> scansOf(Object found) {
		return (List<Scan>) found;
	}

	private static boolean trap(List<Instr> code, int at, boolean negated) {
		int i = at;
		if (negated) {
			if (code.get(i).op != 0x45) {
				return false;
			}
			i++;
		}
		Instr branch = code.get(i);
		return branch.op == Instruction.IF && branch.blockType != null && branch.blockType.params().isEmpty()
				&& branch.blockType.results().isEmpty() && branch.elseIndex < 0 && branch.match == i + 2
				&& code.get(i + 1).op == Instruction.UNREACHABLE;
	}

	private static boolean isExtend(int op) {
		return op == 0xC2 || op == 0xC3 || op == 0xC4;
	}

	// The callee's parameters on, the call, the two traps over local `params` (an i64).
	private static byte[] wrapper(Key key, int params) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		out.write(1);
		out.write(1);
		out.write(0x7E);
		for (int p = 0; p < params; p++) {
			out.write(Instruction.GET_LOCAL);
			WasmSections.writeU(out, p);
		}
		out.write(Instruction.CALL);
		WasmSections.writeU(out, key.callee());
		out.write(0x45);
		trap(out);
		out.write(Instruction.TEE_LOCAL);
		WasmSections.writeU(out, params);
		out.write(key.extend());
		out.write(Instruction.GET_LOCAL);
		WasmSections.writeU(out, params);
		out.write(I64_NE);
		trap(out);
		out.write(Instruction.GET_LOCAL);
		WasmSections.writeU(out, params);
		out.write(Instruction.END);
		return out.toByteArray();
	}

	private static void trap(ByteArrayOutputStream out) {
		out.write(Instruction.IF);
		out.write(0x40);
		out.write(Instruction.UNREACHABLE);
		out.write(Instruction.END);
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
