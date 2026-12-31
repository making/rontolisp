package am.ik.wasm;

import java.util.ArrayList;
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
 * A module whose start function opens with a run of literals, each
 * {@code i32.const off; i32.const len; call B; global.set g}, {@code B} one pure builder.
 * A run continues in the function it hands over to by a {@code call} right behind it,
 * when nothing else names that function.
 *
 * @param sections its sections
 * @param entries its code entries
 * @param funcTypes the type index of each defined function
 * @param importedFuncs the functions it imports
 * @param importedGlobals the globals it imports
 * @param build the function that builds a literal of an offset and a length
 * @param result the one result of that function, as its bytes
 * @param runs the runs of literals, the start function's first
 */
record WasmStartLiterals(List<Section> sections, List<byte[]> entries, int[] funcTypes, int importedFuncs,
		int importedGlobals, int build, byte[] result, List<Run> runs) {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_START = 8;

	private static final int SEC_CODE = 10;

	private static final int SEC_DATA = 11;

	/** One literal: where its bytes are, how many, and the global it is stored in. */
	record Literal(int offset, int length, int global) {
	}

	/**
	 * The run of literals at the head of one function: where its instructions start and
	 * end in the function's code entry.
	 */
	record Run(int func, int start, int end, List<Literal> literals) {
	}

	/** A section the module has. */
	Section section(int id) {
		return Objects.requireNonNull(WasmSections.find(this.sections, id));
	}

	/**
	 * The literals a module's start function builds.
	 * @param module a finished core module
	 * @param builders whether a function is a pure builder of a literal's value from
	 * {@code (offset, length)}, answering one reference
	 * @return them, or null where it builds none
	 */
	static @Nullable WasmStartLiterals find(byte[] module, IntPredicate builders) {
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
		return result == null ? null : new WasmStartLiterals(sections, entries, funcTypes, importedFuncs,
				importedGlobals, build[0], result, runs);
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

}
