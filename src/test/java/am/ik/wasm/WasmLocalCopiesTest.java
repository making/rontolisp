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
 * A copy {@code local.get A; local.set B} of a local nothing else writes, from a local
 * nothing writes at all, whose reads the copy dominates -- at the top level, in a block
 * or a loop (a back edge passes the copy again) -- goes and the reads take A; one by
 * {@code local.tee B} leaves its {@code local.get A}, whose value it kept. A copy a path
 * to a read can bypass (a read before it, a read in another arm of an {@code if}, a read
 * after a loop's copy on its first pass before it, an exception thrown before it inside
 * the {@code try_table}), a second write or a write of A leaves it as it is.
 */
class WasmLocalCopiesTest {

	@TempDir
	Path tempDir;

	@Test
	void aCopyThatDominatesItsReadsIsGoneAndTheReadsTakeA() throws Exception {
		// (param i32) -> i32: B := A at the top level, C := A inside a block and D := A
		// there with the value kept, each read only after its copy; A + B + C + D = 4A.
		byte[] body = body(w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.SET_LOCAL, 1);
			w.write(Instruction.BLOCK);
			w.write(Type.I32.code());
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.SET_LOCAL, 2);
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.TEE_LOCAL, 3);
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.I32_ADD);
			op(w, Instruction.GET_LOCAL, 2);
			w.write(Instruction.I32_ADD);
			op(w, Instruction.GET_LOCAL, 3);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.END);
		});
		byte[] module = module(body);

		byte[] out = WasmLocalCopies.eliminate(module);

		validate(out);
		assertThat(code(out, 0)).containsExactly("02", "20 0", "20 0", "6a", "20 0", "6a", "20 0", "6a", "0b", "0b");
		assertThat(out.length).isLessThan(module.length);
		@Nullable String answer = invoke(module, "main", "41");
		if (answer != null) {
			assertThat(answer).isEqualTo("164");
			assertThat(invoke(out, "main", "41")).isEqualTo(answer);
		}

		// B := A at a loop's start: the back edge passes the copy again, so it
		// dominates the read; the function returns 9 whatever A is.
		byte[] loopBody = body(w -> {
			w.write(Instruction.BLOCK);
			w.write(0x40);
			w.write(Instruction.LOOP);
			w.write(0x40);
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.DROP);
			op(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.BR_IF);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.END);
			w.write(Instruction.END);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(9);
		});
		byte[] loopModule = module(loopBody);

		byte[] loopOut = WasmLocalCopies.eliminate(loopModule);

		validate(loopOut);
		assertThat(code(loopOut, 0)).containsExactly("02", "03", "20 0", "1a", "20 0", "0d", "0b", "0b", "41 9", "0b");
		assertThat(loopOut.length).isLessThan(loopModule.length);
		@Nullable String loopAnswer = invoke(loopModule, "main", "0");
		if (loopAnswer != null) {
			assertThat(loopAnswer).isEqualTo("9");
			assertThat(invoke(loopOut, "main", "0")).isEqualTo(loopAnswer);
		}
	}

	@Test
	void aCopyThatDoesNotDominateItsReadsOrIsWrittenTwiceStays() {
		// B := A inside a block with A written after, B read before its copy and written
		// a second time: none qualifies.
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

		// B := A at the top level with a read of B before the copy, and one of C before
		// its copy that keeps the value.
		byte[] before = module(body(w -> {
			op(w, Instruction.GET_LOCAL, 2);
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.I32_ADD);
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.TEE_LOCAL, 2);
			w.write(Instruction.I32_ADD);
		}));
		assertThat(WasmLocalCopies.eliminate(before)).isSameAs(before);

		// B := A in a block a null test may leave before it, with a read of B behind.
		byte[] nullTest = module(body(w -> {
			w.write(Instruction.BLOCK);
			w.write(0x40);
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ.code());
			op(w, Instruction.BR_ON_NULL, 0);
			w.write(Instruction.DROP);
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.SET_LOCAL, 1);
			w.write(Instruction.END);
			op(w, Instruction.GET_LOCAL, 1);
		}));
		assertThat(WasmLocalCopies.eliminate(nullTest)).isSameAs(nullTest);

		// B := A in the else arm, with a read of B in the then arm too.
		byte[] arms = module(body(w -> {
			op(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.IF);
			w.write(Type.I32.code());
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.ELSE);
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.END);
		}));
		assertThat(WasmLocalCopies.eliminate(arms)).isSameAs(arms);

		// B := A in a loop body, with a read of B before the copy.
		byte[] loop = module(body(w -> {
			w.write(Instruction.LOOP);
			w.write(0x40);
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.DROP);
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.BR_IF);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.END);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(1);
		}));
		assertThat(WasmLocalCopies.eliminate(loop)).isSameAs(loop);
	}

	@Test
	void aCopyInATryBodyGoesOnlyWhenNoExceptionReachesAReadBeforeIt() throws Exception {
		// An exception thrown before the copy branches to the block after the
		// try_table, where B is read: the copy does not dominate the read and stays.
		byte[] threw = tryModule(true);
		assertThat(WasmLocalCopies.eliminate(threw)).isSameAs(threw);
		@Nullable String caught = invoke(threw, "main", "1");
		if (caught != null) {
			assertThat(caught).isEqualTo("5");
			assertThat(invoke(threw, "main", "0")).isEqualTo("7");
		}

		// Nothing before the copy in the try body may throw: the copy dominates the
		// read after the block, goes, and the answers are the same.
		byte[] module = tryModule(false);
		byte[] out = WasmLocalCopies.eliminate(module);
		validate(out, true);
		assertThat(out.length).isLessThan(module.length);
		assertThat(code(out, 0)).doesNotContain("21 1");
		@Nullable String answer = invoke(module, "main", "1");
		if (answer != null) {
			assertThat(answer).isEqualTo("8");
			assertThat(invoke(out, "main", "1")).isEqualTo(answer);
		}
	}

	/**
	 * (param i32) -> i32: block (result i32) { try_table (result i32) (catch 0 0) { [if A
	 * { throw (i32.const 5) }] B := A; i32.const 7 } } local.get B; i32.add.
	 */
	private static byte[] tryModule(boolean throwBeforeCopy) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write(1); // one group of two i32 locals: 1 and 2
		w.write(2);
		w.write(Type.I32.code());
		w.write(Instruction.BLOCK);
		w.write(Type.I32.code());
		w.write(Instruction.TRY_TABLE);
		w.write(Type.I32.code());
		w.writeUnsignedLeb128(1); // one catch clause
		w.write(Instruction.CATCH);
		w.writeUnsignedLeb128(0); // tag 0
		w.writeUnsignedLeb128(0); // label 0: the enclosing block
		if (throwBeforeCopy) {
			op(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.IF);
			w.write(0x40);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(5);
			w.write(Instruction.THROW);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.END);
		}
		op(w, Instruction.GET_LOCAL, 0);
		op(w, Instruction.SET_LOCAL, 1);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(7);
		w.write(Instruction.END); // try_table
		w.write(Instruction.END); // block
		op(w, Instruction.GET_LOCAL, 1);
		w.write(Instruction.I32_ADD);
		w.write(Instruction.END); // function
		ByteArrayOutputStream module = new ByteArrayOutputStream();
		// type 0: (param i32) -> (), the tag's; type 1: (param i32) -> (i32), the
		// function's
		byte[] func = out.toByteArray();
		new WasmWriter(module).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types.addFunc(new Type[] { Type.I32 }, new Type[] {})
				.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 }))
			.writeFunction(functions -> functions.addFunction(1))
			.writeTagSection(tags -> tags.addTag(0))
			.writeExport(ex -> ex.addExport("main", ExternalKind.FUNCTION, 0))
			.writeCode(code -> code.addFunction(func));
		return module.toByteArray();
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
		validate(module, false);
	}

	private void validate(byte[] module, boolean exceptions) throws IOException, InterruptedException {
		if (!onPath("wasm-tools")) {
			return;
		}
		Path file = this.tempDir.resolve("copies.wasm");
		Files.write(file, module);
		List<String> command = new ArrayList<>(List.of("wasm-tools", "validate"));
		if (exceptions) {
			command.add("-f");
			command.add("exceptions");
		}
		command.add(file.toString());
		Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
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
