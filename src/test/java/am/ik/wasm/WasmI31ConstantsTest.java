package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import am.ik.wasm.WasmCodeModel.Instr;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Boxed fixnum constants the module builds over and over: a constant whose uses pay for
 * an immutable {@code (ref i31)} global is built once there and read with
 * {@code global.get}, one used too rarely is left as it was, and the module answers what
 * it did.
 */
class WasmI31ConstantsTest {

	@TempDir
	Path tempDir;

	@Test
	void aRepeatedConstantIsOneImmutableGlobalAndARareOneIsLeftAlone() throws Exception {
		byte[] module = module(body(5, 5, 5, 5, 5, 9));

		byte[] out = WasmI31Constants.hoist(module);

		validate(out);
		List<WasmSections.Section> sections = WasmSections.parseSections(out);
		List<WasmSections.GlobalEntry> globals = WasmSections
			.scanGlobalEntries(Objects.requireNonNull(WasmSections.find(sections, 6)).payload());
		assertThat(globals).hasSize(2);
		// The existing global stays; the box of 5 follows it, the (ref i31) immutable
		// global initialized with the two instructions the sites built.
		List<String> added = code(out, 0).stream().filter(s -> s.startsWith("23 ") || s.startsWith("41 ")).toList();
		assertThat(added).containsExactly("23 1", "23 1", "23 1", "23 1", "23 1", "41 9", "41 7");
		assertThat(out).hasSizeLessThan(module.length);
		@Nullable String answer = invoke(module, "main");
		if (answer != null) {
			assertThat(invoke(out, "main")).isEqualTo(answer);
		}
		// In a module of no global the section stands behind the tags', in front of the
		// exports'.
		byte[] first = WasmI31Constants.hoist(module(body(5, 5, 5, 5, 5, 5, 5), false));
		assertThat(WasmSections.parseSections(first).stream().map(WasmSections.Section::id)).containsExactly(1, 3, 13,
				6, 7, 10);
		validate(first);
	}

	@Test
	void aModuleNoConstantPaysForIsReturnedAsItIs() {
		byte[] module = module(body(5, 9, 11));
		assertThat(WasmI31Constants.hoist(module)).isSameAs(module);
	}

	// One exported () -> i32: each constant boxed and dropped, then 7 answered.
	private static byte[] body(int... constants) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write(0);
		for (int k : constants) {
			constant(w, k);
			w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
			w.write(Instruction.DROP);
		}
		constant(w, 7);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	private static byte[] module(byte[] body) {
		return module(body, true);
	}

	// Type 0: () -> i32, type 1: () -> (). Function 0: the body. Tag 0: of type 1. Global
	// 0, if any: a mutable i32.
	private static byte[] module(byte[] body, boolean global) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types.addFunc(new Type[] {}, new Type[] { Type.I32 })
				.addFunc(new Type[] {}, new Type[] {}))
			.writeFunction(functions -> functions.addFunction(0))
			.writeTagSection(tags -> tags.addTag(1));
		if (global) {
			w.writeGlobal(globals -> globals.add(init -> {
				init.write(Type.I32);
				init.write(Mutability.VAR.code());
				init.write(Instruction.I32_CONST);
				init.writeSignedLeb128(0);
				init.write(Instruction.END);
			}));
		}
		w.writeExport(ex -> ex.addExport("main", ExternalKind.FUNCTION, 0)).writeCode(code -> code.addFunction(body));
		return out.toByteArray();
	}

	private static void constant(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

	private static List<String> code(byte[] module, int definedIndex) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		WasmCodeModel.TypeSection types = WasmCodeModel
			.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, 1)).payload());
		byte[] entry = WasmSections.parseCodeEntries(Objects.requireNonNull(WasmSections.find(sections, 10)).payload())
			.get(definedIndex);
		List<String> out = new ArrayList<>();
		for (Instr in : WasmCodeModel.decode(entry, types).code()) {
			boolean immediate = in.op == Instruction.GET_GLOBAL || in.op == Instruction.I32_CONST
					|| in.op == Instruction.GET_LOCAL || in.op == Instruction.CALL || in.op == Instruction.RETURN_CALL;
			out.add(in.sub >= 0 ? String.format("%02x %x", in.op, in.sub)
					: immediate ? String.format("%02x %d", in.op, in.a) : String.format("%02x", in.op));
		}
		return out;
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
