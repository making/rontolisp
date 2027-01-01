package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.IntPredicate;

import am.ik.wasm.WasmSections.Section;
import am.ik.wasm.WasmStartLiterals.Literal;
import am.ik.wasm.WasmStartLiterals.Run;
import org.jspecify.annotations.Nullable;

/**
 * The literals a module's start function builds, read from a table rather than spelled
 * one by one.
 * <p>
 * A start function that opens with a run of
 * {@code i32.const off; i32.const len; call B; global.set g} -- {@code B} a pure builder
 * of {@code (offset, length)} -- spends some 11 bytes a literal on a large module. This
 * pass makes each one {@code call N; global.set g}, where {@code N} reads the next
 * {@code (offset, length)} pair from a passive data segment the start function turns into
 * a GC byte array first, and calls {@code B} with it. A run continues in the function the
 * run hands over to by a {@code call} right behind it, when nothing else names that
 * function.
 * <p>
 * The builds are pure and their globals distinct, so the pairs go in by offset: an entry
 * is the length shifted left by one, its low bit set where the literal does not start
 * where the previous one ended, the gap behind it then, both unsigned LEB128. A literal
 * that starts before the previous one ended keeps its four instructions, behind the
 * table's.
 * <p>
 * It runs last, over a finished module: the tree shaker takes a dead literal whole and
 * cannot read a table, and its decoder refuses the data-segment instructions this pass
 * adds. The rewritten module is answered only where it is smaller.
 */
public final class WasmLiteralTable {

	private WasmLiteralTable() {
	}

	private static final int SEC_TYPE = 1;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_CODE = 10;

	private static final int SEC_DATA = 11;

	private static final int SEC_DATA_COUNT = 12;

	/**
	 * Reads the start function's literals from a table where that makes the module
	 * smaller.
	 * @param module a finished core module
	 * @param builders whether a function is a pure builder of a literal's value from
	 * {@code (offset, length)}, answering one reference
	 * @return the rewritten module, or {@code module} itself
	 */
	public static byte[] rewrite(byte[] module, IntPredicate builders) {
		return rewrite(module, builders, false);
	}

	/**
	 * Reads the start function's literals from a table where that makes the module
	 * smaller, at the size levels into one array, which the places that read a literal
	 * read, where that is smaller still ({@link WasmLiteralArray}).
	 * @param module a finished core module
	 * @param builders whether a function is a pure builder of a literal's value from
	 * {@code (offset, length)}, answering one reference
	 * @param smallest whether a read may be a call for its bytes
	 * @return the rewritten module, or {@code module} itself
	 */
	public static byte[] rewrite(byte[] module, IntPredicate builders, boolean smallest) {
		@Nullable WasmStartLiterals found = WasmStartLiterals.find(module, builders);
		if (found == null) {
			return module;
		}
		byte[] tabled = tabled(module, found);
		if (!smallest) {
			return tabled;
		}
		int calls = tabled == module ? 0 : found.runs().stream().mapToInt(run -> run.literals().size()).sum();
		byte @Nullable [] held = WasmLiteralArray.rewrite(found,
				tabled.length - WasmLiteralArray.shortened(found.importedFuncs() + found.funcTypes().length, calls));
		return held == null ? tabled : held;
	}

	private static byte[] tabled(byte[] module, WasmStartLiterals found) {
		List<Section> sections = found.sections();
		Section typeSec = found.section(SEC_TYPE);
		Section globalSec = found.section(SEC_GLOBAL);
		Section dataSec = found.section(SEC_DATA);
		int importedFuncs = found.importedFuncs();
		int importedGlobals = found.importedGlobals();
		int[] funcTypes = found.funcTypes();
		List<byte[]> entries = found.entries();
		int build = found.build();
		byte[] result = found.result();
		List<Run> runs = found.runs();

		// The literals by offset: the table's, then the ones that overlap the one before.
		List<Literal> all = new ArrayList<>();
		runs.forEach(r -> all.addAll(r.literals()));
		all.sort(Comparator.comparingInt(Literal::offset).thenComparingInt(Literal::length));
		List<Literal> tabled = new ArrayList<>();
		List<Literal> spelled = new ArrayList<>();
		ByteArrayOutputStream table = new UnsynchronizedByteArrayOutputStream();
		long end = 0;
		for (Literal literal : all) {
			long gap = (long) literal.offset() - end;
			if (literal.offset() < 0 || literal.length() < 0 || literal.length() > Integer.MAX_VALUE >> 1 || gap < 0) {
				spelled.add(literal);
				continue;
			}
			tabled.add(literal);
			WasmSections.writeU(table, literal.length() << 1 | (gap != 0 ? 1 : 0));
			if (gap != 0) {
				WasmSections.writeU(table, (int) gap);
			}
			end = (long) literal.offset() + literal.length();
		}
		if (tabled.isEmpty()) {
			return module;
		}
		List<Literal> order = new ArrayList<>(tabled);
		order.addAll(spelled);

		int types = 0;
		for (WasmSections.TypeEntry e : WasmSections.parseTypeSection(typeSec.payload())) {
			types += e.typeCount();
		}
		int bytesType = types;
		int nextType = types + 1;
		int lebType = types + 2;
		int globalBase = importedGlobals + count(globalSec.payload());
		int tbl = globalBase;
		int pos = globalBase + 1;
		int ended = globalBase + 2;
		int funcBase = importedFuncs + funcTypes.length;
		int nextFunc = funcBase;
		int lebFunc = funcBase + 1;
		Section dataCountSec = WasmSections.find(sections, SEC_DATA_COUNT);
		int segment = count(dataSec.payload());

		List<byte[]> rewritten = new ArrayList<>(entries);
		int taken = 0;
		for (int i = 0; i < runs.size(); i++) {
			Run r = runs.get(i);
			byte[] entry = entries.get(r.func() - importedFuncs);
			ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
			body.write(entry, 0, r.start());
			if (i == 0) {
				body.write(Instruction.I32_CONST);
				WasmSections.writeS(body, 0);
				body.write(Instruction.I32_CONST);
				WasmSections.writeS(body, table.size());
				body.write(Instruction.GC_PREFIX);
				WasmSections.writeU(body, Instruction.ARRAY_NEW_DATA);
				WasmSections.writeU(body, bytesType);
				WasmSections.writeU(body, segment);
				body.write(Instruction.SET_GLOBAL);
				WasmSections.writeU(body, tbl);
			}
			for (int k = taken; k < taken + r.literals().size(); k++) {
				Literal literal = order.get(k);
				if (k < tabled.size()) {
					body.write(Instruction.CALL);
					WasmSections.writeU(body, nextFunc);
				}
				else {
					body.write(Instruction.I32_CONST);
					WasmSections.writeS(body, literal.offset());
					body.write(Instruction.I32_CONST);
					WasmSections.writeS(body, literal.length());
					body.write(Instruction.CALL);
					WasmSections.writeU(body, build);
				}
				body.write(Instruction.SET_GLOBAL);
				WasmSections.writeU(body, literal.global());
			}
			taken += r.literals().size();
			if (i == runs.size() - 1) {
				body.write(Instruction.REF_NULL);
				WasmSections.writeS(body, bytesType);
				body.write(Instruction.SET_GLOBAL);
				WasmSections.writeU(body, tbl);
				body.write(Instruction.MISC_PREFIX);
				WasmSections.writeU(body, Instruction.DATA_DROP);
				WasmSections.writeU(body, segment);
			}
			body.write(entry, r.end(), entry.length - r.end());
			rewritten.set(r.func() - importedFuncs, body.toByteArray());
		}
		rewritten.add(nextBody(lebFunc, ended, build));
		rewritten.add(lebBody(tbl, pos, bytesType));

		ByteArrayOutputStream newTypes = new UnsynchronizedByteArrayOutputStream();
		// (array i8), () -> the builder's result, () -> i32
		newTypes.write(0x5E);
		newTypes.write(0x78);
		newTypes.write(0x00);
		newTypes.write(0x60);
		newTypes.write(0);
		newTypes.write(1);
		newTypes.write(result, 0, result.length);
		newTypes.write(0x60);
		newTypes.write(0);
		newTypes.write(1);
		newTypes.write(Type.I32.code());
		ByteArrayOutputStream newFuncs = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(newFuncs, nextType);
		WasmSections.writeU(newFuncs, lebType);
		ByteArrayOutputStream newGlobals = new UnsynchronizedByteArrayOutputStream();
		newGlobals.write(0x63);
		WasmSections.writeS(newGlobals, bytesType);
		newGlobals.write(Mutability.VAR.code());
		newGlobals.write(Instruction.REF_NULL);
		WasmSections.writeS(newGlobals, bytesType);
		newGlobals.write(Instruction.END);
		for (int i = 0; i < 2; i++) {
			newGlobals.write(Type.I32.code());
			newGlobals.write(Mutability.VAR.code());
			newGlobals.write(Instruction.I32_CONST);
			newGlobals.write(0);
			newGlobals.write(Instruction.END);
		}
		ByteArrayOutputStream newData = new UnsynchronizedByteArrayOutputStream();
		newData.write(0x01); // passive
		WasmSections.writeU(newData, table.size());
		newData.write(table.toByteArray(), 0, table.size());
		ByteArrayOutputStream dataCount = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(dataCount, segment + 1);

		List<Section> out = new ArrayList<>(sections.size() + 1);
		for (Section s : sections) {
			switch (s.id()) {
				case SEC_TYPE -> out.add(WasmSections.append(s, 3, newTypes));
				case SEC_FUNCTION -> out.add(WasmSections.append(s, 2, newFuncs));
				case SEC_GLOBAL -> out.add(WasmSections.append(s, 3, newGlobals));
				case SEC_DATA_COUNT -> out.add(new Section(SEC_DATA_COUNT, dataCount.toByteArray()));
				case SEC_CODE -> {
					if (dataCountSec == null) {
						out.add(new Section(SEC_DATA_COUNT, dataCount.toByteArray()));
					}
					ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream();
					WasmSections.writeU(code, rewritten.size());
					for (byte[] entry : rewritten) {
						WasmSections.writeU(code, entry.length);
						code.write(entry, 0, entry.length);
					}
					out.add(new Section(SEC_CODE, code.toByteArray()));
				}
				case SEC_DATA -> out.add(WasmSections.append(s, 1, newData));
				default -> out.add(s);
			}
		}
		byte[] candidate = WasmSections.assemble(out);
		return candidate.length < module.length ? candidate : module;
	}

	private static int count(byte[] vectorPayload) {
		return WasmSections.readU(vectorPayload, new int[] { 0 });
	}

	/**
	 * {@code () -> r}: the next entry's offset and length, handed to the builder. <pre>
	 * v = leb(); len = v >> 1
	 * off = end + (v &amp; 1 ? leb() : 0); end = off + len
	 * build(off, len)
	 * </pre>
	 */
	private static byte[] nextBody(int leb, int end, int build) {
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		int v = 0;
		int len = 1;
		body.write(1);
		body.write(2);
		body.write(Type.I32.code());
		call(body, leb);
		local(body, Instruction.TEE_LOCAL, v);
		i32(body, 1);
		body.write(Instruction.I32_SHR_U);
		local(body, Instruction.SET_LOCAL, len);
		local(body, Instruction.GET_LOCAL, v);
		i32(body, 1);
		body.write(Instruction.I32_AND);
		body.write(Instruction.IF);
		body.write(Type.I32.code());
		call(body, leb);
		body.write(Instruction.ELSE);
		i32(body, 0);
		body.write(Instruction.END);
		body.write(Instruction.GET_GLOBAL);
		WasmSections.writeU(body, end);
		body.write(Instruction.I32_ADD);
		local(body, Instruction.TEE_LOCAL, v);
		local(body, Instruction.GET_LOCAL, len);
		body.write(Instruction.I32_ADD);
		body.write(Instruction.SET_GLOBAL);
		WasmSections.writeU(body, end);
		local(body, Instruction.GET_LOCAL, v);
		local(body, Instruction.GET_LOCAL, len);
		call(body, build);
		body.write(Instruction.END);
		return body.toByteArray();
	}

	/** {@code () -> i32}: the unsigned LEB128 at the table's position, read past. */
	private static byte[] lebBody(int tbl, int pos, int bytesType) {
		ByteArrayOutputStream body = new UnsynchronizedByteArrayOutputStream();
		int result = 0;
		int shift = 1;
		int b = 2;
		body.write(1);
		body.write(3);
		body.write(Type.I32.code());
		body.write(Instruction.LOOP);
		body.write(0x40);
		body.write(Instruction.GET_GLOBAL);
		WasmSections.writeU(body, tbl);
		body.write(Instruction.GET_GLOBAL);
		WasmSections.writeU(body, pos);
		body.write(Instruction.GC_PREFIX);
		WasmSections.writeU(body, Instruction.ARRAY_GET_U);
		WasmSections.writeU(body, bytesType);
		local(body, Instruction.TEE_LOCAL, b);
		i32(body, 0x7F);
		body.write(Instruction.I32_AND);
		local(body, Instruction.GET_LOCAL, shift);
		body.write(Instruction.I32_SHL);
		local(body, Instruction.GET_LOCAL, result);
		body.write(Instruction.I32_OR);
		local(body, Instruction.SET_LOCAL, result);
		body.write(Instruction.GET_GLOBAL);
		WasmSections.writeU(body, pos);
		i32(body, 1);
		body.write(Instruction.I32_ADD);
		body.write(Instruction.SET_GLOBAL);
		WasmSections.writeU(body, pos);
		local(body, Instruction.GET_LOCAL, shift);
		i32(body, 7);
		body.write(Instruction.I32_ADD);
		local(body, Instruction.SET_LOCAL, shift);
		local(body, Instruction.GET_LOCAL, b);
		i32(body, 0x80);
		body.write(Instruction.I32_AND);
		body.write(Instruction.BR_IF);
		body.write(0);
		body.write(Instruction.END);
		local(body, Instruction.GET_LOCAL, result);
		body.write(Instruction.END);
		return body.toByteArray();
	}

	private static void call(ByteArrayOutputStream body, int func) {
		body.write(Instruction.CALL);
		WasmSections.writeU(body, func);
	}

	private static void local(ByteArrayOutputStream body, int op, int index) {
		body.write(op);
		WasmSections.writeU(body, index);
	}

	private static void i32(ByteArrayOutputStream body, int value) {
		body.write(Instruction.I32_CONST);
		WasmSections.writeS(body, value);
	}

}
