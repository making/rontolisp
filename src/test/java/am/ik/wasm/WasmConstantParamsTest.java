package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

import am.ik.wasm.WasmCodeModel.Instr;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Functions the same but for their integer constants as one body taking those constants,
 * on a hand-assembled module: an exported member is a stub, the others go with each call
 * pushing their constants, callers that leaves the same but for a constant merge in the
 * next round, a dispatcher's callee is a stub, and the module answers what it did.
 */
class WasmConstantParamsTest {

	@TempDir
	Path tempDir;

	// Type 0: (i32) -> i32; type 1: () -> i32.
	private static final Consumer<TypeDef> TYPES = types -> types
		.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 })
		.addFunc(new Type[] {}, new Type[] { Type.I32 });

	@Test
	void functionsTheSameButForAConstantShareOneBody() throws Exception {
		// 0, 1, 2, 6: (n * K)^2 + 7 through a local of their own, K 3, 5, 300 and 9. 0 is
		// exported, 6 kept. 3, 4: ((f(n) + 11) * n) xor 13 with f 1 and 2, the same once
		// the calls of 1 and 2 push their K. 5: the export calling 0, 3, 4 and 6.
		byte[] g = body(0, w -> {
			constant(w, 2);
			op(w, Instruction.CALL, 0);
			constant(w, 3);
			op(w, Instruction.CALL, 3);
			w.write(Instruction.I32_ADD);
			constant(w, 4);
			op(w, Instruction.CALL, 4);
			w.write(Instruction.I32_ADD);
			constant(w, 6);
			op(w, Instruction.CALL, 6);
			w.write(Instruction.I32_ADD);
		});
		byte[] module = module(new int[] { 0, 0, 0, 0, 0, 1, 0 },
				List.of(scaled(3), scaled(5), scaled(300), caller(1), caller(2), g, scaled(9)), Map.of("f", 0, "g", 5));

		WasmConstantParams.Merged merged = WasmConstantParams.merge(module, f -> f == 6);

		// The first round's body for 0, 1 and 2 at 7, the second's for 3 and 4 at 8.
		assertThat(merged.members()).isDeepEqualTo(new int[][] { { 0, 1, 2 }, { 3, 4 } });
		byte[] out = merged.module();
		validate(out);
		assertThat(functionTypes(out)).containsExactly(0, 0, 0, 0, 0, 1, 0, 2, 2);
		assertThat(code(out, 0)).containsExactly("20 0", "41 3", "12 7", "0b");
		assertThat(code(out, 7)).containsExactly("20 0", "20 1", "6c", "21 2", "20 2", "20 2", "6c", "41 7", "6a",
				"0b");
		assertThat(code(out, 8)).containsExactly("20 0", "20 1", "10 7", "41 11", "6a", "20 0", "6c", "41 13", "73",
				"0b");
		assertThat(code(out, 5)).containsExactly("41 2", "10 0", "41 3", "41 5", "10 8", "6a", "41 4", "41 300", "10 8",
				"6a", "41 6", "10 6", "6a", "0b");
		assertThat(code(out, 6)).isEqualTo(code(module, 6));
		// The shake drops what no call names any more: 1, 2, 3 and 4.
		byte[] shaken = WasmTreeShaker.shake(out);
		assertThat(functionTypes(shaken)).hasSize(5);
		assertThat(shaken.length).isLessThan(module.length);
		@Nullable String answer = invoke(module, "g");
		if (answer != null) {
			assertThat(invoke(shaken, "g")).isEqualTo(answer).isEqualTo("5763759");
		}

		// A dispatcher's callee is a slot of the finished module's table: 1 is a stub
		// for the call in 3, where 2 is gone, 4 pushing its constant.
		WasmConstantParams.Merged tabled = WasmConstantParams.merge(module, f -> f == 6, new int[] { 3 });
		assertThat(tabled.members()).isDeepEqualTo(new int[][] { { 0, 1, 2 } });
		assertThat(code(tabled.module(), 1)).containsExactly("20 0", "41 5", "12 7", "0b");
		assertThat(code(tabled.module(), 3)).isEqualTo(code(module, 3));
		assertThat(code(tabled.module(), 4)).startsWith("20 0", "41 300", "10 7");
	}

	@Test
	void theMergeIsTheSameWhateverThreadsRunIt() {
		byte[] module = module(new int[] { 0, 0, 0, 0, 0, 1, 0 },
				List.of(scaled(3), scaled(5), scaled(300), caller(1), caller(2), scaled(11), scaled(9)),
				Map.of("f", 0, "g", 5));
		WasmConstantParams.Merged one = WasmConstantParams.merge(module, f -> f == 6, new int[0], 1);
		for (int threads : new int[] { 2, 3, 8 }) {
			WasmConstantParams.Merged merged = WasmConstantParams.merge(module, f -> f == 6, new int[0], threads);
			assertThat(merged.members()).isDeepEqualTo(one.members());
			assertThat(merged.module()).isEqualTo(one.module());
		}
	}

	// (n * K)^2 + 7, the product held in a local.
	private static byte[] scaled(int k) {
		return body(1, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			constant(w, k);
			w.write(Instruction.I32_MUL);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.I32_MUL);
			constant(w, 7);
			w.write(Instruction.I32_ADD);
		});
	}

	// ((f(n) + 11) * n) xor 13.
	private static byte[] caller(int f) {
		return body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.CALL, f);
			constant(w, 11);
			w.write(Instruction.I32_ADD);
			op(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.I32_MUL);
			constant(w, 13);
			w.write(Instruction.I32_XOR);
		});
	}

	private static byte[] module(int[] funcTypes, List<byte[]> bodies, Map<String, Integer> exports) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm").writeLittleEndian4(1).writeTypeSection(TYPES).writeFunction(functions -> {
			for (int t : funcTypes) {
				functions.addFunction(t);
			}
		})
			.writeExport(ex -> exports.forEach((name, index) -> ex.addExport(name, ExternalKind.FUNCTION, index)))
			.writeCode(code -> {
				for (byte[] body : bodies) {
					code.addFunction(body);
				}
			});
		return out.toByteArray();
	}

	private static byte[] body(int i32Locals, Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		if (i32Locals == 0) {
			w.write(0);
		}
		else {
			w.write(1);
			w.write(i32Locals);
			w.write(Type.I32);
		}
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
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
			boolean immediate = in.op == Instruction.GET_LOCAL || in.op == Instruction.SET_LOCAL
					|| in.op == Instruction.I32_CONST || in.op == Instruction.CALL || in.op == Instruction.RETURN_CALL;
			out.add(immediate ? String.format("%02x %d", in.op, in.a) : String.format("%02x", in.op));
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
		Path file = this.tempDir.resolve("merged.wasm");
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
		Process run = new ProcessBuilder("wasmtime", "run", "--invoke", export, file.toString())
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
