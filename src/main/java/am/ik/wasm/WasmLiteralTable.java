package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.IntPredicate;

import am.ik.wasm.WasmSections.ImportEntry;
import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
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

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_START = 8;

	private static final int SEC_CODE = 10;

	private static final int SEC_DATA = 11;

	private static final int SEC_DATA_COUNT = 12;

	/** One literal: where its bytes are, how many, and the global it is stored in. */
	record Literal(int offset, int length, int global) {
	}

	/**
	 * The run of literals at the head of one function: where its instructions start and
	 * end in the function's code entry.
	 */
	record Run(int func, int start, int end, List<Literal> literals) {
	}

	/**
	 * A module whose start function builds literals.
	 *
	 * @param sections its sections
	 * @param entries its code entries
	 * @param funcTypes the type index of each defined function
	 * @param importedFuncs the functions it imports
	 * @param importedGlobals the globals it imports
	 * @param build the function that builds a literal of an offset and a length
	 * @param result the one result of that function, as its bytes
	 * @param runs the runs of literals, the start function's first, each in a function
	 * nothing but the run before names
	 */
	record Found(List<Section> sections, List<byte[]> entries, int[] funcTypes, int importedFuncs, int importedGlobals,
			int build, byte[] result, List<Run> runs) {

		Section section(int id) {
			return Objects.requireNonNull(WasmSections.find(this.sections, id));
		}

	}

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
		@Nullable Found found = find(module, builders);
		if (found == null) {
			return module;
		}
		byte[] tabled = tabled(module, found);
		byte @Nullable [] held = smallest ? WasmLiteralArray.rewrite(found, tabled.length) : null;
		return held == null ? tabled : held;
	}

	private static @Nullable Found find(byte[] module, IntPredicate builders) {
		List<Section> sections = WasmSections.parseSections(module);
		Section start = WasmSections.find(sections, SEC_START);
		Section typeSec = WasmSections.find(sections, SEC_TYPE);
		Section funcSec = WasmSections.find(sections, SEC_FUNCTION);
		Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (start == null || typeSec == null || funcSec == null || WasmSections.find(sections, SEC_GLOBAL) == null
				|| codeSec == null || WasmSections.find(sections, SEC_DATA) == null) {
			return null;
		}
		int importedFuncs = 0;
		int importedGlobals = 0;
		Section importSec = WasmSections.find(sections, SEC_IMPORT);
		if (importSec != null) {
			for (ImportEntry e : WasmSections.parseImports(importSec.payload())) {
				if (e.kind() == WasmSections.KIND_FUNC) {
					importedFuncs++;
				}
				else if (e.kind() == WasmSections.KIND_GLOBAL) {
					importedGlobals++;
				}
			}
		}
		int[] funcTypes = WasmSections.parseFunctionSection(funcSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		int first = WasmSections.readU(start.payload(), new int[] { 0 });
		if (first < importedFuncs) {
			return null;
		}
		int[] build = { -1 };
		List<Run> runs = new ArrayList<>();
		Run run = headRun(entries.get(first - importedFuncs), first, builders, build);
		if (run.literals().isEmpty()) {
			return null;
		}
		int[] references = references(sections, importedFuncs, entries);
		if (references[first] != 0) {
			return null;
		}
		Set<Integer> chain = new HashSet<>();
		chain.add(first);
		runs.add(run);
		while (true) {
			byte[] entry = entries.get(run.func() - importedFuncs);
			int next = callAt(entry, run.end());
			if (next < importedFuncs || !chain.add(next) || references[next] != 1) {
				break;
			}
			run = headRun(entries.get(next - importedFuncs), next, builders, build);
			if (run.literals().isEmpty()) {
				break;
			}
			runs.add(run);
		}
		Set<Integer> globals = new HashSet<>();
		for (Run r : runs) {
			for (Literal literal : r.literals()) {
				if (!globals.add(literal.global())) {
					return null;
				}
			}
		}
		byte @Nullable [] result = resultOf(typeSec.payload(), funcTypes[build[0] - importedFuncs]);
		return result == null ? null
				: new Found(sections, entries, funcTypes, importedFuncs, importedGlobals, build[0], result, runs);
	}

	private static byte[] tabled(byte[] module, Found found) {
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
				case SEC_TYPE -> out.add(append(s, 3, newTypes));
				case SEC_FUNCTION -> out.add(append(s, 2, newFuncs));
				case SEC_GLOBAL -> out.add(append(s, 3, newGlobals));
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
				case SEC_DATA -> out.add(append(s, 1, newData));
				default -> out.add(s);
			}
		}
		byte[] candidate = WasmSections.assemble(out);
		return candidate.length < module.length ? candidate : module;
	}

	/**
	 * The run of literals a function's code entry opens with.
	 * @param build the builder they call, fixed by the first literal met
	 */
	private static Run headRun(byte[] entry, int func, IntPredicate builders, int[] build) {
		int[] p = { 0 };
		int groups = WasmSections.readU(entry, p);
		for (int i = 0; i < groups; i++) {
			WasmSections.readU(entry, p);
			WasmSections.skipValType(entry, p);
		}
		int start = p[0];
		List<Literal> literals = new ArrayList<>();
		while (true) {
			int at = p[0];
			if ((entry[p[0]] & 0xff) != Instruction.I32_CONST) {
				break;
			}
			p[0]++;
			int offset = WasmSections.readS(entry, p);
			if ((entry[p[0]] & 0xff) != Instruction.I32_CONST) {
				p[0] = at;
				break;
			}
			p[0]++;
			int length = WasmSections.readS(entry, p);
			if ((entry[p[0]] & 0xff) != Instruction.CALL) {
				p[0] = at;
				break;
			}
			p[0]++;
			int callee = WasmSections.readU(entry, p);
			if ((build[0] < 0 ? !builders.test(callee) : callee != build[0])
					|| (entry[p[0]] & 0xff) != Instruction.SET_GLOBAL) {
				p[0] = at;
				break;
			}
			p[0]++;
			int global = WasmSections.readU(entry, p);
			build[0] = callee;
			literals.add(new Literal(offset, length, global));
		}
		return new Run(func, start, p[0], literals);
	}

	/** The function a {@code call} at {@code at} names, -1 where there is none. */
	private static int callAt(byte[] entry, int at) {
		if (at >= entry.length || (entry[at] & 0xff) != Instruction.CALL) {
			return -1;
		}
		return WasmSections.readU(entry, new int[] { at + 1 });
	}

	/**
	 * How many times each function is named: by a call, a {@code ref.func}, an export,
	 * the start section. A declarative element segment only declares what
	 * {@code ref.func} may name; the {@code ref.func} sites themselves are counted.
	 */
	private static int[] references(List<Section> sections, int imported, List<byte[]> entries) {
		int[] counts = new int[imported + entries.size()];
		Object[] scanned = new Object[entries.size()];
		WasmParallel.forEach(entries.size(), WasmParallel.threads(),
				d -> scanned[d] = WasmSections.scanBody(entries.get(d)));
		for (int d = 0; d < entries.size(); d++) {
			for (Ref r : refsOf(scanned[d])) {
				if (r.kind() == RefKind.FUNC) {
					counts[r.index()]++;
				}
			}
		}
		Section globalSec = WasmSections.find(sections, SEC_GLOBAL);
		if (globalSec != null) {
			for (Ref r : WasmSections.scanGlobalSection(globalSec.payload())) {
				if (r.kind() == RefKind.FUNC) {
					counts[r.index()]++;
				}
			}
		}
		Section exportSec = WasmSections.find(sections, SEC_EXPORT);
		if (exportSec != null) {
			byte[] payload = exportSec.payload();
			int[] p = { 0 };
			int count = WasmSections.readU(payload, p);
			for (int i = 0; i < count; i++) {
				WasmSections.skipName(payload, p);
				int kind = payload[p[0]++] & 0xff;
				int index = WasmSections.readU(payload, p);
				if (kind == WasmSections.KIND_FUNC) {
					counts[index]++;
				}
			}
		}
		return counts;
	}

	@SuppressWarnings("unchecked")
	private static List<Ref> refsOf(Object scanned) {
		return (List<Ref>) scanned;
	}

	/**
	 * The one result of a {@code (i32, i32) -> r} function type, as its bytes, or null
	 * for any other type.
	 */
	private static byte @Nullable [] resultOf(byte[] typePayload, int typeIndex) {
		int at = WasmSections.compTypeStart(typePayload, typeIndex);
		if (at < 0 || (typePayload[at] & 0xff) != 0x60) {
			return null;
		}
		int[] p = { at + 1 };
		if (WasmSections.readU(typePayload, p) != 2 || (typePayload[p[0]] & 0xff) != Type.I32.code()
				|| (typePayload[p[0] + 1] & 0xff) != Type.I32.code()) {
			return null;
		}
		p[0] += 2;
		if (WasmSections.readU(typePayload, p) != 1) {
			return null;
		}
		int from = p[0];
		WasmSections.skipValType(typePayload, p);
		return WasmSections.slice(typePayload, from, p[0]);
	}

	/** A vector-shaped section with {@code added} more entries at its end. */
	static Section append(Section s, int added, ByteArrayOutputStream entries) {
		int[] p = { 0 };
		int count = WasmSections.readU(s.payload(), p);
		ByteArrayOutputStream payload = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(payload, count + added);
		payload.write(s.payload(), p[0], s.payload().length - p[0]);
		payload.write(entries.toByteArray(), 0, entries.size());
		return new Section(s.id(), payload.toByteArray());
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
