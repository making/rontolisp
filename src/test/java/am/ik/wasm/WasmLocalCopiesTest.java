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
 * A top-level copy {@code local.get A; local.set B} of a local nothing else writes, from
 * a local nothing writes at all, whose reads all come after: the reads take A and the
 * copy goes. A copy inside a block, a read before it, a second write or a write of A
 * leaves it as it is.
 */
class WasmLocalCopiesTest {

	@TempDir
	Path tempDir;

	@Test
	void aTopLevelCopyIsGoneAndTheReadsTakeA() throws Exception {
		// (param i32) -> i32: B := A; then A + A (the reads of B, inside a block too).
		byte[] body = body(w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.SET_LOCAL, 1);
			w.write(Instruction.BLOCK);
			w.write(Type.I32.code());
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.END);
		});
		byte[] module = module(body);

		byte[] out = WasmLocalCopies.eliminate(module);

		validate(out);
		assertThat(code(out, 0)).containsExactly("02", "20 0", "20 0", "6a", "0b", "0b");
		assertThat(out.length).isLessThan(module.length);
		@Nullable String answer = invoke(module, "main", "41");
		if (answer != null) {
			assertThat(invoke(out, "main", "41")).isEqualTo(answer);
		}
	}

	@Test
	void aCopyThatDoesNotDominateItsReadsOrIsWrittenTwiceStays() {
		// B := A inside a block; a read of B before the copy; B written a second time;
		// A written after. None qualifies.
		byte[] body = body(w -> {
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.DROP);
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.SET_LOCAL, 2);
			op(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(1);
			w.write(Instruction.I32_ADD);
			op(w, Instruction.SET_LOCAL, 0);
			op(w, Instruction.GET_LOCAL, 2);
			w.write(Instruction.BLOCK);
			w.write(0x40);
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.SET_LOCAL, 3);
			op(w, Instruction.GET_LOCAL, 3);
			w.write(Instruction.DROP);
			w.write(Instruction.END);
		});
		byte[] module = module(body);
		assertThat(WasmLocalCopies.eliminate(module)).isSameAs(module);
	}

	private static byte[] body(java.util.function.Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		// Locals 1..3: i32.
		w.write(1);
		w.write(3);
		w.write(Type.I32.code());
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	// Type 0: (i32) -> i32.
	private static byte[] module(byte[] body) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 }))
			.writeFunction(functions -> functions.addFunction(0))
			.writeExport(ex -> ex.addExport("main", ExternalKind.FUNCTION, 0))
			.writeCode(code -> code.addFunction(body));
		return out.toByteArray();
	}

	private static void op(WasmWriter w, int opcode, int immediate) {
		w.write(opcode);
		w.writeUnsignedLeb128(immediate);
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
					|| in.op == Instruction.TEE_LOCAL || in.op == Instruction.I32_CONST;
			out.add(immediate ? String.format("%02x %d", in.op, in.a) : String.format("%02x", in.op));
		}
		return out;
	}

	private void validate(byte[] module) throws IOException, InterruptedException {
		if (!onPath("wasm-tools")) {
			return;
		}
		Path file = this.tempDir.resolve("copies.wasm");
		Files.write(file, module);
		Process process = new ProcessBuilder("wasm-tools", "validate", file.toString()).redirectErrorStream(true)
			.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor()).as("wasm-tools validate failed:%n%s", output).isZero();
	}

	private @Nullable String invoke(byte[] module, String export, String arg) throws IOException, InterruptedException {
		if (!onPath("wasmtime")) {
			return null;
		}
		Path file = this.tempDir.resolve("run.wasm");
		Files.write(file, module);
		Process run = new ProcessBuilder("wasmtime", "run", "--invoke", export, file.toString(), arg)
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
