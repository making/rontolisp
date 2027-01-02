package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;

import am.ik.wasm.WasmCodeModel.BlockType;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * A local's value tested for null where a call answers for it -- {@code local.get L} (or
 * {@code local.tee L}), then
 * {@code ref.is_null; if (result T) call F else local.get L end} -- becomes a call of a
 * function doing the test on its parameter: {@code local.get L;
 * call W}. One function per call and type, made where its sites pay for it; the call may
 * take a {@code ref.null} pushed in front of it. The value the {@code else} reads back is
 * the one tested, as nothing between writes {@code L}, so the function's parameter is it.
 * A {@code local.tee} whose local nothing reads any more is left for
 * {@link WasmLocalSink}.
 * <p>
 * rontolisp's Java subset dereferences a reference this way, {@code (or x (%java-npe))}:
 * a frame more on every dereference, so the caller names the functions written for their
 * bytes: all at the size level.
 */
public final class WasmNullTests {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	private WasmNullTests() {
	}

	/**
	 * What a made function does: the call's bytes, the block type, the parameter's type.
	 */
	private record Key(String call, String blockType, ValType param, ValType result) {
	}

	/** One site: the defined function holding it, the byte span replaced. */
	private record Site(int defined, int start, int end, Key key) {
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
		int imported = WasmSections.importedFunctionCount(module);
		// Each body is decoded and scanned on its own; the sites, tallies and wrappers
		// are gathered in ordinal order.
		int bodyCount = entries.size();
		Object[] scanned = new Object[bodyCount];
		WasmParallel.forEach(bodyCount, WasmParallel.threads(), d -> {
			List<Scan> own = new ArrayList<>();
			byte[] entry = entries.get(d);
			WasmCodeModel.@Nullable Body body = sized.test(imported + d) ? WasmCodeModel.tryDecode(entry, types) : null;
			if (body == null) {
				scanned[d] = own;
				return;
			}
			List<ValType> params = types.func(defTypes[d]).params();
			List<Instr> code = body.code();
			for (int i = 0; i + 2 < code.size(); i++) {
				Instr read = code.get(i);
				Instr test = code.get(i + 1);
				Instr branch = code.get(i + 2);
				if ((read.op != Instruction.GET_LOCAL && read.op != Instruction.TEE_LOCAL) || test.op != 0xD1
						|| branch.op != Instruction.IF || branch.elseIndex < 0) {
					continue;
				}
				BlockType bt = branch.blockType;
				int elseAt = branch.elseIndex;
				int endAt = branch.match;
				if (bt == null || !bt.params().isEmpty() || bt.results().size() != 1 || endAt != elseAt + 2
						|| code.get(elseAt + 1).op != Instruction.GET_LOCAL || code.get(elseAt + 1).a != read.a
						|| !isCall(code, i + 3, elseAt)) {
					continue;
				}
				int local = (int) read.a;
				ValType param = local < params.size() ? params.get(local) : body.locals().get(local - params.size());
				Key key = new Key(hex(entry, code.get(i + 3).start, code.get(elseAt - 1).end),
						hex(entry, bt.rawStart(), bt.rawEnd()), param, bt.results().get(0));
				own.add(new Scan(new Site(d, test.start, code.get(endAt).end, key), key,
						code.get(endAt).end - test.start,
						wrapper(entry, code.get(i + 3).start, code.get(elseAt - 1).end, bt.rawStart(), bt.rawEnd())));
				i = endAt;
			}
			scanned[d] = own;
		});
		List<Site> sites = new ArrayList<>();
		Map<Key, int[]> tally = new LinkedHashMap<>();
		Map<Key, byte[]> bodies = new LinkedHashMap<>();
		for (int d = 0; d < bodyCount; d++) {
			for (Scan scan : scansOf(scanned[d])) {
				sites.add(scan.site());
				int[] t = tally.computeIfAbsent(scan.key(), k -> new int[2]);
				t[0] += scan.saving();
				t[1]++;
				bodies.putIfAbsent(scan.key(), scan.wrapper());
			}
		}
		int callBytes = 1 + sizeU(imported + entries.size() + tally.size());
		Map<Key, Integer> made = new LinkedHashMap<>();
		List<byte[]> madeBodies = new ArrayList<>();
		List<FuncType> madeTypes = new ArrayList<>();
		for (Map.Entry<Key, int[]> e : tally.entrySet()) {
			Key key = e.getKey();
			byte[] body = java.util.Objects.requireNonNull(bodies.get(key));
			int cost = 2 + sizeU(body.length) + body.length;
			if (e.getValue()[0] - e.getValue()[1] * callBytes <= cost) {
				continue;
			}
			made.put(key, imported + entries.size() + madeBodies.size());
			madeBodies.add(body);
			madeTypes.add(new FuncType(List.of(key.param()), List.of(key.result())));
		}
		if (made.isEmpty()) {
			return module;
		}
		// The functions' types: one the module has, else one appended.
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
				if (Arrays.equals(appended.get(a), encode(wanted))) {
					found = types.count() + a;
				}
			}
			if (found < 0) {
				found = types.count() + appended.size();
				appended.add(encode(wanted));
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
				case SEC_TYPE -> rebuilt.add(new Section(SEC_TYPE, appendTypes(s.payload(), appended)));
				case SEC_FUNCTION -> rebuilt.add(new Section(SEC_FUNCTION, functions.toByteArray()));
				case SEC_CODE -> rebuilt.add(new Section(SEC_CODE, codes.toByteArray()));
				default -> rebuilt.add(s);
			}
		}
		return WasmSections.assemble(rebuilt);
	}

	private record Scan(Site site, Key key, int saving, byte[] wrapper) {
	}

	@SuppressWarnings("unchecked")
	private static List<Scan> scansOf(Object found) {
		return (List<Scan>) found;
	}

	// Whether [from, to) is `call F`, or `ref.null` then `call F`.
	private static boolean isCall(List<Instr> code, int from, int to) {
		if (to - from == 1) {
			return code.get(from).op == Instruction.CALL;
		}
		return to - from == 2 && code.get(from).op == 0xD0 && code.get(from + 1).op == Instruction.CALL;
	}

	// local.get 0; ref.is_null; if <block type> <the call> else local.get 0 end; end
	private static byte[] wrapper(byte[] entry, int callStart, int callEnd, int btStart, int btEnd) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		out.write(0);
		out.write(Instruction.GET_LOCAL);
		out.write(0);
		out.write(0xD1);
		out.write(Instruction.IF);
		out.write(entry, btStart, btEnd - btStart);
		out.write(entry, callStart, callEnd - callStart);
		out.write(Instruction.ELSE);
		out.write(Instruction.GET_LOCAL);
		out.write(0);
		out.write(Instruction.END);
		out.write(Instruction.END);
		return out.toByteArray();
	}

	private static byte[] encode(FuncType type) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		out.write(0x60);
		WasmSections.writeU(out, type.params().size());
		for (ValType t : type.params()) {
			WasmCodeModel.writeValType(out, t);
		}
		WasmSections.writeU(out, type.results().size());
		for (ValType t : type.results()) {
			WasmCodeModel.writeValType(out, t);
		}
		return out.toByteArray();
	}

	private static byte[] appendTypes(byte[] payload, List<byte[]> added) {
		if (added.isEmpty()) {
			return payload;
		}
		int[] p = { 0 };
		int count = WasmSections.readU(payload, p);
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(out, count + added.size());
		out.write(payload, p[0], payload.length - p[0]);
		for (byte[] t : added) {
			WasmSections.writeRaw(out, t);
		}
		return out.toByteArray();
	}

	private static String hex(byte[] bytes, int from, int to) {
		StringBuilder sb = new StringBuilder();
		for (int i = from; i < to; i++) {
			sb.append(String.format("%02x", bytes[i] & 0xff));
		}
		return sb.toString();
	}

	private static int sizeU(int value) {
		int size = 1;
		for (int v = value >>> 7; v != 0; v >>>= 7) {
			size++;
		}
		return size;
	}

}
