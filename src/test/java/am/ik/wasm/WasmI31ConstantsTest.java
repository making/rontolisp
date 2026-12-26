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
 * The boxed fixnum constants of a module: one whose places pay for an immutable
 * {@code (ref i31)} global is made once there and read with {@code global.get}, one
 * needed too rarely is made where it is needed, its global gone if it had one, and the
 * module answers what it did.
 */
class WasmI31ConstantsTest {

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
		}, List.of(WasmI31ConstantsTest::hundred));

		byte[] hoisted = WasmI31Constants.hoist(module);

		// The constant's global stands in front of the module's own; the argument is
		// left to WasmI31Arguments.
		assertThat(places(hoisted)).containsExactly("get 0", "get 0", "get 0", "get 0", "get 0", "box 9", "box 9",
				"box 9", "box 9", "box 11", "box 9", "get 1");
		assertThat(globals(hoisted)).containsExactly("64 6c 00 41 05 fb 1c 0b", "7f 00 41 e4 00 0b");
		assertThat(hoisted).hasSizeLessThan(module.length);

		byte[] settled = WasmI31Constants.settle(hoisted);

		assertThat(places(settled)).containsExactly("get 0", "get 0", "get 0", "get 0", "get 0", "get 1", "get 1",
				"get 1", "get 1", "box 11", "get 1", "get 2");
		assertThat(globals(settled)).containsExactly("64 6c 00 41 05 fb 1c 0b", "64 6c 00 41 09 fb 1c 0b",
				"7f 00 41 e4 00 0b");
		assertThat(settled).hasSizeLessThan(hoisted.length);
		assertAnswerAlike(module, hoisted, settled);
		// In a module of no global the section stands behind the tags', in front of the
		// exports'.
		byte[] first = WasmI31Constants.hoist(module(-1, w -> boxes(w, 5, 5, 5, 5, 5, 5, 5), List.of()));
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

		byte[] settled = WasmI31Constants.settle(module);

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
		byte[] none = WasmI31Constants.settle(module(-1, w -> {
			w.write(Instruction.GET_GLOBAL, 0);
			add(w);
		}, List.of(boxed(1000))));
		assertThat(places(none)).containsExactly("box 1000");
		assertThat(WasmSections.find(WasmSections.parseSections(none), 6)).isNull();
		validate(none);
	}

	@Test
	void aModuleNoConstantMovesInIsReturnedAsItIs() {
		// Four places take the bytes of a global and its four reads: written out they
		// stay written out, read they stay reads.
		byte[] written = module(-1, w -> boxes(w, 5, 9, 9, 9, 9, 11), List.of(WasmI31ConstantsTest::hundred));
		byte[] read = module(-1, w -> {
			for (int i = 0; i < 4; i++) {
				w.write(Instruction.GET_GLOBAL, 0);
				add(w);
			}
		}, List.of(boxed(9), WasmI31ConstantsTest::hundred));
		// The first global of a module brings its section.
		byte[] first = module(-1, w -> boxes(w, 5, 5, 5, 5, 5), List.of());
		for (byte[] module : List.of(written, read, first, crowded(5, 5, 5, 5, 5))) {
			assertThat(WasmI31Constants.hoist(module)).isSameAs(module);
			assertThat(WasmI31Constants.settle(module)).isSameAs(module);
		}
		// Six places save more by a one-byte index than the three of another global.
		byte[] six = crowded(5, 5, 5, 5, 5, 5);
		assertThat(WasmIndexOrder.reorder(WasmI31Constants.settle(six)).module())
			.hasSizeLessThan(WasmIndexOrder.reorder(six).module().length);
	}

	// A module whose one-byte indices are all taken, by globals named three times each.
	private static byte[] crowded(int... constants) {
		return module(-1, w -> {
			for (int i = 0; i < 3 * 128; i++) {
				w.write(Instruction.GET_GLOBAL, i % 128, Instruction.I32_ADD);
			}
			boxes(w, constants);
		}, Collections.nCopies(128, WasmI31ConstantsTest::hundred));
	}

	// Function 0, () -> i32, exported as main: the sum the body adds to. Function 1: the
	// number in the i31 it takes. Tag 0: of type 2, () -> ().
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
				.addFunc(new Type[] {}, new Type[] {}))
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

	private static void hundred(WasmWriter w) {
		w.write(Type.I32, Mutability.CONST, Instruction.I32_CONST).writeSignedLeb128(100).write(Instruction.END);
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

	// The reads of a global and the boxes of function 0, in their order.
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
