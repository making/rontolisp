package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import am.ik.wasm.WasmCodeModel.Instr;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The calls that box a function's last argument passing the {@code i32}, on a
 * hand-assembled module: a callee every call of which boxes it takes the {@code i32}
 * itself, one called otherwise too gets a copy that does or -- where the copy does not
 * pay and a hop is allowed -- a stub, and the module answers what it did.
 */
class WasmI31ArgumentsTest {

	@TempDir
	Path tempDir;

	// 0: (eqref) -> i32, 1: () -> i32, 2: (i32, eqref) -> i32, 3: (i32) -> i32,
	// 4: (i32, i32) -> i32.
	private static final Consumer<TypeDef> TYPES = types -> types
		.addFunc(new Type[] { Type.EQ }, new Type[] { Type.I32 })
		.addFunc(new Type[] {}, new Type[] { Type.I32 })
		.addFunc(new Type[] { Type.I32, Type.EQ }, new Type[] { Type.I32 })
		.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 })
		.addFunc(new Type[] { Type.I32, Type.I32 }, new Type[] { Type.I32 });

	@Test
	void theCallsThatBoxAnArgumentPassTheI32() throws Exception {
		// 0: x * 3, every call boxing x. 1: a + x, 2 and 3: a longer sum of a and x, each
		// called once with a value no call boxes. 4: the export, calling each.
		byte[] g = body(w -> {
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(5);
			box(w);
			op(w, Instruction.SET_LOCAL, 0);
			constant(w, 0);
			for (int i = 1; i <= 6; i++) {
				constant(w, i);
				box(w);
				op(w, Instruction.CALL, 0);
				w.write(Instruction.I32_ADD);
			}
			for (int f = 1; f <= 3; f++) {
				for (int i = 1; i <= 14; i++) {
					constant(w, i);
					constant(w, i * f);
					box(w);
					op(w, Instruction.CALL, f);
					w.write(Instruction.I32_ADD);
				}
				constant(w, f);
				op(w, Instruction.GET_LOCAL, 0);
				op(w, Instruction.CALL, f);
				w.write(Instruction.I32_ADD);
			}
		});
		byte[] module = module(List.of(times3(), plus(0), plus(4), plus(4), g));

		byte[] out = WasmI31Arguments.unbox(module, f -> f == 2);

		validate(out);
		// 0 takes the i32 and boxes it where it reads it; 1's boxed calls call its copy
		// at
		// 5, 2's its stub at 6; 3, whose copy does not pay and which allows no hop, keeps
		// them.
		assertThat(functionTypes(out)).containsExactly(3, 2, 2, 2, 1, 4, 4);
		assertThat(code(out, 0)).containsExactly("20 0", "fb 1c", "fb 16", "fb 1d", "41 3", "6c", "0b");
		assertThat(code(out, 5)).containsExactly("20 0", "20 1", "fb 1c", "fb 16", "fb 1d", "6a", "0b");
		assertThat(code(out, 6)).containsExactly("20 0", "20 1", "fb 1c", "12 2", "0b");
		assertThat(code(out, 1)).isEqualTo(code(module, 1));
		assertThat(code(out, 3)).isEqualTo(code(module, 3));
		List<String> calls = code(out, 4).stream().filter(s -> s.startsWith("10 ")).toList();
		assertThat(calls).containsExactlyElementsOf(callsOf(6, "10 0", "10 5", "10 1", "10 6", "10 2", "10 3", "10 3"));
		assertThat(code(out, 4).stream().filter("fb 1c"::equals)).hasSize(1 + 14);
		@Nullable String answer = invoke(module, "g");
		if (answer != null) {
			assertThat(invoke(out, "g")).isEqualTo(answer);
		}
	}

	// The calls the export makes, in order: six of 0, then for each other callee its
	// fourteen boxed calls' target and its other call.
	private static List<String> callsOf(int first, String zero, String... rest) {
		List<String> out = new ArrayList<>();
		for (int i = 0; i < first; i++) {
			out.add(zero);
		}
		for (int k = 0; k < rest.length; k += 2) {
			for (int i = 0; i < 14; i++) {
				out.add(rest[k]);
			}
			out.add(rest[k + 1]);
		}
		return out;
	}

	// x * 3.
	private static byte[] times3() {
		return body(w -> {
			op(w, Instruction.GET_LOCAL, 0);
			unboxI31(w);
			constant(w, 3);
			w.write(Instruction.I32_MUL);
		});
	}

	// a + x, then `terms` more constants mixed in.
	private static byte[] plus(int terms) {
		return body(w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.GET_LOCAL, 1);
			unboxI31(w);
			w.write(Instruction.I32_ADD);
			for (int t = 0; t < terms; t++) {
				constant(w, 1000 + t);
				w.write(Instruction.I32_MUL);
				constant(w, 77 + t);
				w.write(Instruction.I32_XOR);
			}
		});
	}

	private static byte[] module(List<byte[]> bodies) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm").writeLittleEndian4(1).writeTypeSection(TYPES).writeFunction(functions -> {
			for (int t : new int[] { 0, 2, 2, 2, 1 }) {
				functions.addFunction(t);
			}
		}).writeExport(ex -> ex.addExport("g", ExternalKind.FUNCTION, 4)).writeCode(code -> {
			for (byte[] body : bodies) {
				code.addFunction(body);
			}
		});
		return out.toByteArray();
	}

	// The export's one local holds the value no call boxes.
	private static byte[] body(Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write(1);
		w.write(1);
		w.write(Type.EQ.code());
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	private static void box(WasmWriter w) {
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
	}

	private static void unboxI31(WasmWriter w) {
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(0x6C); // i31
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
	}

	private static void op(WasmWriter w, int opcode, int immediate) {
		w.write(opcode);
		w.writeUnsignedLeb128(immediate);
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
			boolean immediate = in.op == Instruction.GET_LOCAL || in.op == Instruction.I32_CONST
					|| in.op == Instruction.CALL || in.op == Instruction.RETURN_CALL;
			out.add(in.sub >= 0 ? String.format("%02x %x", in.op, in.sub)
					: immediate ? String.format("%02x %d", in.op, in.a) : String.format("%02x", in.op));
		}
		return out;
	}

	private static int[] functionTypes(byte[] module) {
		return WasmSections.parseFunctionSection(
				Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(module), 3)).payload());
	}

	private void validate(byte[] module) throws IOException, InterruptedException {
		if (!onPath("wasm-tools")) {
			return;
		}
		Path file = this.tempDir.resolve("unboxed.wasm");
		Files.write(file, module);
		Process process = new ProcessBuilder("wasm-tools", "validate", file.toString()).redirectErrorStream(true)
			.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor()).as("wasm-tools validate failed:%n%s", output).isZero();
	}

	// What the export answers under wasmtime, or null without one on the PATH.
	private @Nullable String invoke(byte[] module, String export) throws IOException, InterruptedException {
		if (!onPath("wasmtime")) {
			return null;
		}
		Path file = this.tempDir.resolve("run.wasm");
		Files.write(file, module);
		// stderr stays separate: wasmtime warns there that --invoke is experimental.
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
