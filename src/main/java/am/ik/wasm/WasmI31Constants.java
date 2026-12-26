package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.function.ToIntFunction;
import java.util.stream.IntStream;

import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.GlobalEntry;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * Where a module's boxed fixnum constants are made -- {@code i32.const K; ref.i31},
 * adjacent: once, in an immutable {@code (ref i31)} global initialized with the same two
 * instructions, each place that needs the box a {@code global.get} of it, where the
 * places pay for the global; at every place where they do not. A {@code ref.i31} has no
 * identity ({@code ref.eq} compares the value it holds), so sharing one box per constant
 * changes nothing a program sees, and the initializer of another global needs a box as a
 * body does.
 * <p>
 * The pass runs twice at every optimizing level. {@link #hoist} goes over the shaken
 * module, so that the passes behind it weigh a body by the bytes it is going to have.
 * Those take places of a constant away -- a function dropped, a box unboxed by its
 * reader, a run of instructions made one function -- and leave arguments written out, so
 * {@link #settle} asks again of the finished bodies. Both stand in front of a
 * {@link WasmIndexOrder}, which gives the globals the module names most the one-byte
 * indices: a constant's takes one where it saves more by it than the others would.
 * Measured: {@code .kb/optimize-dead-code-elimination.md}, "A boxed constant once".
 */
public final class WasmI31Constants {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_CODE = 10;

	/** The type of a constant's global: {@code (ref i31)}, immutable. */
	private static final byte[] GLOBAL_TYPE = { 0x64, 0x6C, 0x00 };

	/** What the global section of a module without one costs beside its entries. */
	private static final int SECTION_BYTES = 3;

	/** The indices one byte holds. */
	private static final int SHORT_INDICES = 128;

	private WasmI31Constants() {
	}

	/**
	 * Gives each boxed constant that pays for one a global. A box in front of the call it
	 * is the last argument of stays: {@link WasmI31Arguments} unboxes it.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module; the input itself when no constant moves
	 */
	public static byte[] hoist(byte[] module) {
		return place(module, true);
	}

	/**
	 * Gives each boxed constant that pays for one a global, the arguments among its
	 * places, and writes the others out where they are needed, their globals gone.
	 * @param module a core WASM module whose constants no pass behind this one reads
	 * @return the module; the input itself when no constant moves
	 */
	public static byte[] settle(byte[] module) {
		return place(module, false);
	}

	private static byte[] place(byte[] module, boolean leaveArguments) {
		List<Section> sections = WasmSections.parseSections(module);
		@Nullable Section codeSec = WasmSections.find(sections, SEC_CODE);
		if (codeSec == null) {
			return module;
		}
		@Nullable Section globalSec = WasmSections.find(sections, SEC_GLOBAL);
		@Nullable Section exportSec = WasmSections.find(sections, SEC_EXPORT);
		byte[] payload = globalSec == null ? new byte[] { 0 } : globalSec.payload();
		List<GlobalEntry> globals = WasmSections.scanGlobalEntries(payload);
		int imported = WasmConstantGlobals.importedGlobals(WasmSections.find(sections, SEC_IMPORT));
		// The constant each global is the box of: null for any other, and for one that
		// something outside the module names.
		@Nullable Integer[] constants = new Integer[imported + globals.size()];
		for (int g = 0; g < globals.size(); g++) {
			constants[imported + g] = constant(payload, globals.get(g));
		}
		for (int g : WasmSections.exported(exportSec, WasmSections.KIND_GLOBAL)) {
			constants[g] = null;
		}

		// The bodies, then the globals: every place of a constant, and every other
		// global's index.
		List<byte[]> bodies = WasmSections.parseCodeEntries(codeSec.payload());
		byte[][] code = new byte[bodies.size() + globals.size()][];
		Site[][] sites = new Site[code.length][];
		IntPredicate unboxes = leaveArguments ? takesArguments(sections) : f -> false;
		WasmParallel.forEach(code.length, WasmParallel.threads(), i -> {
			int g = i - bodies.size();
			if (g < 0) {
				code[i] = bodies.get(i);
				sites[i] = sites(code[i], firstInstruction(code[i]), constants, unboxes);
				return;
			}
			GlobalEntry global = globals.get(g);
			code[i] = WasmSections.slice(payload, global.start(), global.end());
			sites[i] = constants[imported + g] != null ? new Site[0]
					: sites(code[i], WasmSections.initializer(payload, global) - global.start(), constants, unboxes);
		});
		long[] uses = new long[constants.length];
		Map<Integer, Integer> places = new HashMap<>();
		Set<Integer> written = new HashSet<>();
		Set<Integer> read = new HashSet<>();
		for (Site[] each : sites) {
			for (Site site : each) {
				if (site.kind() == Kind.INDEX) {
					uses[site.value()]++;
					continue;
				}
				places.merge(site.value(), 1, Integer::sum);
				(site.kind() == Kind.READ ? read : written).add(site.value());
			}
		}
		List<Integer> chosen = chosen(places, read,
				IntStream.range(imported, uses.length)
					.filter(g -> constants[g] == null)
					.mapToLong(g -> uses[g])
					.toArray(),
				SHORT_INDICES - imported);
		if (Collections.disjoint(chosen, written) && chosen.containsAll(read)) {
			return module;
		}

		// The constants' globals in front of the others, whose initializers may read
		// them.
		Map<Integer, Integer> globalOf = new HashMap<>();
		int[] remap = IntStream.range(0, constants.length).toArray();
		int next = imported;
		for (int k : chosen) {
			globalOf.put(k, next++);
		}
		for (int g = imported; g < constants.length; g++) {
			remap[g] = constants[g] == null ? next++ : -1;
		}
		WasmParallel.forEach(code.length, WasmParallel.threads(),
				i -> code[i] = rewrite(code[i], sites[i], remap, globalOf));
		ByteArrayOutputStream entries = new UnsynchronizedByteArrayOutputStream(payload.length);
		WasmSections.writeU(entries, next - imported);
		for (int k : chosen) {
			WasmSections.writeRaw(entries, GLOBAL_TYPE);
			writeBox(entries, k);
			entries.write(Instruction.END);
		}
		for (int g = 0; g < globals.size(); g++) {
			if (constants[imported + g] == null) {
				WasmSections.writeRaw(entries, code[bodies.size() + g]);
			}
		}
		ByteArrayOutputStream codes = new UnsynchronizedByteArrayOutputStream(codeSec.payload().length);
		WasmSections.writeU(codes, bodies.size());
		for (int d = 0; d < bodies.size(); d++) {
			WasmSections.writeU(codes, code[d].length);
			WasmSections.writeRaw(codes, code[d]);
		}
		List<Section> rebuilt = new ArrayList<>(sections);
		WasmSections.put(rebuilt, new Section(SEC_GLOBAL, entries.toByteArray()));
		if (next == imported) {
			rebuilt.removeIf(s -> s.id() == SEC_GLOBAL);
		}
		if (exportSec != null) {
			WasmSections.put(rebuilt, new Section(SEC_EXPORT, WasmSections.rebuildExportSection(exportSec.payload(),
					IntStream.range(0, WasmSections.functionCount(module)).toArray(), remap, Set.of())));
		}
		WasmSections.put(rebuilt, new Section(SEC_CODE, codes.toByteArray()));
		return WasmSections.assemble(rebuilt);
	}

	/**
	 * The constants worth a global, the one with the most places first: each that saves
	 * with an index of two bytes, and each that takes a one-byte index, which go to the
	 * globals that save the most by one. A constant that costs the same either way stays
	 * as it is.
	 * @param places how often the module needs each constant
	 * @param read the constants that have a global
	 * @param others how often it names each of its other globals
	 * @param shortIndices the one-byte indices they share
	 */
	private static List<Integer> chosen(Map<Integer, Integer> places, Set<Integer> read, long[] others,
			int shortIndices) {
		// Twice the bytes a one-byte index saves, one more or less where they are even.
		record Claim(@Nullable Integer constant, long weight) {
		}
		List<Claim> claims = new ArrayList<>();
		for (long n : others) {
			claims.add(new Claim(null, 2 * n));
		}
		Set<Integer> chosen = new HashSet<>();
		places.forEach((k, n) -> {
			int even = read.contains(k) ? 1 : -1;
			long saving = saving(k, n, 2);
			if (2 * saving + even > 0) {
				chosen.add(k);
			}
			claims.add(new Claim(k, 2 * (saving(k, n, 1) - Math.max(0, saving)) + even));
		});
		claims.sort(Comparator.comparingLong(Claim::weight).reversed());
		for (Claim claim : claims.subList(0, Math.clamp(shortIndices, 0, claims.size()))) {
			if (claim.constant() != null && claim.weight() > 0) {
				chosen.add(claim.constant());
			}
		}
		ToIntFunction<Integer> placesOf = k -> places.getOrDefault(k, 0);
		if (others.length == 0
				&& chosen.stream().mapToLong(k -> saving(k, placesOf.applyAsInt(k), 1)).sum() <= SECTION_BYTES) {
			return List.of();
		}
		return chosen.stream()
			.sorted(Comparator.comparingInt(placesOf).reversed().thenComparing(Comparator.naturalOrder()))
			.toList();
	}

	/** What a constant's global saves with an index of so many bytes. */
	private static long saving(int constant, int places, int index) {
		int box = 1 + WasmSections.sizeS(constant) + 2;
		return places * (box - 1L - index) - (GLOBAL_TYPE.length + box + 1);
	}

	private enum Kind {

		/** A box made where it is needed. */
		BOX,

		/** One read from its global. */
		READ,

		/** The index of another global. */
		INDEX

	}

	/**
	 * What the pass may write another way.
	 *
	 * @param start where it starts
	 * @param end where what follows it does
	 * @param kind what it is
	 * @param value the constant, or the index
	 */
	private record Site(int start, int end, Kind kind, int value) {
	}

	private static Site[] sites(byte[] code, int from, @Nullable Integer[] constants, IntPredicate unboxes) {
		List<Site> sites = new ArrayList<>();
		int[] starts = WasmSections.instructionStarts(code, from, true);
		for (int i = 0; i + 1 < starts.length; i++) {
			int op = code[starts[i]];
			int[] p = { starts[i] + 1 };
			if (op == Instruction.GET_GLOBAL || op == Instruction.SET_GLOBAL) {
				int global = WasmSections.readU(code, p);
				@Nullable Integer constant = constants[global];
				sites.add(constant != null ? new Site(starts[i], p[0], Kind.READ, constant)
						: new Site(starts[i] + 1, p[0], Kind.INDEX, global));
			}
			else if (op == Instruction.I32_CONST && WasmSections.isBoxing(code, starts[i + 1])
					&& !isUnboxed(code, starts[i + 2], unboxes)) {
				sites.add(new Site(starts[i], starts[i + 2], Kind.BOX, WasmSections.readS(code, p)));
			}
		}
		return sites.toArray(Site[]::new);
	}

	/** Whether the instruction behind a box is the call of a function that unboxes it. */
	private static boolean isUnboxed(byte[] code, int behind, IntPredicate unboxes) {
		return (code[behind] == Instruction.CALL || code[behind] == Instruction.RETURN_CALL)
				&& unboxes.test(WasmSections.readU(code, new int[] { behind + 1 }));
	}

	/** The functions a module defines that take an argument. */
	private static IntPredicate takesArguments(List<Section> sections) {
		@Nullable Section typeSec = WasmSections.find(sections, SEC_TYPE);
		@Nullable Section functionSec = WasmSections.find(sections, SEC_FUNCTION);
		if (typeSec == null || functionSec == null) {
			return f -> false;
		}
		TypeSection types = WasmCodeModel.parseTypeSection(typeSec.payload());
		int[] typeOf = WasmSections.functionTypes(sections);
		int imported = typeOf.length - WasmSections.parseFunctionSection(functionSec.payload()).length;
		return f -> f >= imported && !types.func(typeOf[f]).params().isEmpty();
	}

	private static byte[] rewrite(byte[] code, Site[] sites, int[] remap, Map<Integer, Integer> globalOf) {
		if (sites.length == 0) {
			return code;
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(code.length);
		int copied = 0;
		for (Site site : sites) {
			out.write(code, copied, site.start() - copied);
			copied = site.end();
			if (site.kind() == Kind.INDEX) {
				WasmSections.writeU(out, remap[site.value()]);
				continue;
			}
			@Nullable Integer global = globalOf.get(site.value());
			if (global == null) {
				writeBox(out, site.value());
			}
			else {
				out.write(Instruction.GET_GLOBAL);
				WasmSections.writeU(out, global);
			}
		}
		out.write(code, copied, code.length - copied);
		return out.toByteArray();
	}

	private static void writeBox(ByteArrayOutputStream out, int constant) {
		out.write(Instruction.I32_CONST);
		WasmSections.writeS(out, constant);
		out.write(Instruction.GC_PREFIX);
		out.write(Instruction.I31_REF_NEW);
	}

	/** The constant a global is the box of; null for any other global. */
	private static @Nullable Integer constant(byte[] payload, GlobalEntry global) {
		int initializer = global.start() + GLOBAL_TYPE.length;
		if (!Arrays.equals(payload, global.start(), initializer, GLOBAL_TYPE, 0, GLOBAL_TYPE.length)
				|| payload[initializer] != Instruction.I32_CONST) {
			return null;
		}
		int[] p = { initializer + 1 };
		int constant = WasmSections.readS(payload, p);
		return WasmSections.isBoxing(payload, p[0]) && p[0] + 3 == global.end() ? constant : null;
	}

	private static int firstInstruction(byte[] body) {
		int[] p = { 0 };
		int groups = WasmSections.readU(body, p);
		for (int i = 0; i < groups; i++) {
			WasmSections.readU(body, p);
			WasmSections.skipValType(body, p);
		}
		return p[0];
	}

}
