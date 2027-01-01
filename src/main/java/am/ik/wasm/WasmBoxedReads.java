package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmCodeModel.ValType;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * An integer read off a local that holds an {@code i31} or a struct boxing an {@code i64}
 * -- {@code local.get S} (or {@code local.tee S}), then {@code ref.test (ref i31); if
 * (result i64) local.get S; ref.cast (ref i31); i31.get_s; i64.extend_i32_s else
 * local.get S; ref.cast (ref B); struct.get B 0; R end}, {@code R} nothing or the trap of
 * a value outside a signed field ({@code local.tee V; i64.extendN_s; local.get V; i64.ne;
 * if unreachable end; local.get V}) -- keeps the {@code i31} arm where it stands and
 * calls one function a struct and width for the other: behind the same first instruction,
 * {@code block (eqref -> i64) block (eqref -> eqref) br_on_cast_fail 0 eqref (ref i31);
 * i31.get_s; i64.extend_i32_s; br 1 end call W end}, made where its sites pay for it.
 * Both forms leave the integer on the stack and trap where the other does.
 * <p>
 * A read that leaves where the value is neither -- the other arm {@code local.get S;
 * ref.test (ref B); i32.eqz; br_if D; local.get S; ref.cast (ref B); struct.get B 0} --
 * is the same blocks with {@code call W; br_if D} in them, {@code W} of type
 * {@code (eqref) -> (i64, i32)} answering the struct's field and 0, or 1 for anything
 * else: the branch takes no operand to its label, so the field's place on the stack goes
 * with it.
 * <p>
 * rontolisp's speed levels read a trusted integer the first way and a fused site's boxed
 * leaf, which bails to its generic arm, the second. The boxed arm holds a value past the
 * {@code i31} range, which a call made ({@code _int_new}): the call here is paid where
 * that one was, and the {@code i31} arm takes no frame.
 */
public final class WasmBoxedReads {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_CODE = 10;

	private static final int GC = 0xFB;

	private static final int I31 = 0x6C - 0x80;

	private static final int EQ = 0x6D - 0x80;

	private static final int I64_NE = 0x52;

	private static final int I64_EXTEND_I32_S = 0xAC;

	/** The sign extensions of 8, 16 and 32 bits. */
	private static final int[] EXTENDS = { Instruction.I64_EXTEND8_S, Instruction.I64_EXTEND16_S,
			Instruction.I64_EXTEND32_S };

	private WasmBoxedReads() {
	}

	/**
	 * What a made function does: the struct read and the field's sign extension, or for a
	 * read that leaves, the struct read and whether the value was none.
	 */
	record Key(int struct, int extend, boolean leaves) {

		/** The bits of the signed field a number past which the read traps on. */
		int width() {
			for (int i = 0; i < EXTENDS.length; i++) {
				if (EXTENDS[i] == this.extend) {
					return Byte.SIZE << i;
				}
			}
			return Long.SIZE;
		}

	}

	/**
	 * One site: its last instruction, where that and its first one end, the trap's local
	 * (-1 where the site has no trap), the label a read that leaves branches to (-1 where
	 * it traps instead).
	 */
	record Site(int last, int end, int headEnd, int trapLocal, int leave, Key key) {
	}

	private record Scan(List<Site> sites, int[] trapReads) {
	}

	/**
	 * Replaces the sites that pay for a function.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module with those sites calling the functions appended; the input
	 * itself when none pays
	 */
	public static byte[] outline(byte[] module) {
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
		int imported = importedFunctions(sections);
		int bodyCount = entries.size();
		Object[] scanned = new Object[bodyCount];
		WasmParallel.forEach(bodyCount, WasmParallel.threads(), d -> scanned[d] = WasmBodyRefusal
			.attempt(new Scan(List.of(), new int[0]), () -> scan(WasmCodeModel.decode(entries.get(d), types))));
		// The two blocks' types, then what a site saves: its span less the blocks, the
		// branch, the i31 arm and the call.
		FuncType reads = new FuncType(List.of(ValType.abstractRef(0x6D)), List.of(ValType.I64));
		FuncType passes = new FuncType(List.of(ValType.abstractRef(0x6D)), List.of(ValType.abstractRef(0x6D)));
		FuncType leaves = new FuncType(List.of(ValType.abstractRef(0x6D)), List.of(ValType.I64, ValType.I32));
		List<byte[]> appended = new ArrayList<>();
		int readsType = typeOf(reads, types, appended);
		int passesType = typeOf(passes, types, appended);
		Map<Key, int[]> tally = new LinkedHashMap<>();
		boolean leaving = false;
		for (int d = 0; d < bodyCount; d++) {
			for (Site site : ((Scan) scanned[d]).sites()) {
				// The site's bytes behind its first instruction, which stays, less the
				// branch a read that leaves keeps.
				int[] t = tally.computeIfAbsent(site.key(), k -> new int[2]);
				t[0] += site.end() - site.headEnd() - (site.leave() < 0 ? 0 : 1 + sizeU(site.leave()));
				t[1]++;
				leaving |= site.leave() >= 0;
			}
		}
		int leavesType = leaving ? typeOf(leaves, types, appended) : -1;
		int callBytes = 1 + sizeU(imported + entries.size() + tally.size());
		int kept = 2 + sizeS(readsType) + sizeS(passesType) + 6 + 2 + 1 + 2 + 1 + callBytes + 1;
		Map<Key, Integer> made = new LinkedHashMap<>();
		List<byte[]> madeBodies = new ArrayList<>();
		List<Integer> madeTypes = new ArrayList<>();
		// What the types the blocks need cost where the module has none.
		int gain = -appended.stream().mapToInt(type -> type.length).sum();
		for (Map.Entry<Key, int[]> e : tally.entrySet()) {
			byte[] body = reader(e.getKey());
			int cost = 2 + sizeU(body.length) + body.length;
			int saved = e.getValue()[0] - e.getValue()[1] * kept;
			if (saved <= cost) {
				continue;
			}
			gain += saved - cost;
			made.put(e.getKey(), imported + entries.size() + madeBodies.size());
			madeBodies.add(body);
			madeTypes.add(e.getKey().leaves() ? leavesType : readsType);
		}
		if (made.isEmpty() || gain <= 0) {
			return module;
		}
		List<byte[]> rewritten = new ArrayList<>(entries);
		for (int d = 0; d < bodyCount; d++) {
			Scan scan = (Scan) scanned[d];
			if (scan.sites().isEmpty()) {
				continue;
			}
			byte[] entry = entries.get(d);
			// A trap's local every read of which stands in a site is written by no site
			// any more; one read elsewhere keeps its value.
			int[] inSites = new int[scan.trapReads().length];
			for (Site site : scan.sites()) {
				if (site.trapLocal() >= 0) {
					inSites[site.trapLocal()] += 2;
				}
			}
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
			int copied = 0;
			for (Site site : scan.sites()) {
				Integer reader = made.get(site.key());
				if (reader == null) {
					continue;
				}
				out.write(entry, copied, site.headEnd() - copied);
				out.write(Instruction.BLOCK);
				WasmSections.writeS(out, readsType);
				out.write(Instruction.BLOCK);
				WasmSections.writeS(out, passesType);
				out.write(GC);
				out.write(Instruction.BR_ON_CAST_FAIL);
				out.write(0x01);
				out.write(0);
				out.write(0x6D);
				out.write(0x6C);
				out.write(GC);
				out.write(Instruction.I31_GET_S);
				out.write(I64_EXTEND_I32_S);
				out.write(Instruction.BR);
				out.write(1);
				out.write(Instruction.END);
				out.write(Instruction.CALL);
				WasmSections.writeU(out, reader);
				if (site.leave() >= 0) {
					// Inside the one block where it stood inside the `if`: the same
					// label.
					out.write(Instruction.BR_IF);
					WasmSections.writeU(out, site.leave());
				}
				out.write(Instruction.END);
				if (site.trapLocal() >= 0 && inSites[site.trapLocal()] != scan.trapReads()[site.trapLocal()]) {
					out.write(Instruction.TEE_LOCAL);
					WasmSections.writeU(out, site.trapLocal());
				}
				copied = site.end();
			}
			if (copied > 0) {
				out.write(entry, copied, entry.length - copied);
				rewritten.set(d, out.toByteArray());
			}
		}
		ByteArrayOutputStream functions = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(functions, defTypes.length + madeBodies.size());
		for (int t : defTypes) {
			WasmSections.writeU(functions, t);
		}
		for (int type : madeTypes) {
			WasmSections.writeU(functions, type);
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

	// The sites of one body, and how often each local is read in it.
	private static Scan scan(WasmCodeModel.Body body) {
		List<Instr> code = body.code();
		List<Site> sites = new ArrayList<>();
		int locals = 0;
		for (Instr in : code) {
			if (in.op == Instruction.GET_LOCAL || in.op == Instruction.SET_LOCAL || in.op == Instruction.TEE_LOCAL) {
				locals = Math.max(locals, (int) in.a + 1);
			}
		}
		int[] reads = new int[locals];
		for (Instr in : code) {
			if (in.op == Instruction.GET_LOCAL) {
				reads[(int) in.a]++;
			}
		}
		for (int i = 0; i < code.size(); i++) {
			@Nullable Site site = site(code, i);
			if (site != null) {
				sites.add(site);
				i = site.last();
			}
		}
		return new Scan(sites, reads);
	}

	/**
	 * The read that begins at an instruction.
	 * @param code a body's instructions
	 * @param i the one that has the value in a local
	 * @return the site, or {@code null} where none begins
	 */
	static @Nullable Site site(List<Instr> code, int i) {
		if (i + 11 >= code.size()) {
			return null;
		}
		Instr get = code.get(i);
		Instr branch = code.get(i + 2);
		if (get.op != Instruction.GET_LOCAL && get.op != Instruction.TEE_LOCAL
				|| !gc(code.get(i + 1), Instruction.REF_TEST, I31) || branch.op != Instruction.IF
				|| branch.blockType == null || !branch.blockType.params().isEmpty()
				|| branch.blockType.results().size() != 1 || branch.blockType.results().get(0).code() != 0x7E
				|| branch.elseIndex != i + 7 || !reads(code.get(i + 3), get)
				|| !gc(code.get(i + 4), Instruction.REF_CAST, I31) || !gc(code.get(i + 5), Instruction.I31_GET_S)
				|| code.get(i + 6).op != I64_EXTEND_I32_S || !reads(code.get(i + 8), get)) {
			return null;
		}
		Instr cast = code.get(i + 9);
		Instr field = code.get(i + 10);
		if (gc(cast, Instruction.REF_TEST) && cast.a >= 0) {
			// The read that leaves: the struct tested, the branch, the struct read.
			if (branch.match != i + 15 || field.op != Instruction.I32_EQZ || code.get(i + 11).op != Instruction.BR_IF
					|| code.get(i + 11).a < 1 || !reads(code.get(i + 12), get)
					|| !gc(code.get(i + 13), Instruction.REF_CAST) || code.get(i + 13).a != cast.a
					|| !gc(code.get(i + 14), Instruction.STRUCT_GET) || code.get(i + 14).a != cast.a
					|| code.get(i + 14).b != 0) {
				return null;
			}
			return new Site(i + 15, code.get(i + 15).end, get.end, -1, (int) code.get(i + 11).a,
					new Key((int) cast.a, 0, true));
		}
		if (cast.op != GC || cast.sub != Instruction.REF_CAST || cast.a < 0 || field.op != GC
				|| field.sub != Instruction.STRUCT_GET || field.a != cast.a || field.b != 0) {
			return null;
		}
		int end = branch.match;
		int extend = 0;
		int trapLocal = -1;
		if (end == i + 19) {
			Instr tee = code.get(i + 11);
			Instr trap = code.get(i + 15);
			if (tee.op != Instruction.TEE_LOCAL || !isExtend(code.get(i + 12).op)
					|| code.get(i + 13).op != Instruction.GET_LOCAL || code.get(i + 13).a != tee.a
					|| code.get(i + 14).op != I64_NE || trap.op != Instruction.IF || trap.blockType == null
					|| !trap.blockType.params().isEmpty() || !trap.blockType.results().isEmpty() || trap.elseIndex >= 0
					|| trap.match != i + 17 || code.get(i + 16).op != Instruction.UNREACHABLE
					|| code.get(i + 18).op != Instruction.GET_LOCAL || code.get(i + 18).a != tee.a) {
				return null;
			}
			extend = code.get(i + 12).op;
			trapLocal = (int) tee.a;
		}
		else if (end != i + 11) {
			return null;
		}
		return new Site(end, code.get(end).end, get.end, trapLocal, -1, new Key((int) cast.a, extend, false));
	}

	/**
	 * The width of a body made here for an object of the type: a call of it in the blocks
	 * above answers the number in the box, and traps on one that is past a signed field
	 * of that many bits.
	 * @param entry a code section entry
	 * @param struct the type of the object
	 * @return 8, 16, 32, or 64 where it reads any number; 0 for a body not made here
	 */
	static int width(byte[] entry, int struct) {
		for (int i = 0; i < EXTENDS.length; i++) {
			if (Arrays.equals(entry, reader(new Key(struct, EXTENDS[i], false)))) {
				return Byte.SIZE << i;
			}
		}
		boolean any = Arrays.equals(entry, reader(new Key(struct, 0, false)))
				|| Arrays.equals(entry, reader(new Key(struct, 0, true)));
		return any ? Long.SIZE : 0;
	}

	private static boolean gc(Instr in, int sub) {
		return in.op == GC && in.sub == sub;
	}

	private static boolean gc(Instr in, int sub, int heap) {
		return in.op == GC && in.sub == sub && in.a == heap;
	}

	private static boolean reads(Instr in, Instr get) {
		return in.op == Instruction.GET_LOCAL && in.a == get.a;
	}

	private static boolean isExtend(int op) {
		return Arrays.stream(EXTENDS).anyMatch(extend -> extend == op);
	}

	// (eqref) -> i64: the struct's field, trapping on anything else and on a value
	// outside the signed field. For a read that leaves, (eqref) -> (i64, i32): the field
	// and 0, or 1 for anything else.
	private static byte[] reader(Key key) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream();
		if (key.leaves()) {
			out.write(0);
			out.write(Instruction.BLOCK);
			out.write(0x6D);
			out.write(Instruction.GET_LOCAL);
			out.write(0);
			out.write(GC);
			out.write(Instruction.BR_ON_CAST_FAIL);
			out.write(0x01);
			out.write(0);
			out.write(0x6D);
			WasmSections.writeS(out, key.struct());
			out.write(GC);
			out.write(Instruction.STRUCT_GET);
			WasmSections.writeU(out, key.struct());
			out.write(0);
			out.write(Instruction.I32_CONST);
			out.write(0);
			out.write(Instruction.RETURN);
			out.write(Instruction.END);
			out.write(Instruction.DROP);
			out.write(Instruction.I64_CONST);
			out.write(0);
			out.write(Instruction.I32_CONST);
			out.write(1);
			out.write(Instruction.END);
			return out.toByteArray();
		}
		if (key.extend() == 0) {
			out.write(0);
		}
		else {
			out.write(1);
			out.write(1);
			out.write(0x7E);
		}
		out.write(Instruction.GET_LOCAL);
		out.write(0);
		out.write(GC);
		out.write(Instruction.REF_CAST);
		WasmSections.writeS(out, key.struct());
		out.write(GC);
		out.write(Instruction.STRUCT_GET);
		WasmSections.writeU(out, key.struct());
		out.write(0);
		if (key.extend() != 0) {
			out.write(Instruction.TEE_LOCAL);
			out.write(1);
			out.write(key.extend());
			out.write(Instruction.GET_LOCAL);
			out.write(1);
			out.write(I64_NE);
			out.write(Instruction.IF);
			out.write(0x40);
			out.write(Instruction.UNREACHABLE);
			out.write(Instruction.END);
			out.write(Instruction.GET_LOCAL);
			out.write(1);
		}
		out.write(Instruction.END);
		return out.toByteArray();
	}

	// The index of a function type that is a group of its own, appended where the module
	// has none.
	private static int typeOf(FuncType wanted, TypeSection types, List<byte[]> appended) {
		for (int t = 0; t < types.count(); t++) {
			if (types.types().get(t) instanceof FuncType f && f.equals(wanted)
					&& types.groupSize()[types.groupOf()[t]] == 1) {
				return t;
			}
		}
		byte[] encoded = WasmCodeModel.encodeFuncType(wanted);
		for (int a = 0; a < appended.size(); a++) {
			if (Arrays.equals(appended.get(a), encoded)) {
				return types.count() + a;
			}
		}
		appended.add(encoded);
		return types.count() + appended.size() - 1;
	}

	private static int importedFunctions(List<Section> sections) {
		@Nullable Section imports = WasmSections.find(sections, SEC_IMPORT);
		int count = 0;
		if (imports != null) {
			for (WasmSections.ImportEntry e : WasmSections.parseImports(imports.payload())) {
				if (e.kind() == 0) {
					count++;
				}
			}
		}
		return count;
	}

	private static int sizeU(int value) {
		int size = 1;
		for (int v = value >>> 7; v != 0; v >>>= 7) {
			size++;
		}
		return size;
	}

	private static int sizeS(int value) {
		return value < 64 ? 1 : value < 8192 ? 2 : 3;
	}

}
