package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import am.ik.wasm.WasmCodeModel.Instr;
import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.GlobalEntry;
import am.ik.wasm.WasmSections.Ref;
import am.ik.wasm.WasmSections.RefKind;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * An object the first reader of a global makes and keeps there -- {@code global.get G;
 * ref.is_null; if; E; global.set G; end; global.get G}, at every site that names it -- is
 * the global's from the start where {@code E} is a constant expression: {@code G} is
 * immutable and initialized with {@code E}, and a site is the one {@code global.get}. A
 * compiler fills such globals late because most of what they hold no initializer can
 * make; a struct of numbers, nulls and such structs is what one can.
 * <p>
 * It stays one object: an instance has one {@code G}, and nothing but its initializer
 * makes what it holds, so {@code ref.eq} answers as it did. {@link WasmRefTypeFolder},
 * which this pass runs in front of, reads more off such a global than off one that starts
 * out null. What an instance pays is what the code says: an array whose length is an
 * operand ({@code array.new}, {@code array.new_default}) can be any size, and stays with
 * its first reader.
 * <p>
 * A build the passes behind would write in fewer bytes in a body stays there
 * ({@link #fits}), so that no module grows.
 */
public final class WasmConstantGlobals {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_CODE = 10;

	private static final int EMPTY_BLOCK = 0x40;

	/** The bytes the first site of a global gives back, all indices of one byte. */
	private static final int SITE_SAVES = 10;

	/**
	 * The bytes of a build that leaves its body where runs of instructions become
	 * functions: a longer one costs that body a call of one
	 * ({@code .kb/optimize-dead-code-elimination.md}, "An object an initializer makes").
	 */
	private static final int LARGEST_BESIDE_RUNS = 17;

	private WasmConstantGlobals() {
	}

	/**
	 * Initializes the globals the module's functions fill with a constant.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @param runs whether a pass behind makes functions of the runs of instructions the
	 * module repeats ({@link WasmOutliner})
	 * @return the module with those globals immutable; the input itself when it has none
	 */
	public static byte[] initialize(byte[] module, boolean runs) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section globalSec = WasmSections.find(sections, SEC_GLOBAL);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (typeSec == null || globalSec == null || codeSec == null) {
			return module;
		}
		byte[] payload = globalSec.payload();
		List<GlobalEntry> globals = WasmSections.scanGlobalEntries(payload);
		int imported = importedGlobals(WasmSections.find(sections, SEC_IMPORT));
		boolean[] startsNull = new boolean[imported + globals.size()];
		for (int d = 0; d < globals.size(); d++) {
			int initializer = WasmSections.initializer(payload, globals.get(d));
			startsNull[imported + d] = payload[initializer - 1] != 0
					&& (payload[initializer] & 0xff) == Instruction.REF_NULL;
		}
		for (int g : WasmTreeShaker.exportGlobalRoots(WasmSections.find(sections, SEC_EXPORT))) {
			startsNull[g] = false;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		List<byte[]> entries = WasmSections.parseCodeEntries(codeSec.payload());
		List<List<Site>> sites = new ArrayList<>(entries.size());
		Map<Integer, byte[]> builds = new TreeMap<>();
		Set<Integer> refused = new HashSet<>();
		int[] unaccounted = new int[startsNull.length];
		for (byte[] entry : entries) {
			List<Site> found = sites(entry, types, startsNull, runs);
			sites.add(found);
			for (Site site : found) {
				byte[] build = WasmSections.slice(entry, site.from(), site.to());
				if (!Arrays.equals(builds.computeIfAbsent(site.global(), g -> build), build)) {
					refused.add(site.global());
				}
				unaccounted[site.global()] -= 3;
			}
		}
		if (builds.isEmpty()) {
			return module;
		}
		boolean[] filled = new boolean[startsNull.length];
		builds.keySet().forEach(g -> filled[g] = true);
		for (byte[] entry : entries) {
			if (!mayName(entry, filled, false)) {
				continue;
			}
			for (Ref r : WasmSections.scanBody(entry)) {
				if (r.kind() == RefKind.GLOBAL) {
					unaccounted[r.index()]++;
				}
			}
		}
		builds.keySet().removeIf(g -> unaccounted[g] != 0 || refused.contains(g));
		if (builds.isEmpty()) {
			return module;
		}
		ByteArrayOutputStream initialized = new UnsynchronizedByteArrayOutputStream();
		WasmSections.writeU(initialized, globals.size());
		for (int d = 0; d < globals.size(); d++) {
			GlobalEntry global = globals.get(d);
			byte @Nullable [] build = builds.get(imported + d);
			if (build == null) {
				initialized.write(payload, global.start(), global.end() - global.start());
				continue;
			}
			initialized.write(payload, global.start(), WasmSections.initializer(payload, global) - 1 - global.start());
			initialized.write(0); // immutable
			WasmSections.writeRaw(initialized, build);
			initialized.write(Instruction.END);
		}
		ByteArrayOutputStream code = new UnsynchronizedByteArrayOutputStream(codeSec.payload().length);
		WasmSections.writeU(code, entries.size());
		for (int d = 0; d < entries.size(); d++) {
			byte[] entry = read(entries.get(d), sites.get(d), builds.keySet());
			WasmSections.writeU(code, entry.length);
			WasmSections.writeRaw(code, entry);
		}
		List<Section> rebuilt = new ArrayList<>(sections.size());
		for (Section s : sections) {
			rebuilt.add(switch (s.id()) {
				case SEC_GLOBAL -> new Section(SEC_GLOBAL, initialized.toByteArray());
				case SEC_CODE -> new Section(SEC_CODE, code.toByteArray());
				default -> s;
			});
		}
		return WasmSections.assemble(rebuilt);
	}

	/**
	 * A site filling a global: the entry's bytes from its first {@code global.get} to
	 * behind its last, and the build among them.
	 */
	private record Site(int global, int start, int end, int from, int to) {
	}

	private static List<Site> sites(byte[] entry, TypeSection types, boolean[] startsNull, boolean runs) {
		if (!mayName(entry, startsNull, true)) {
			return List.of();
		}
		List<Instr> code;
		try {
			code = WasmCodeModel.decode(entry, types).code();
		}
		catch (IllegalStateException ex) {
			// An instruction outside the model's subset: what this body does with a
			// global is no site, and the global stays.
			return List.of();
		}
		List<Site> sites = new ArrayList<>();
		for (int i = 0; i + 2 < code.size(); i++) {
			Instr get = code.get(i);
			Instr branch = code.get(i + 2);
			if (get.op != Instruction.GET_GLOBAL || !startsNull[(int) get.a]
					|| code.get(i + 1).op != Instruction.REF_IS_NULL || branch.op != Instruction.IF
					|| branch.elseIndex >= 0 || branch.match + 1 >= code.size()) {
				continue;
			}
			Instr store = code.get(branch.match - 1);
			Instr read = code.get(branch.match + 1);
			List<Instr> build = code.subList(i + 3, Math.max(i + 3, branch.match - 1));
			if (store.op == Instruction.SET_GLOBAL && store.a == get.a && read.op == Instruction.GET_GLOBAL
					&& read.a == get.a && build.stream().allMatch(WasmConstantGlobals::isConstant)
					&& fits(build, runs)) {
				sites.add(new Site((int) get.a, get.start, read.end, build.get(0).start, store.start));
			}
		}
		return sites;
	}

	// Whether an initializer may hold the instruction, and makes no more for it than the
	// code says.
	private static boolean isConstant(Instr in) {
		return switch (in.op) {
			case Instruction.I32_CONST, Instruction.I64_CONST, Instruction.F32_CONST, Instruction.F64_CONST,
					Instruction.REF_NULL ->
				true;
			case Instruction.GC_PREFIX -> in.sub == Instruction.STRUCT_NEW || in.sub == Instruction.STRUCT_NEW_DEFAULT
					|| in.sub == Instruction.ARRAY_NEW_FIXED || in.sub == Instruction.I31_REF_NEW;
			default -> false;
		};
	}

	// Whether the build is no larger in an initializer than what the passes behind make
	// of it in a body, where a run of instructions is a call: the build is cold code,
	// whose runs WasmOutliner takes at the speed levels too. There the boxed integers say
	// how long it is, each by its bytes beyond the two a shared one is read in
	// (WasmSharedConstants).
	private static boolean fits(List<Instr> build, boolean runs) {
		if (runs) {
			return build.get(build.size() - 1).end - build.get(0).start <= LARGEST_BESIDE_RUNS;
		}
		int shared = 0;
		for (int i = 1; i < build.size(); i++) {
			Instr number = build.get(i - 1);
			if (build.get(i).op == Instruction.GC_PREFIX && build.get(i).sub == Instruction.I31_REF_NEW
					&& number.op == Instruction.I32_CONST) {
				shared += build.get(i).end - number.start - 2;
			}
		}
		return shared <= SITE_SAVES;
	}

	// Whether the entry may read or write one of the globals -- or, asked for a site,
	// read one, test it for null and branch --, by its bytes, not decoded: most do not.
	private static boolean mayName(byte[] entry, boolean[] globals, boolean site) {
		for (int i = 0; i < entry.length; i++) {
			if (entry[i] != Instruction.GET_GLOBAL && (site || entry[i] != Instruction.SET_GLOBAL)) {
				continue;
			}
			int last = i + 1;
			while (last < entry.length && entry[last] < 0) {
				last++;
			}
			if (last + (site ? 3 : 0) >= entry.length || site && ((entry[last + 1] & 0xff) != Instruction.REF_IS_NULL
					|| entry[last + 2] != Instruction.IF || entry[last + 3] != EMPTY_BLOCK)) {
				continue;
			}
			int global = WasmSections.readU(entry, new int[] { i + 1 });
			if (global >= 0 && global < globals.length && globals[global]) {
				return true;
			}
		}
		return false;
	}

	private static byte[] read(byte[] entry, List<Site> sites, Set<Integer> initialized) {
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(entry.length);
		int copied = 0;
		for (Site site : sites) {
			if (initialized.contains(site.global())) {
				out.write(entry, copied, site.start() - copied);
				out.write(Instruction.GET_GLOBAL);
				WasmSections.writeU(out, site.global());
				copied = site.end();
			}
		}
		if (copied == 0) {
			return entry;
		}
		out.write(entry, copied, entry.length - copied);
		return out.toByteArray();
	}

	static int importedGlobals(@Nullable Section importSec) {
		int count = 0;
		if (importSec != null) {
			for (WasmSections.ImportEntry e : WasmSections.parseImports(importSec.payload())) {
				if (e.kind() == WasmSections.KIND_GLOBAL) {
					count++;
				}
			}
		}
		return count;
	}

}
