package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import am.ik.wasm.WasmCodeModel.Instr;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The constants of a module: one whose places pay for an immutable global is made once
 * there and read with {@code global.get}, one needed too rarely is made where it is
 * needed, its global gone if it had one, and the module answers what it did.
 */
class WasmSharedConstantsTest {

	@TempDir
	Path tempDir;

	@Test
	void aConstantIsAGlobalWhereItsPlacesPayForOne() throws Exception {
		// Five places pay for a constant of one byte. The fifth of 9 is the argument of
		// a call.
		byte[] module = module(-1, w -> {
			boxes(w, 5, 5, 5, 5, 5, 9, 9, 9, 9, 11);
			box(w, 9);
			w.write(Instruction.CALL, 1, Instruction.I32_ADD);
			w.write(Instruction.GET_GLOBAL, 0, Instruction.I32_ADD);
		}, List.of(WasmSharedConstantsTest::one));

		byte[] hoisted = WasmSharedConstants.hoist(module);

		// The constant's global stands in front of the module's own; the argument is
		// left to WasmI31Arguments.
		assertThat(places(hoisted)).containsExactly("get 0", "get 0", "get 0", "get 0", "get 0", "box 9", "box 9",
				"box 9", "box 9", "box 11", "box 9", "get 1");
		assertThat(globals(hoisted)).containsExactly("64 6c 00 41 05 fb 1c 0b", "7f 01 41 01 0b");
		assertThat(hoisted).hasSizeLessThan(module.length);

		byte[] settled = WasmSharedConstants.settle(hoisted, false);

		assertThat(places(settled)).containsExactly("get 0", "get 0", "get 0", "get 0", "get 0", "get 1", "get 1",
				"get 1", "get 1", "box 11", "get 1", "get 2");
		assertThat(globals(settled)).containsExactly("64 6c 00 41 05 fb 1c 0b", "64 6c 00 41 09 fb 1c 0b",
				"7f 01 41 01 0b");
		assertThat(settled).hasSizeLessThan(hoisted.length);
		assertAnswerAlike(module, hoisted, settled);
		// In a module of no global the section stands behind the tags', in front of the
		// exports'.
		byte[] first = WasmSharedConstants.hoist(module(-1, w -> boxes(w, 5, 5, 5, 5, 5, 5, 5), List.of()));
		assertThat(WasmSections.parseSections(first).stream().map(WasmSections.Section::id)).containsExactly(1, 3, 13,
				6, 7, 10);
		validate(first);
	}

	@Test
	void aGlobalWhosePlacesNoLongerPayIsWrittenOut() throws Exception {
		// Globals 0, 1 and 2 box 5, 1000 and, exported, 7; 3 and 4 hold 1000 and 5.
		byte[] module = module(2, w -> {
			for (int global : new int[] { 0, 0, 0, 0, 1, 2 }) {
				w.write(Instruction.GET_GLOBAL, global);
				add(w);
			}
			for (int global : new int[] { 3, 4 }) {
				w.write(Instruction.GET_GLOBAL, global, Instruction.GC_PREFIX, Instruction.REF_CAST, Type.I31);
				add(w);
			}
		}, List.of(boxed(5), boxed(1000), boxed(7),
				w -> w.write(Type.EQ, Mutability.CONST, Instruction.GET_GLOBAL, 1, Instruction.END), w -> {
					w.write(Type.EQ, Mutability.CONST);
					box(w, 5);
					w.write(Instruction.END);
				}));

		byte[] settled = WasmSharedConstants.settle(module, false);

		// 1000 has two places, an initializer's one of them; 5 has its fifth in one; the
		// box the export names is no constant's.
		assertThat(places(settled)).containsExactly("get 0", "get 0", "get 0", "get 0", "box 1000", "get 1", "get 2",
				"get 3");
		assertThat(globals(settled)).containsExactly("64 6c 00 41 05 fb 1c 0b", "64 6c 00 41 07 fb 1c 0b",
				"6d 00 41 e8 07 fb 1c 0b", "6d 00 23 00 0b");
		assertThat(WasmSections.exported(WasmSections.find(WasmSections.parseSections(settled), 7),
				WasmSections.KIND_GLOBAL))
			.containsExactly(1);
		assertThat(settled).hasSizeLessThan(module.length);
		assertAnswerAlike(module, settled);
		// With no global left the section goes.
		byte[] none = WasmSharedConstants.settle(module(-1, w -> {
			w.write(Instruction.GET_GLOBAL, 0);
			add(w);
		}, List.of(boxed(1000))), false);
		assertThat(places(none)).containsExactly("box 1000");
		assertThat(WasmSections.find(WasmSections.parseSections(none), 6)).isNull();
		validate(none);
	}

	@Test
	void aNumberIsAGlobalWhereItsPlacesPayForOne() throws Exception {
		// 474501's bytes end as a box's do.
		Consumer<WasmWriter> number = w -> w.write(Instruction.I32_CONST).writeSignedLeb128(474501);
		byte[] module = module(-1, w -> {
			for (int i = 0; i < 5; i++) {
				number.accept(w);
				w.write(Instruction.I32_ADD);
			}
			for (int i = 0; i < 2; i++) {
				w.write(Instruction.F64_CONST).writeF64(2.5);
				w.write(Instruction.F64_CONST).writeF64(0.5);
				w.write(Instruction.F64_MUL, Instruction.I32_TRUNC_S_F64, Instruction.I32_ADD);
			}
			// The first two are written as the i32 they are, converted, which is no
			// place of that i32's: 100000's four would pay for a global.
			for (double value : new double[] { 3, 100000, 100000, 100000, 100000, -0.0, 1L << 31 }) {
				w.write(Instruction.F64_CONST).writeF64(value);
				w.write(Instruction.F64_CONST).writeF64(0.5);
				w.write(Instruction.F64_MUL, Instruction.I32_TRUNC_S_F64, Instruction.I32_ADD);
			}
			w.write(Instruction.F32_CONST).writeF32(-3);
			w.write(Instruction.I32_TRUNC_S_F32, Instruction.I32_ADD);
			for (int i = 0; i < 4; i++) {
				w.write(Instruction.I64_CONST).writeSignedLeb128(1L << 40);
				w.write(Instruction.I64_CONST).writeSignedLeb128(38L);
				w.write(Instruction.I64_SHR_S, Instruction.I32_WRAP_I64, Instruction.I32_ADD);
			}
			boxes(w, 474501);
		}, List.of(w -> {
			w.write(Type.I32, Mutability.CONST);
			number.accept(w);
			w.write(Instruction.END);
		}, WasmSharedConstantsTest::one, w -> {
			// An initializer holds no conversion: here 7 takes nine bytes a place.
			w.writeRefType(false, 3).write(Mutability.CONST);
			w.write(Instruction.F64_CONST).writeF64(7).write(Instruction.F64_CONST).writeF64(7);
			w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_FIXED, 3, 2, Instruction.END);
		}));

		byte[] fast = WasmSharedConstants.settle(module, false);
		byte[] small = WasmSharedConstants.settle(module, true);

		String array = "64 03 00 23 02 23 02 fb 08 03 02 0b";
		assertThat(globals(fast)).containsExactly("7c 00 44 00 00 00 00 00 00 e0 3f 0b",
				"7c 00 44 00 00 00 00 00 00 04 40 0b", "7c 00 44 00 00 00 00 00 00 1c 40 0b", "7f 00 41 85 fb 1c 0b",
				"7f 01 41 01 0b", array);
		assertThat(globals(small)).containsExactly("7c 00 44 00 00 00 00 00 00 e0 3f 0b",
				"7c 00 44 00 00 00 00 00 00 04 40 0b", "7c 00 44 00 00 00 00 00 00 1c 40 0b",
				"7e 00 42 80 80 80 80 80 20 0b", "7f 00 41 85 fb 1c 0b", "7f 01 41 01 0b", array);
		assertThat(places(small)).containsExactly("get 4", "get 4", "get 4", "get 4", "get 4", "get 1", "get 0",
				"get 1", "get 0", "converted 3", "get 0", "converted 100000", "get 0", "converted 100000", "get 0",
				"converted 100000", "get 0", "converted 100000", "get 0", "get 0", "get 0", "converted -3", "get 3",
				"get 3", "get 3", "get 3", "box 474501");
		assertThat(WasmSharedConstants.settle(small, true)).isSameAs(small);
		assertThat(fast).hasSizeLessThan(module.length);
		assertThat(small).hasSizeLessThan(fast.length);
		assertAnswerAlike(module, fast, small);
	}

	@Test
	void aModuleNoConstantMovesInIsReturnedAsItIs() {
		// Four places take the bytes of a global and its four reads: written out they
		// stay written out, read they stay reads.
		byte[] written = module(-1, w -> boxes(w, 5, 9, 9, 9, 9, 11), List.of(WasmSharedConstantsTest::one));
		byte[] read = module(-1, w -> {
			for (int i = 0; i < 4; i++) {
				w.write(Instruction.GET_GLOBAL, 0);
				add(w);
			}
		}, List.of(boxed(9), WasmSharedConstantsTest::one));
		// The first global of a module brings its section.
		byte[] first = module(-1, w -> boxes(w, 5, 5, 5, 5, 5), List.of());
		// Every one-byte index is a global's that is named three times.
		byte[] crowded = crowded(128, 3, w -> boxes(w, 5, 5, 5, 5, 5), List.of());
		for (byte[] module : List.of(written, read, first, crowded)) {
			assertThat(WasmSharedConstants.hoist(module)).isSameAs(module);
			assertThat(WasmSharedConstants.settle(module, false)).isSameAs(module);
		}
	}

	@Test
	void aOneByteIndexGoesToTheGlobalThatSavesTheMostByIt() throws Exception {
		// Six places save four bytes by one, where another global's three uses save
		// three.
		byte[] six = crowded(128, 3, w -> boxes(w, 5, 5, 5, 5, 5, 5), List.of());
		assertThat(WasmIndexOrder.reorder(WasmSharedConstants.settle(six, false)).module())
			.hasSizeLessThan(WasmIndexOrder.reorder(six).module().length);
		// The last one is the box's, whose places save four by it; the number's save
		// five.
		byte[] last = crowded(127, 6, w -> {
			for (int i = 0; i < 6; i++) {
				w.write(Instruction.GET_GLOBAL, 127);
				add(w);
				w.write(Instruction.I32_CONST).writeSignedLeb128(474501).write(Instruction.I32_ADD);
			}
		}, List.of(boxed(5)));

		byte[] settled = WasmSharedConstants.settle(last, true);

		assertThat(globals(settled)).hasSize(128).startsWith("7f 00 41 85 fb 1c 0b");
		assertThat(places(settled)).filteredOn(place -> place.startsWith("box"))
			.containsExactlyElementsOf(Collections.nCopies(6, "box 5"));
		assertThat(settled).hasSize(last.length - 1);
		assertThat(WasmSharedConstants.settle(settled, true)).isSameAs(settled);
		assertAnswerAlike(last, settled);
	}

	// A module of so many globals, each named so often, and of some more.
	private static byte[] crowded(int count, int uses, Consumer<WasmWriter> body, List<Consumer<WasmWriter>> more) {
		List<Consumer<WasmWriter>> globals = new ArrayList<>(Collections.nCopies(count, WasmSharedConstantsTest::one));
		globals.addAll(more);
		return module(-1, w -> {
			for (int i = 0; i < uses * count; i++) {
				w.write(Instruction.GET_GLOBAL, i % count, Instruction.I32_ADD);
			}
			body.accept(w);
		}, globals);
	}

	// Function 0, () -> i32, exported as main: the sum the body adds to. Function 1: the
	// number in the i31 it takes. Tag 0: of type 2, () -> (). Type 3: an array of f64.
	private static byte[] module(int exported, Consumer<WasmWriter> body, List<Consumer<WasmWriter>> globals) {
		ByteArrayOutputStream main = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(main);
		w.write(0, Instruction.I32_CONST, 0);
		body.accept(w);
		w.write(Instruction.END);
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter module = new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types.addFunc(new Type[] {}, new Type[] { Type.I32 })
				.add(type -> type.write(Type.FUNC, 1).writeRefType(false, Type.I31).write(1, Type.I32))
				.addFunc(new Type[] {}, new Type[] {})
				.add(type -> type.write(Type.ARRAY_TYPE, Type.F64, Mutability.CONST)))
			.writeFunction(functions -> functions.addFunction(0).addFunction(1))
			.writeTagSection(tags -> tags.addTag(2));
		if (!globals.isEmpty()) {
			module.writeGlobal(section -> globals.forEach(section::add));
		}
		module.writeExport(exports -> {
			exports.addExport("main", ExternalKind.FUNCTION, 0);
			if (exported >= 0) {
				exports.addExport("exported", ExternalKind.GLOBAL, exported);
			}
		})
			.writeCode(code -> code.addFunction(main.toByteArray())
				.addFunction(new byte[] { 0, Instruction.GET_LOCAL, 0, (byte) Instruction.GC_PREFIX,
						Instruction.I31_GET_S, Instruction.END }));
		return out.toByteArray();
	}

	private static void one(WasmWriter w) {
		w.write(Type.I32, Mutability.VAR, Instruction.I32_CONST, 1, Instruction.END);
	}

	private static Consumer<WasmWriter> boxed(int value) {
		return w -> {
			w.writeRefType(false, Type.I31).write(Mutability.CONST);
			box(w, value);
			w.write(Instruction.END);
		};
	}

	private static void boxes(WasmWriter w, int... values) {
		for (int value : values) {
			box(w, value);
			add(w);
		}
	}

	private static void box(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST).writeSignedLeb128(value).write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
	}

	private static void add(WasmWriter w) {
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S, Instruction.I32_ADD);
	}

	// The reads of a global, the boxes and the converted integers of function 0, in their
	// order.
	private static List<String> places(byte[] module) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		WasmCodeModel.TypeSection types = WasmCodeModel
			.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, 1)).payload());
		byte[] entry = WasmSections.parseCodeEntries(Objects.requireNonNull(WasmSections.find(sections, 10)).payload())
			.get(0);
		List<Instr> code = WasmCodeModel.decode(entry, types).code();
		List<String> places = new ArrayList<>();
		for (int i = 0; i < code.size(); i++) {
			Instr in = code.get(i);
			if (in.op == Instruction.GET_GLOBAL) {
				places.add("get " + in.a);
			}
			else if (in.op == Instruction.GC_PREFIX && in.sub == Instruction.I31_REF_NEW) {
				places.add("box " + code.get(i - 1).a);
			}
			else if (in.op == Instruction.F64_CONVERT_S_I32 || in.op == Instruction.F32_CONVERT_S_I32) {
				places.add("converted " + code.get(i - 1).a);
			}
		}
		return places;
	}

	private static List<String> globals(byte[] module) {
		byte[] payload = Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(module), 6)).payload();
		return WasmSections.scanGlobalEntries(payload)
			.stream()
			.map(e -> HexFormat.ofDelimiter(" ").formatHex(payload, e.start(), e.end()))
			.toList();
	}

	private void assertAnswerAlike(byte[] module, byte[]... rewritten) throws IOException, InterruptedException {
		@Nullable String answer = invoke(module, "main");
		for (byte[] each : rewritten) {
			validate(each);
			assertThat(invoke(each, "main")).isEqualTo(answer);
		}
	}

	private void validate(byte[] module) throws IOException, InterruptedException {
		if (!onPath("wasm-tools")) {
			return;
		}
		Path file = this.tempDir.resolve("hoisted.wasm");
		Files.write(file, module);
		Process process = new ProcessBuilder("wasm-tools", "validate", file.toString()).redirectErrorStream(true)
			.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor()).as("wasm-tools validate failed:%n%s", output).isZero();
	}

	private @Nullable String invoke(byte[] module, String export) throws IOException, InterruptedException {
		if (!onPath("wasmtime")) {
			return null;
		}
		Path file = this.tempDir.resolve("run.wasm");
		Files.write(file, module);
		Process run = new ProcessBuilder("wasmtime", "run", "-W", "gc=y,function-references=y", "--invoke", export,
				file.toString())
			.redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null")))
			.start();
		String stdout = new String(run.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		String stderr = new String(run.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(run.waitFor()).as("wasmtime run failed:%n%s", stderr).isZero();
		return stdout.trim();
	}

	private static boolean onPath(String command) {
		String path = System.getenv("PATH");
		if (path == null) {
			return false;
		}
		for (String dir : path.split(java.io.File.pathSeparator)) {
			if (Files.isExecutable(Path.of(dir, command))) {
				return true;
			}
		}
		return false;
	}

}
