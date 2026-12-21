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
 * Functions the same but for their callees as one body taking those callees as
 * {@code funcref} parameters, on hand-assembled modules: an exported member is a stub and
 * the others go with each call pushing its callee's {@code ref.func}, a declarative
 * element segment declares what {@code ref.func} names, and the merged, shaken and
 * reordered modules answer what the original did.
 */
class WasmCalleeParamsTest {

	@TempDir
	Path tempDir;

	// Type 0: (i32) -> i32; type 1: () -> i32.
	private static final Consumer<TypeDef> TYPES = types -> types
		.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 })
		.addFunc(new Type[] {}, new Type[] { Type.I32 });

	@Test
	void functionsTheSameButForTheirCalleesShareOneBody() throws Exception {
		// 0, 1, 2: addOne(callee(x)) with callees 3, 4, 5. 0 is exported, 6 calls
		// all three with 5, 7 and 9 and adds the answers.
		byte[] module = module(new int[] { 0, 0, 0, 0, 0, 0, 1 },
				List.of(addOne(3), addOne(4), addOne(5), add(10), add(20), add(30), sumThreeCalls()),
				Map.of("f0", 0, "run", 6));

		WasmCalleeParams.Merged merged = WasmCalleeParams.merge(module, f -> false);

		assertThat(merged.members()).isDeepEqualTo(new int[][] { { 0, 1, 2 } });
		byte[] out = merged.module();
		validate(out);
		assertThat(functionTypes(out)).containsExactly(0, 0, 0, 0, 0, 0, 1, 2);
		// 0 is a stub pushing its parameter and ref.func 3 to the shared body; 1 and 2
		// keep their bodies until the shake drops them.
		assertThat(code(out, 0)).containsExactly("20 0", "d2 3", "12 7", "0b");
		assertThat(code(out, 1)).isEqualTo(code(module, 1));
		assertThat(code(out, 6)).containsExactly("41 5", "10 0", "41 7", "d2 4", "10 7", "6a", "41 9", "d2 5", "10 7",
				"6a", "0b");
		assertThat(code(out, 7)).containsExactly("20 0", "20 1", "14 0", "21 2", "20 2", "41 1", "6a", "21 2", "20 2",
				"41 3", "6c", "21 2", "20 2", "41 7", "6a", "21 2", "20 2", "41 2", "6c", "21 2", "20 2", "41 0", "6a",
				"21 2", "20 2", "41 0", "6a", "21 2", "20 2", "41 0", "6a", "21 2", "20 2", "41 5", "6a", "0b");
		// The declarative element segment names the callees the ref.funcs name.
		assertThat(elementFunctions(out)).containsExactly(3, 4, 5);
		byte[] minimal = WasmIndexOrder.reorder(out).module();
		validate(minimal);
		assertThat(invoke(minimal, "run")).isEqualTo("561");

		// The shake drops 1 and 2 and rewrites the segment with the surviving indices.
		byte[] shaken = WasmTreeShaker.shake(out);
		validate(shaken);
		assertThat(functionTypes(shaken)).hasSize(6);
		assertThat(elementFunctions(shaken)).containsExactly(1, 2, 3);
		// A fold maps several functions to one survivor: the segment declares it once.
		assertThat(WasmSections.scanDeclarativeElementSection(
				WasmSections.rebuildDeclarativeElementSection(new int[] { 5, 3, 4 }, new int[] { 0, 1, 2, 3, 3, 4 })))
			.containsExactly(3, 4);
		@Nullable String answer = invoke(module, "run");
		if (answer != null) {
			assertThat(invoke(shaken, "run")).isEqualTo(answer).isEqualTo("561");
		}
	}

	@Test
	void theMergeIsTheSameWhateverThreadsRunIt() {
		byte[] module = module(new int[] { 0, 0, 0, 0, 0, 0, 1 },
				List.of(addOne(3), addOne(4), addOne(5), add(10), add(20), add(30), sumThreeCalls()),
				Map.of("f0", 0, "run", 6));
		WasmCalleeParams.Merged one = WasmCalleeParams.merge(module, f -> false, List.of(), 1);
		for (int threads : new int[] { 2, 3, 8 }) {
			WasmCalleeParams.Merged merged = WasmCalleeParams.merge(module, f -> false, List.of(), threads);
			assertThat(merged.members()).isDeepEqualTo(one.members());
			assertThat(merged.module()).isEqualTo(one.module());
		}
	}

	@Test
	void tailCallsShareOneBodyToo() throws Exception {
		// 0, 1, 2: forwarders returning callee((x * 3 + 5) * 2 + 7), with callees 3, 4,
		// 5;
		// 6 adds the answers.
		byte[] module = module(new int[] { 0, 0, 0, 0, 0, 0, 1 },
				List.of(forward(3), forward(4), forward(5), add(10), add(20), add(30), sumThreeCalls()),
				Map.of("run", 6));

		WasmCalleeParams.Merged merged = WasmCalleeParams.merge(module, f -> false);

		assertThat(merged.members()).isDeepEqualTo(new int[][] { { 0, 1, 2 } });
		byte[] out = merged.module();
		validate(out);
		assertThat(code(out, 6)).containsExactly("41 5", "d2 3", "10 7", "41 7", "d2 4", "10 7", "6a", "41 9", "d2 5",
				"10 7", "6a", "0b");
		assertThat(code(out, 7)).containsExactly("20 0", "41 3", "6c", "21 2", "20 2", "41 5", "6a", "21 2", "20 2",
				"41 2", "6c", "21 2", "20 2", "41 7", "6a", "21 2", "20 2", "41 0", "6a", "21 2", "20 2", "41 0", "6a",
				"21 2", "20 2", "41 0", "6a", "21 2", "20 2", "20 1", "15 0", "0b");
		assertThat(invoke(WasmIndexOrder.reorder(out).module(), "run")).isEqualTo("237");
	}

	@Test
	void aGroupIsMergedWhereItSavesMoreThanTheOutlinerAndItsFloor() throws Exception {
		// The same three members without the local writes: the outliner shares most of
		// their bodies, so the merge would win only bytes the strainer would recover.
		byte[] module = module(
				new int[] { 0, 0, 0, 0, 0, 0, 1 }, List.of(addOneForTheOutliner(3), addOneForTheOutliner(4),
						addOneForTheOutliner(5), add(10), add(20), add(30), sumThreeCalls()),
				Map.of("f0", 0, "run", 6));
		assertThat(WasmOutliner.savingByFunction(module, f -> true)[1]).isPositive();
		WasmCalleeParams.Merged merged = WasmCalleeParams.merge(module, f -> false);
		assertThat(merged.members()).isEmpty();
		assertThat(merged.module()).isSameAs(module);

		// Short bodies the outliner cannot share, counted to save some tens of bytes: a
		// group of three is merged, a pair (whose bytes the outliner's later rounds take
		// back) is not.
		byte[] three = module(new int[] { 0, 0, 0, 0, 0, 0, 1 },
				List.of(shortAddOne(3), shortAddOne(4), shortAddOne(5), add(10), add(20), add(30), sumThreeCalls()),
				Map.of("f0", 0, "run", 6));
		assertThat(WasmCalleeParams.merge(three, f -> false).members()).isDeepEqualTo(new int[][] { { 0, 1, 2 } });
		// Callees the fold makes one function are one callee: the members are one
		// function to the fold, nothing to merge.
		byte[] sameCallees = module(new int[] { 0, 0, 0, 0, 0, 0, 1 },
				List.of(shortAddOne(3), shortAddOne(4), shortAddOne(5), add(10), add(10), add(10), sumThreeCalls()),
				Map.of("f0", 0, "run", 6));
		assertThat(WasmCalleeParams.merge(sameCallees, f -> false).members()).isEmpty();
		byte[] pair = module(new int[] { 0, 0, 0, 0, 1 },
				List.of(shortAddOne(2), shortAddOne(3), add(10), add(20), sumCalls()), Map.of("f0", 0, "run", 4));
		assertThat(WasmCalleeParams.merge(pair, f -> false).members()).isEmpty();
	}

	// f(x) = (callee(x) + 1) * 3, each step written to a local.
	private static byte[] shortAddOne(int callee) {
		return body(1, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.CALL, callee);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 1);
			constant(w, 1);
			w.write(Instruction.I32_ADD);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 1);
			constant(w, 3);
			w.write(Instruction.I32_MUL);
		});
	}

	// f(x) = ((callee(x) + 1) * 3 + 7) * 2 + 5. Each step's answer is written to a
	// local: a window the outliner could share is never six bytes long.
	private static byte[] addOne(int callee) {
		return body(1, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.CALL, callee);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 1);
			constant(w, 1);
			w.write(Instruction.I32_ADD);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 1);
			constant(w, 3);
			w.write(Instruction.I32_MUL);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 1);
			constant(w, 7);
			w.write(Instruction.I32_ADD);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 1);
			constant(w, 2);
			w.write(Instruction.I32_MUL);
			op(w, Instruction.SET_LOCAL, 1);
			addZero(w);
			addZero(w);
			addZero(w);
			op(w, Instruction.GET_LOCAL, 1);
			constant(w, 5);
			w.write(Instruction.I32_ADD);
		});
	}

	// local[1] += 0, a step that changes no answer but lengthens the body.
	private static void addZero(WasmWriter w) {
		op(w, Instruction.GET_LOCAL, 1);
		constant(w, 0);
		w.write(Instruction.I32_ADD);
		op(w, Instruction.SET_LOCAL, 1);
	}

	// The same without the local writes: a body the outliner would share.
	private static byte[] addOneForTheOutliner(int callee) {
		return body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.CALL, callee);
			constant(w, 1);
			w.write(Instruction.I32_ADD);
			constant(w, 3);
			w.write(Instruction.I32_MUL);
			constant(w, 7);
			w.write(Instruction.I32_ADD);
			constant(w, 2);
			w.write(Instruction.I32_MUL);
			constant(w, 5);
			w.write(Instruction.I32_ADD);
		});
	}

	// f(x) = x + k.
	private static byte[] add(int k) {
		return body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			constant(w, k);
			w.write(Instruction.I32_ADD);
		});
	}

	// f(x) = return_call callee((x * 3 + 5) * 2 + 7), each step written to a local.
	private static byte[] forward(int callee) {
		return body(1, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			constant(w, 3);
			w.write(Instruction.I32_MUL);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 1);
			constant(w, 5);
			w.write(Instruction.I32_ADD);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 1);
			constant(w, 2);
			w.write(Instruction.I32_MUL);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 1);
			constant(w, 7);
			w.write(Instruction.I32_ADD);
			op(w, Instruction.SET_LOCAL, 1);
			addZero(w);
			addZero(w);
			addZero(w);
			op(w, Instruction.GET_LOCAL, 1);
			op(w, Instruction.RETURN_CALL, callee);
		});
	}

	// f0(5) + f1(7), where 0 and 1 are the two members.
	private static byte[] sumCalls() {
		return body(0, w -> {
			constant(w, 5);
			op(w, Instruction.CALL, 0);
			constant(w, 7);
			op(w, Instruction.CALL, 1);
			w.write(Instruction.I32_ADD);
		});
	}

	// f0(5) + f1(7) + f2(9), the three members.
	private static byte[] sumThreeCalls() {
		return body(0, w -> {
			constant(w, 5);
			op(w, Instruction.CALL, 0);
			constant(w, 7);
			op(w, Instruction.CALL, 1);
			w.write(Instruction.I32_ADD);
			constant(w, 9);
			op(w, Instruction.CALL, 2);
			w.write(Instruction.I32_ADD);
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
					|| in.op == Instruction.I32_CONST || in.op == Instruction.CALL || in.op == Instruction.RETURN_CALL
					|| in.op == Instruction.CALL_REF || in.op == Instruction.RETURN_CALL_REF
					|| in.op == Instruction.REF_FUNC;
			out.add(immediate ? String.format("%02x %d", in.op, in.a) : String.format("%02x", in.op));
		}
		return out;
	}

	private static int[] functionTypes(byte[] module) {
		return WasmSections.parseFunctionSection(
				Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(module), 3)).payload());
	}

	private static int[] elementFunctions(byte[] module) {
		WasmSections.Section element = Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(module), 9));
		return WasmSections.scanDeclarativeElementSection(element.payload());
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

	private @Nullable String invoke(byte[] module, String export) throws IOException, InterruptedException {
		if (!onPath("wasmtime")) {
			return null;
		}
		Path file = this.tempDir.resolve("run.wasm");
		Files.write(file, module);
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
