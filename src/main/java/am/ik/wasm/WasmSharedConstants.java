package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntPredicate;
import java.util.function.ToIntFunction;
import java.util.stream.IntStream;

import am.ik.wasm.WasmCodeModel.TypeSection;
import am.ik.wasm.WasmSections.GlobalEntry;
import am.ik.wasm.WasmSections.Section;
import org.jspecify.annotations.Nullable;

/**
 * Where a module's constants are made: once, in an immutable global, each place that
 * needs one a {@code global.get} of it, where the places pay for the global; at every
 * place where they do not. A constant is a number one instruction pushes -- in a body, a
 * float an {@code i32} is by that and its conversion, where they are fewer bytes -- or a
 * boxed fixnum, {@code i32.const K; ref.i31}, adjacent. A {@code ref.i31} has no identity
 * ({@code ref.eq} compares the value it holds), so sharing one box per constant changes
 * nothing a program sees, and the initializer of another global needs a constant as a
 * body does.
 * <p>
 * The pass runs twice at every optimizing level. {@link #hoist} goes over the shaken
 * module, for the boxed constants alone, so that the passes behind it weigh a body by the
 * bytes it is going to have. Those take places of a constant away -- a function dropped,
 * a box unboxed by its reader, a run of instructions made one function -- and leave
 * arguments written out, so {@link #settle} asks again of the finished bodies, whose
 * numbers no pass reads any more. Both stand in front of a {@link WasmIndexOrder}, which
 * gives the globals the module names most the one-byte indices: a constant's takes one
 * where it saves more by it than the others would. Measured:
 * {@code .kb/optimize-dead-code-elimination.md}, "A constant once".
 */
public final class WasmSharedConstants {

	private static final int SEC_TYPE = 1;

	private static final int SEC_IMPORT = 2;

	private static final int SEC_FUNCTION = 3;

	private static final int SEC_GLOBAL = 6;

	private static final int SEC_EXPORT = 7;

	private static final int SEC_CODE = 10;

	/** What the global section of a module without one costs beside its entries. */
	private static final int SECTION_BYTES = 3;

	/** The indices one byte holds. */
	private static final int SHORT_INDICES = 128;

	private WasmSharedConstants() {
	}

	/**
	 * Gives each boxed constant that pays for one a global. A box in front of the call it
	 * is the last argument of stays: {@link WasmI31Arguments} unboxes it.
	 * @param module a core WASM module (the 8-byte header followed by sections)
	 * @return the module; the input itself when no constant moves
	 */
	public static byte[] hoist(byte[] module) {
		return place(module, EnumSet.of(Kind.BOX), true);
	}

	/**
	 * Gives each constant that pays for one a global, the arguments among its places, and
	 * writes the others out where they are needed, their globals gone.
	 * @param module a core WASM module whose constants no pass behind this one reads
	 * @param integers whether the integers count: an engine has one in the instruction
	 * that takes it, and loads a global's
	 * @return the module; the input itself when no constant moves
	 */
	public static byte[] settle(byte[] module, boolean integers) {
		return place(module, integers ? EnumSet.allOf(Kind.class) : EnumSet.of(Kind.BOX, Kind.F64, Kind.F32), false);
	}

	private static byte[] place(byte[] module, Set<Kind> kinds, boolean leaveArguments) {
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
		// The constant each global holds: null for any other, and for one that something
		// outside the module names.
		@Nullable Constant[] constants = new Constant[imported + globals.size()];
		for (int g = 0; g < globals.size(); g++) {
			constants[imported + g] = constant(payload, globals.get(g), kinds);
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
				sites[i] = sites(code[i], firstInstruction(code[i]), constants, kinds, unboxes);
				return;
			}
			GlobalEntry global = globals.get(g);
			code[i] = WasmSections.slice(payload, global.start(), global.end());
			sites[i] = constants[imported + g] != null ? new Site[0] : sites(code[i],
					WasmSections.initializer(payload, global) - global.start(), constants, kinds, unboxes);
		});
		long[] uses = new long[constants.length];
		Map<Constant, Places> places = new HashMap<>();
		Set<Constant> written = new HashSet<>();
		Set<Constant> read = new HashSet<>();
		boolean shortest = true;
		for (int i = 0; i < sites.length; i++) {
			for (Site site : sites[i]) {
				if (site.constant() == null) {
					uses[site.global()]++;
					continue;
				}
				boolean body = i < bodies.size();
				places.merge(site.constant(), body ? new Places(1, 0) : new Places(0, 1), Places::plus);
				(site.global() < 0 ? written : read).add(site.constant());
				shortest &= site.global() >= 0 || !body || site.end() - site.start() == site.constant().placed().length;
			}
		}
		List<Constant> chosen = chosen(places, read,
				IntStream.range(imported, uses.length)
					.filter(g -> constants[g] == null)
					.mapToLong(g -> uses[g])
					.toArray(),
				SHORT_INDICES - imported);
		if (shortest && Collections.disjoint(chosen, written) && chosen.containsAll(read)) {
			return module;
		}

		// The constants' globals in front of the others, whose initializers may read
		// them.
		Map<Constant, Integer> globalOf = new HashMap<>();
		int[] remap = IntStream.range(0, constants.length).toArray();
		int next = imported;
		for (Constant constant : chosen) {
			globalOf.put(constant, next++);
		}
		for (int g = imported; g < constants.length; g++) {
			remap[g] = constants[g] == null ? next++ : -1;
		}
		WasmParallel.forEach(code.length, WasmParallel.threads(),
				i -> code[i] = rewrite(code[i], sites[i], remap, globalOf, i < bodies.size()));
		ByteArrayOutputStream entries = new UnsynchronizedByteArrayOutputStream(payload.length);
		WasmSections.writeU(entries, next - imported);
		for (Constant constant : chosen) {
			WasmSections.writeRaw(entries, constant.kind().type);
			entries.write(Mutability.CONST.code());
			WasmSections.writeRaw(entries, constant.pushed());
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
	 * The constants worth a global, kind by kind, the one with the most places first:
	 * each that saves with an index of two bytes, and of the others each that takes a
	 * one-byte index, which go to the globals that save the most by one. A constant that
	 * costs the same either way stays as it is.
	 * @param places how often the module needs each constant
	 * @param read the constants that have a global
	 * @param others how often it names each of its other globals
	 * @param shortIndices the one-byte indices they share
	 */
	private static List<Constant> chosen(Map<Constant, Places> places, Set<Constant> read, long[] others,
			int shortIndices) {
		// What a one-byte index saves: a global that stands anyway a byte a use, a
		// constant that has none without one its places. Of two that save the same the
		// one that leaves the constants as they are comes first.
		record Claim(@Nullable Constant constant, long saving, int order) {
		}
		List<Claim> claims = new ArrayList<>();
		for (long n : others) {
			claims.add(new Claim(null, n, 1));
		}
		Set<Constant> chosen = new HashSet<>();
		new TreeMap<>(places).forEach((constant, n) -> {
			long even = read.contains(constant) ? 0 : 1;
			if (constant.saving(n, 2) >= even) {
				chosen.add(constant);
				claims.add(new Claim(null, n.count(), 1));
			}
			else if (constant.saving(n, 1) >= even) {
				claims.add(new Claim(constant, constant.saving(n, 1), read.contains(constant) ? 0 : 2));
			}
		});
		claims.sort(Comparator.comparingLong(Claim::saving).reversed().thenComparingInt(Claim::order));
		for (Claim claim : claims.subList(0, Math.clamp(shortIndices, 0, claims.size()))) {
			if (claim.constant() != null) {
				chosen.add(claim.constant());
			}
		}
		if (others.length == 0 && chosen.stream()
			.mapToLong(constant -> constant.saving(places.getOrDefault(constant, Places.NONE), 1))
			.sum() <= SECTION_BYTES) {
			return List.of();
		}
		ToIntFunction<Constant> placesOf = constant -> places.getOrDefault(constant, Places.NONE).count();
		return chosen.stream()
			.sorted(Comparator.comparing(Constant::kind)
				.thenComparing(Comparator.comparingInt(placesOf).reversed())
				.thenComparing(Comparator.naturalOrder()))
			.toList();
	}

	private enum Kind {

		/** A boxed fixnum. */
		BOX(0x64, 0x6C),

		F64(0x7C), F32(0x7D), I64(0x7E), I32(0x7F);

		/** The type of a global that holds one. */
		private final byte[] type;

		Kind(int... type) {
			this.type = new byte[type.length];
			for (int i = 0; i < type.length; i++) {
				this.type[i] = (byte) type[i];
			}
		}

	}

	/**
	 * How often a module needs a constant.
	 *
	 * @param bodies in its bodies
	 * @param initializers in the initializers of its other globals, which hold no
	 * conversion
	 */
	private record Places(int bodies, int initializers) {

		static final Places NONE = new Places(0, 0);

		Places plus(Places other) {
			return new Places(this.bodies + other.bodies, this.initializers + other.initializers);
		}

		int count() {
			return this.bodies + this.initializers;
		}

	}

	/**
	 * A constant.
	 *
	 * @param kind what it is
	 * @param push the instructions that push it, as an initializer takes it
	 */
	private record Constant(Kind kind, ByteBuffer push) implements Comparable<Constant> {

		/**
		 * The constant the instructions from one on push; null where they push none of
		 * these kinds.
		 */
		static @Nullable Constant at(byte[] code, int[] starts, int i, Set<Kind> kinds) {
			@Nullable Kind kind = switch (code[starts[i]]) {
				case Instruction.I32_CONST -> switch (code[starts[i + 1]] & 0xFF) {
					case Instruction.F64_CONVERT_S_I32 -> Kind.F64;
					case Instruction.F32_CONVERT_S_I32 -> Kind.F32;
					default -> WasmSections.isBoxing(code, starts[i + 1]) ? Kind.BOX : Kind.I32;
				};
				case Instruction.I64_CONST -> Kind.I64;
				case Instruction.F32_CONST -> Kind.F32;
				case Instruction.F64_CONST -> Kind.F64;
				default -> null;
			};
			if (kind == null || !kinds.contains(kind)) {
				return null;
			}
			if (code[starts[i]] == Instruction.I32_CONST && (kind == Kind.F64 || kind == Kind.F32)) {
				int whole = WasmSections.readS(code, new int[] { starts[i] + 1 });
				ByteBuffer push = ByteBuffer.allocate(kind == Kind.F64 ? 1 + Double.BYTES : 1 + Float.BYTES)
					.order(ByteOrder.LITTLE_ENDIAN);
				return new Constant(kind, (kind == Kind.F64 ? push.put((byte) Instruction.F64_CONST).putDouble(whole)
						: push.put((byte) Instruction.F32_CONST).putFloat(whole))
					.flip());
			}
			return new Constant(kind,
					ByteBuffer.wrap(WasmSections.slice(code, starts[i], starts[kind == Kind.BOX ? i + 2 : i + 1])));
		}

		/** What its global saves with an index of so many bytes. */
		long saving(Places places, int index) {
			return places.bodies() * (placed().length - 1L - index)
					+ places.initializers() * (pushed().length - 1L - index)
					- (this.kind.type.length + 1 + this.push.limit() + 1);
		}

		/** The instructions that push it, as an initializer takes it. */
		byte[] pushed() {
			return this.push.array();
		}

		/**
		 * The instructions that push it in a body: of a float an {@code i32} is, that and
		 * its conversion where they are fewer bytes.
		 */
		byte[] placed() {
			if (this.kind != Kind.F64 && this.kind != Kind.F32) {
				return pushed();
			}
			ByteBuffer number = this.push.duplicate().order(ByteOrder.LITTLE_ENDIAN);
			int whole;
			boolean exact;
			int conversion;
			if (this.kind == Kind.F64) {
				double value = number.getDouble(1);
				whole = (int) value;
				exact = Double.doubleToRawLongBits(whole) == Double.doubleToRawLongBits(value);
				conversion = Instruction.F64_CONVERT_S_I32;
			}
			else {
				float value = number.getFloat(1);
				whole = (int) value;
				exact = Float.floatToRawIntBits(whole) == Float.floatToRawIntBits(value);
				conversion = Instruction.F32_CONVERT_S_I32;
			}
			int bytes = 2 + WasmSections.sizeS(whole);
			if (!exact || bytes >= this.push.limit()) {
				return pushed();
			}
			ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(bytes);
			out.write(Instruction.I32_CONST);
			WasmSections.writeS(out, whole);
			out.write(conversion);
			return out.toByteArray();
		}

		@Override
		public int compareTo(Constant other) {
			int byKind = this.kind.compareTo(other.kind);
			return byKind != 0 ? byKind : this.push.compareTo(other.push);
		}

	}

	/**
	 * What the pass may write another way: a constant, pushed where it is needed or read
	 * from its global, or the index of another global.
	 *
	 * @param start where it starts
	 * @param end where what follows it does
	 * @param constant the constant; null for the index of another global
	 * @param global the global; negative for a constant pushed
	 */
	private record Site(int start, int end, @Nullable Constant constant, int global) {
	}

	private static Site[] sites(byte[] code, int from, @Nullable Constant[] constants, Set<Kind> kinds,
			IntPredicate unboxes) {
		List<Site> sites = new ArrayList<>();
		int[] starts = WasmSections.instructionStarts(code, from, true);
		for (int i = 0; i + 1 < starts.length; i++) {
			if (code[starts[i]] == Instruction.GET_GLOBAL || code[starts[i]] == Instruction.SET_GLOBAL) {
				int global = WasmSections.readU(code, new int[] { starts[i] + 1 });
				@Nullable Constant constant = constants[global];
				sites.add(new Site(constant == null ? starts[i] + 1 : starts[i], starts[i + 1], constant, global));
				continue;
			}
			@Nullable Constant constant = Constant.at(code, starts, i, kinds);
			if (constant != null) {
				// A box and a conversion are two instructions.
				int end = starts[code[starts[i]] == Instruction.I32_CONST && constant.kind() != Kind.I32 ? i + 2
						: i + 1];
				if (constant.kind() != Kind.BOX || !isUnboxed(code, end, unboxes)) {
					sites.add(new Site(starts[i], end, constant, -1));
				}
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

	private static byte[] rewrite(byte[] code, Site[] sites, int[] remap, Map<Constant, Integer> globalOf,
			boolean body) {
		if (sites.length == 0) {
			return code;
		}
		ByteArrayOutputStream out = new UnsynchronizedByteArrayOutputStream(code.length);
		int copied = 0;
		for (Site site : sites) {
			out.write(code, copied, site.start() - copied);
			copied = site.end();
			if (site.constant() == null) {
				WasmSections.writeU(out, remap[site.global()]);
				continue;
			}
			@Nullable Integer global = globalOf.get(site.constant());
			if (global == null) {
				WasmSections.writeRaw(out, body ? site.constant().placed() : site.constant().pushed());
			}
			else {
				out.write(Instruction.GET_GLOBAL);
				WasmSections.writeU(out, global);
			}
		}
		out.write(code, copied, code.length - copied);
		return out.toByteArray();
	}

	/** The constant of these kinds a global holds; null for any other global. */
	private static @Nullable Constant constant(byte[] payload, GlobalEntry global, Set<Kind> kinds) {
		int initializer = WasmSections.initializer(payload, global);
		byte[] code = WasmSections.slice(payload, initializer, global.end());
		@Nullable Constant constant = Constant.at(code, WasmSections.instructionStarts(code, 0, true), 0, kinds);
		if (constant == null || constant.push().limit() != code.length - 1
				|| payload[initializer - 1] != Mutability.CONST.code()) {
			return null;
		}
		byte[] type = constant.kind().type;
		return Arrays.equals(payload, global.start(), initializer - 1, type, 0, type.length) ? constant : null;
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
