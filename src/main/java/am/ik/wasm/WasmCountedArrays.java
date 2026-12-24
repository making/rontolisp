package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import am.ik.wasm.WasmCodeModel.ArrayType;
import am.ik.wasm.WasmCodeModel.FieldType;
import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.StructType;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * An array whose elements are the same instructions over consecutive integers --
 * {@code i32.const c; E; i32.const c+1; E; ..; array.new_fixed T n}, each
 * {@code i32.const; E} pushing one element -- is a call of a function that counts:
 * {@code i32.const c; i32.const n; call F}. One function per element and array type, made
 * where the sites it replaces pay for it.
 * <p>
 * An element is made of constants, reads of globals, calls and allocations over nothing
 * but what it pushed itself, so it says the same in the loop, and the elements are made
 * in their order; that the array is there before them nothing can see. A vector of
 * function values a compiler numbers one after the other is such an array.
 * <p>
 * A whole-module pass that appends functions and renumbers none.
 */
public final class WasmCountedArrays {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	private static final int ARRAY_NEW_FIXED = 0x08;

	/** The most instructions an element is looked for in. */
	private static final int MAX_ELEMENT = 8;

	/** The fewest elements an array is looked at for. */
	private static final int MIN_ELEMENTS = 4;

	private WasmCountedArrays() {
	}

	/**
	 * What a function made here does: the array's type, and an element's bytes in front
	 * of and behind the integer it is made from.
	 */
	private record Key(int array, String before, String after) {
	}

	/**
	 * One array: the function holding it, its byte span, its first integer and its
	 * length.
	 */
	private record Site(int defined, int start, int end, int first, int length, Key key, byte[] body, int saved) {
	}

	/**
	 * Replaces the arrays the rule above pays for.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module with those sites calling the functions appended; the input
	 * itself when none pays
	 */
	public static byte[] count(byte[] module) {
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
		int[] functionTypes = functionTypes(sections, defTypes);
		int bodies = entries.size();
		Object[] found = new Object[bodies];
		WasmParallel.forEach(bodies, WasmParallel.threads(),
				d -> found[d] = sites(d, entries.get(d), types, functionTypes));
		List<Site> sites = new ArrayList<>();
		Map<Key, Integer> saved = new LinkedHashMap<>();
		Map<Key, byte[]> bodyOf = new LinkedHashMap<>();
		for (Object own : found) {
			for (Site site : sitesOf(own)) {
				sites.add(site);
				saved.merge(site.key(), site.saved(), Integer::sum);
				bodyOf.putIfAbsent(site.key(), site.body());
			}
		}
		Map<Key, Integer> made = new LinkedHashMap<>();
		List<byte[]> madeBodies = new ArrayList<>();
		List<byte[]> addedTypes = new ArrayList<>();
		int[] madeTypes = new int[saved.size()];
		for (Map.Entry<Key, Integer> e : saved.entrySet()) {
			Key key = e.getKey();
			byte[] body = Objects.requireNonNull(bodyOf.get(key));
			FuncType wanted = new FuncType(List.of(ValType.I32, ValType.I32),
					List.of(new ValType(0x64, key.array(), false)));
			byte[] encoded = WasmCodeModel.encodeFuncType(wanted);
			// the function, its size and its type
			if (e.getValue() <= body.length + WasmSections.sizeU(body.length) + encoded.length + 2) {
				continue;
			}
			made.put(key, functionTypes.length + madeBodies.size());
			madeTypes[madeBodies.size()] = types.count() + addedTypes.size();
			madeBodies.add(body);
			addedTypes.add(encoded);
		}
		if (made.isEmpty()) {
			return module;
		}
		List<byte[]> rewritten = new ArrayList<>(entries);
		for (Object own : found) {
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			int defined = -1;
			int copied = 0;
			for (Site site : sitesOf(own)) {
				Integer function = made.get(site.key());
				if (function == null) {
					continue;
				}
				defined = site.defined();
				out.write(entries.get(defined), copied, site.start() - copied);
				out.write(Instruction.I32_CONST);
				WasmSections.writeS(out, site.first());
				out.write(Instruction.I32_CONST);
				WasmSections.writeS(out, site.length());
				out.write(Instruction.CALL);
				WasmSections.writeU(out, function);
				copied = site.end();
			}
			if (defined >= 0) {
				byte[] entry = entries.get(defined);
				out.write(entry, copied, entry.length - copied);
				rewritten.set(defined, out.toByteArray());
			}
		}
		rewritten.addAll(madeBodies);
		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, rewritten.size());
		for (int t : defTypes) {
			WasmSections.writeU(functions, t);
		}
		for (int m = 0; m < madeBodies.size(); m++) {
			WasmSections.writeU(functions, madeTypes[m]);
		}
		ByteArrayOutputStream codes = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(codes, rewritten.size());
		for (byte[] entry : rewritten) {
			WasmSections.writeU(codes, entry.length);
			WasmSections.writeRaw(codes, entry);
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(switch (s.id()) {
				case SEC_TYPE -> new Section(SEC_TYPE, WasmSections.appendTypes(s.payload(), addedTypes));
				case SEC_FUNCTION -> new Section(SEC_FUNCTION, functions.toByteArray());
				case SEC_CODE -> new Section(SEC_CODE, codes.toByteArray());
				default -> s;
			});
		}
		return WasmSections.assemble(rebuilt);
	}

	@SuppressWarnings("unchecked")
	private static List<Site> sitesOf(Object found) {
		return (List<Site>) found;
	}

	// The arrays of one body, in their order.
	private static List<Site> sites(int defined, byte[] entry, TypeSection types, int[] functionTypes) {
		List<Site> sites = new ArrayList<>();
		if (!mayHoldOne(entry)) {
			return sites;
		}
		List<Instr> code = WasmCodeModel.decode(entry, types).code();
		for (int at = 0; at < code.size(); at++) {
			Instr array = code.get(at);
			if (array.op != Instruction.GC_PREFIX || array.sub != ARRAY_NEW_FIXED || array.b < MIN_ELEMENTS
					|| !(types.types().get((int) array.a) instanceof ArrayType type) || !filled(type.elem())) {
				continue;
			}
			int length = (int) array.b;
			for (int size = 1; size <= MAX_ELEMENT && (long) size * length <= at; size++) {
				int from = at - size * length;
				int integer = counted(entry, code, from, size, length);
				if (integer < 0 || !element(code, from, size, types, functionTypes)) {
					continue;
				}
				int start = code.get(from).start;
				int before = code.get(from + integer).start;
				int after = code.get(from + integer).end;
				int end = code.get(from + size - 1).end;
				int first = (int) code.get(from + integer).a;
				Key key = new Key((int) array.a, hex(entry, start, before), hex(entry, after, end));
				// What an element is but its integer may be a call by the time the
				// module is finished.
				int least = (after - before + Math.min(before - start + end - after, 3)) * length;
				sites.add(new Site(defined, start, array.end, first, length, key,
						body((int) array.a, entry, start, before, after, end),
						least + array.end - array.start - WasmSections.sizeS(first) - WasmSections.sizeS(length) - 5));
				break;
			}
		}
		return sites;
	}

	// Whether some byte could be the opcode of one, read without decoding.
	private static boolean mayHoldOne(byte[] entry) {
		for (int i = 0; i + 3 < entry.length; i++) {
			if ((entry[i] & 0xff) == Instruction.GC_PREFIX && entry[i + 1] == ARRAY_NEW_FIXED) {
				return true;
			}
		}
		return false;
	}

	// Whether array.new_default and array.set make what array.new_fixed does.
	private static boolean filled(FieldType elem) {
		return elem.mutable() && (!elem.isRef() || elem.storage().nullable());
	}

	// The place in an element of the integer its elements count by, where nothing else of
	// them differs, else -1.
	private static int counted(byte[] entry, List<Instr> code, int from, int size, int length) {
		int integer = -1;
		for (int k = 0; k < size; k++) {
			Instr one = code.get(from + k);
			Instr next = code.get(from + size + k);
			if (same(entry, one, next)) {
				continue;
			}
			if (integer >= 0 || one.op != Instruction.I32_CONST || next.op != Instruction.I32_CONST
					|| next.a != one.a + 1) {
				return -1;
			}
			integer = k;
		}
		if (integer < 0) {
			return -1;
		}
		for (int e = 2; e < length; e++) {
			for (int k = 0; k < size; k++) {
				Instr one = code.get(from + k);
				Instr other = code.get(from + e * size + k);
				if (k == integer ? other.op != Instruction.I32_CONST || other.a != one.a + e
						: !same(entry, one, other)) {
					return -1;
				}
			}
		}
		return integer;
	}

	private static boolean same(byte[] entry, Instr one, Instr other) {
		return Arrays.equals(entry, one.start, one.end, entry, other.start, other.end);
	}

	// Whether the instructions push one value over nothing but their own.
	private static boolean element(List<Instr> code, int from, int size, TypeSection types, int[] functionTypes) {
		int height = 0;
		for (int k = 0; k < size; k++) {
			Instr in = code.get(from + k);
			int pops = 0;
			int pushes = 1;
			switch (in.op) {
				case Instruction.I32_CONST, Instruction.I64_CONST, Instruction.F32_CONST, Instruction.F64_CONST,
						Instruction.REF_NULL, Instruction.REF_FUNC, Instruction.GET_GLOBAL ->
					{
					}
				case Instruction.CALL -> {
					FuncType callee = types.func(functionTypes[(int) in.a]);
					pops = callee.params().size();
					pushes = callee.results().size();
				}
				case Instruction.GC_PREFIX -> {
					switch (in.sub) {
						case Instruction.STRUCT_NEW -> pops = types.types().get((int) in.a) instanceof StructType s
								? s.fields().size() : height + 1;
						case Instruction.I31_REF_NEW -> pops = 1;
						default -> {
							return false;
						}
					}
				}
				default -> {
					return false;
				}
			}
			if (height < pops) {
				return false;
			}
			height += pushes - pops;
		}
		return height == 1;
	}

	// (first, length) -> the array, its elements made from first, first + 1, ..
	private static byte[] body(int array, byte[] entry, int start, int before, int after, int end) {
		int first = 0;
		int length = 1;
		int made = 2;
		int k = 3;
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		WasmCodeModel.writeLocals(out, List.of(new ValType(0x63, array, true), ValType.I32));
		local(out, Instruction.GET_LOCAL, length);
		out.write(Instruction.GC_PREFIX);
		out.write(Instruction.ARRAY_NEW_DEFAULT);
		WasmSections.writeU(out, array);
		local(out, Instruction.SET_LOCAL, made);
		out.write(Instruction.LOOP);
		out.write(0x40);
		local(out, Instruction.GET_LOCAL, made);
		local(out, Instruction.GET_LOCAL, k);
		out.write(entry, start, before - start);
		local(out, Instruction.GET_LOCAL, first);
		local(out, Instruction.GET_LOCAL, k);
		out.write(Instruction.I32_ADD);
		out.write(entry, after, end - after);
		out.write(Instruction.GC_PREFIX);
		out.write(Instruction.ARRAY_SET);
		WasmSections.writeU(out, array);
		local(out, Instruction.GET_LOCAL, k);
		out.write(Instruction.I32_CONST);
		out.write(1);
		out.write(Instruction.I32_ADD);
		local(out, Instruction.TEE_LOCAL, k);
		local(out, Instruction.GET_LOCAL, length);
		out.write(Instruction.I32_LT_U);
		out.write(Instruction.BR_IF);
		out.write(0);
		out.write(Instruction.END);
		local(out, Instruction.GET_LOCAL, made);
		out.write(Instruction.GC_PREFIX);
		out.write(Instruction.REF_CAST);
		WasmSections.writeS(out, array);
		out.write(Instruction.END);
		return out.toByteArray();
	}

	private static void local(ByteArrayOutputStream out, int op, int local) {
		out.write(op);
		out.write(local);
	}

	// The type of every function, the imported ones first.
	private static int[] functionTypes(List<Section> sections, int[] defTypes) {
		List<Integer> all = new ArrayList<>();
		@Nullable Section imports = WasmSections.find(sections, SEC_IMPORT);
		if (imports != null) {
			for (WasmSections.ImportEntry e : WasmSections.parseImports(imports.payload())) {
				if (e.kind() == 0) {
					all.add(e.refs().get(0).index());
				}
			}
		}
		for (int t : defTypes) {
			all.add(t);
		}
		return all.stream().mapToInt(Integer::intValue).toArray();
	}

	private static String hex(byte[] bytes, int from, int to) {
		return java.util.HexFormat.of().formatHex(bytes, from, to);
	}

}
