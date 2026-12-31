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
import java.util.TreeMap;
import java.util.function.Consumer;

import am.ik.wasm.WasmCodeModel.Instr;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Functions the same but for their operands as one body taking those operands as
 * parameters, on hand-assembled modules: a function something but a call names is a stub
 * and the others go with each call pushing the operands, a global read behind a call is
 * one where only the start writes it, and the merged module answers what the original
 * did.
 */
class WasmOperandParamsTest {

	@TempDir
	Path tempDir;

	// Type 0: (i32) -> i32; type 1: () -> i32; type 2: () -> ().
	private static final Consumer<TypeDef> TYPES = types -> types
		.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 })
		.addFunc(new Type[] {}, new Type[] { Type.I32 })
		.addFunc(new Type[] {}, new Type[] {});

	@Test
	void functionsTheSameButForTheirOperandsShareOneBody() throws Exception {
		// 0, 1, 2 add a global to a callee's answer, then a number: globals 0, 1, 2, the
		// callees 3, 4, 5. 0 is the table's slot; 6 calls all three with 5, 7 and 9 and
		// adds the answers; 7 writes the globals, 100 up; 8 is 1 again, exported.
		int[] types = { 0, 0, 0, 0, 0, 0, 1, 2, 0 };
		List<byte[]> bodies = List.of(mixed(3, 0, 1L << 40), mixed(4, 1, 2), mixed(5, 2, -3), add(10), add(20), add(30),
				sumThreeCalls(), setsGlobals(), mixed(4, 1, 2));
		byte[] module = module(types, bodies, Map.of("run", 6, "f8", 8), 7, 0);

		WasmOperandParams.Merged merged = WasmOperandParams.merge(module, -1);

		byte[] out = merged.module();
		validate(out);
		assertThat(out.length).isLessThan(module.length);
		// 2 is gone, 8 is 1; the shared body is behind the rest, its parameters the
		// function's own, the callee, the i64 and the i32.
		assertThat(merged.funcRemap()).containsExactly(0, 1, -1, 2, 3, 4, 5, 6, 1);
		assertThat(functionTypes(out)).containsExactly(0, 0, 0, 0, 0, 1, 2, 3);
		assertThat(code(out, 0)).containsExactly("20 0", "d2 2", "42", "23 0", "12 7", "0b");
		assertThat(code(out, 1)).containsExactly("20 0", "d2 3", "42", "23 1", "12 7", "0b");
		assertThat(code(out, 5)).containsExactly("41 5", "10 0", "41 7", "10 1", "6a", "41 9", "d2 4", "42", "23 2",
				"10 7", "6a", "0b");
		assertThat(code(out, 7)).startsWith("20 0", "20 1", "14 0", "20 3", "6a", "21 4", "20 4", "20 2", "a7", "6a");
		// A slot and an export declare what they name; the segment behind the slots'
		// declares the rest a ref.func names.
		List<WasmSections.ElementSegment> elements = Objects
			.requireNonNull(WasmSections.parseElements(Objects.requireNonNull(section(out, 9))));
		assertThat(elements).hasSize(2);
		assertThat(elements.get(0).funcs()).containsExactly(0);
		assertThat(elements.get(1).declares()).isTrue();
		assertThat(elements.get(1).funcs()).containsExactly(2, 3, 4);
		@Nullable String answer = invoke(this.tempDir, module, "run");
		if (answer != null) {
			assertThat(invoke(this.tempDir, out, "run")).isEqualTo(answer);
			assertThat(invoke(this.tempDir, WasmIndexOrder.reorder(out).module(), "run")).isEqualTo(answer);
		}
		for (int threads : new int[] { 1, 2, 3, 8 }) {
			assertThat(WasmOperandParams.merge(module, -1, new int[0], null, threads).module()).isEqualTo(out);
		}
		// An instance has room for so many functions named by reference beside its
		// globals: with 65,014 of them for two more and not the three callees.
		assertThat(WasmOperandParams.merge(withGlobals(module, 65_012), -1).funcRemap()).isEqualTo(merged.funcRemap());
		assertThat(WasmOperandParams.merge(withGlobals(module, 65_014), -1).funcRemap()).containsExactly(0, 1, 2, 3, 4,
				5, 6, 7, 1);
		// A dispatcher's callees are stubs, its calls of them slots of a table to be.
		assertThat(WasmOperandParams.mergeAhead(module, -1, new int[] { 6 }, f -> true).funcRemap()).containsExactly(0,
				1, 2, 3, 4, 5, 6, 7, 1);

		// What writes the globals is no start function: a callee could write them, so a
		// read behind the call stays, and the functions are not the same. Entered once
		// by the host, it is one again; called by what the host enters, 9, too, but not
		// where 9 is a function value any function may call. Nothing names 8 here: it is
		// gone.
		byte[] written = module(types, bodies, Map.of("run", 6, "init", 7), -1, 0);
		assertThat(WasmOperandParams.merge(written, -1).funcRemap()).containsExactly(0, 1, 2, 3, 4, 5, 6, 7, -1);
		assertThat(WasmOperandParams.merge(written, 7).funcRemap()).containsExactly(0, -1, -1, 1, 2, 3, 4, 5, -1);
		int[] entered = { 0, 0, 0, 0, 0, 0, 1, 2, 0, 2 };
		List<byte[]> entering = new ArrayList<>(bodies);
		entering.add(body(0, w -> op(w, Instruction.CALL, 7)));
		byte[] called = module(entered, entering, Map.of("run", 6, "handle", 9), -1, 0);
		assertThat(WasmOperandParams.merge(called, 7).funcRemap()).containsExactly(0, -1, -1, 1, 2, 3, 4, 5, -1, 6);
		byte[] valued = module(entered, entering, Map.of("run", 6), -1, 0, 9);
		assertThat(WasmOperandParams.merge(valued, 7).funcRemap()).containsExactly(0, 1, 2, 3, 4, 5, 6, 7, -1, 8);
	}

	@Test
	void aGroupInFrontOfTheRunsIsChargedWhatTheySave() throws Exception {
		// Three members of one run each: the outliner shares most of their bodies, so
		// the merge would win only bytes it recovers.
		byte[] module = module(
				new int[] { 0, 0, 0, 0, 0, 0, 1 }, List.of(addOneForTheOutliner(3), addOneForTheOutliner(4),
						addOneForTheOutliner(5), add(10), add(20), add(30), sumThreeCalls()),
				Map.of("f0", 0, "run", 6), -1);
		assertThat(WasmOutliner.savingByFunction(module, f -> true)[1]).isPositive();
		WasmOperandParams.Merged ahead = WasmOperandParams.mergeAhead(module, -1, new int[0], f -> false);
		assertThat(ahead.module()).isSameAs(module);
		// Behind the runs, or of functions none is taken out of and called where none
		// moves,
		// the shared body is theirs.
		assertThat(WasmOperandParams.merge(module, -1).funcRemap()).containsExactly(0, -1, -1, 1, 2, 3, 4);
		WasmOperandParams.Merged whole = WasmOperandParams.mergeAhead(module, -1, new int[0], f -> f < 3 || f == 6);
		assertThat(whole.funcRemap()).containsExactly(0, -1, -1, 1, 2, 3, 4);
		assertThat(whole.whole().stream()).containsExactly(0, 4, 5);
		assertThat(invoke(this.tempDir, whole.module(), "run")).isIn(null, invoke(this.tempDir, module, "run"));

		// Nor where what the members push is called once: each such callee moves into its
		// caller behind the merge, but not one a member names.
		List<byte[]> bodies = new ArrayList<>();
		Map<String, Integer> exports = new TreeMap<>();
		for (int f = 0; f < 10; f++) {
			bodies.add(fiveCalls(10 + 5 * f));
			exports.put("f" + f, f);
		}
		for (int f = 10; f < 60; f++) {
			bodies.add(add(f));
		}
		byte[] once = module(new int[60], bodies, exports, -1);
		assertThat(WasmInliner.savingByFunction(once, new int[0], f -> false, 1)).containsOnly(0, 8);
		assertThat(WasmOperandParams.merge(once, -1).module().length).isLessThan(once.length);
		assertThat(WasmOperandParams.mergeAhead(once, -1, new int[0], f -> false).module()).isSameAs(once);
	}

	// ((callee(x) + G) + low 32 bits of the number) * 3 + 7, each step in a local.
	private static byte[] mixed(int callee, int global, long number) {
		return body(1, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.CALL, callee);
			op(w, Instruction.GET_GLOBAL, global);
			w.write(Instruction.I32_ADD);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.I64_CONST);
			w.writeSignedLeb128(number);
			w.write(Instruction.I32_WRAP_I64);
			w.write(Instruction.I32_ADD);
			op(w, Instruction.SET_LOCAL, 1);
			op(w, Instruction.GET_LOCAL, 1);
			constant(w, 3);
			w.write(Instruction.I32_MUL);
			op(w, Instruction.SET_LOCAL, 1);
			addZero(w);
			addZero(w);
			addZero(w);
			op(w, Instruction.GET_LOCAL, 1);
			constant(w, 7);
			w.write(Instruction.I32_ADD);
		});
	}

	// Globals 0, 1 and 2 are 100, 101 and 102.
	private static byte[] setsGlobals() {
		return body(0, w -> {
			for (int g = 0; g < 3; g++) {
				constant(w, 100 + g);
				op(w, Instruction.SET_GLOBAL, g);
			}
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

	// Between its calls of the five functions from `first` too little for the outliner.
	private static byte[] fiveCalls(int first) {
		int[] ops = { Instruction.I32_ADD, Instruction.I32_MUL, Instruction.I32_XOR, Instruction.I32_OR,
				Instruction.I32_SUB };
		return body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			for (int i = 0; i < 5; i++) {
				op(w, Instruction.CALL, first + i);
				op(w, Instruction.GET_LOCAL, 0);
				w.write(ops[i]);
			}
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

	// Three mutable i32 globals, a start function where there is one, a table whose slots
	// hold the functions given.
	private static byte[] module(int[] funcTypes, List<byte[]> bodies, Map<String, Integer> exports, int start,
			int... slots) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter writer = new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(TYPES)
			.writeFunction(functions -> {
				for (int t : funcTypes) {
					functions.addFunction(t);
				}
			});
		if (slots.length > 0) {
			// a table of as many funcref slots
			writer.write(new byte[] { 4, 4, 1, 0x70, 0, (byte) slots.length });
		}
		writer.writeGlobal(globals -> {
			for (int g = 0; g < 3; g++) {
				globals.add(w -> {
					w.write(Type.I32);
					w.write(Mutability.VAR.code());
					constant(w, 0);
					w.write(Instruction.END);
				});
			}
		}).writeExport(ex -> new TreeMap<>(exports).forEach((name, f) -> ex.addExport(name, ExternalKind.FUNCTION, f)));
		if (start >= 0) {
			writer.writeStartSection(start);
		}
		if (slots.length > 0) {
			byte[] elements = WasmSections.elementPayload(List.of(new WasmSections.ElementSegment(0, slots)));
			writer.write(9).writeUnsignedLeb128(elements.length).write(elements);
		}
		writer.writeCode(code -> {
			for (byte[] body : bodies) {
				code.addFunction(body);
			}
		});
		return out.toByteArray();
	}

	// The module with i32 globals appended until it defines `count`.
	static byte[] withGlobals(byte[] module, int count) {
		byte @Nullable [] before = section(module, 6);
		int[] p = { 0 };
		int defined = before == null ? 0 : WasmSections.readU(before, p);
		ByteArrayOutputStream globals = new ByteArrayOutputStream();
		WasmSections.writeU(globals, count);
		if (before != null) {
			globals.write(before, p[0], before.length - p[0]);
		}
		for (int g = defined; g < count; g++) {
			globals.writeBytes(new byte[] { (byte) Type.I32.code(), 0, Instruction.I32_CONST, 0, Instruction.END });
		}
		List<WasmSections.Section> sections = new ArrayList<>(WasmSections.parseSections(module));
		sections.removeIf(s -> s.id() == 6);
		int at = 0;
		while (at < sections.size() && sections.get(at).id() < 6) {
			at++;
		}
		sections.add(at, new WasmSections.Section(6, globals.toByteArray()));
		return WasmSections.assemble(sections);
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
					|| in.op == Instruction.CALL_REF || in.op == Instruction.REF_FUNC
					|| in.op == Instruction.GET_GLOBAL;
			out.add(immediate ? String.format("%02x %d", in.op, in.a) : String.format("%02x", in.op));
		}
		return out;
	}

	private static int[] functionTypes(byte[] module) {
		return WasmSections.parseFunctionSection(Objects.requireNonNull(section(module, 3)));
	}

	private static byte @Nullable [] section(byte[] module, int id) {
		WasmSections.@Nullable Section section = WasmSections.find(WasmSections.parseSections(module), id);
		return section == null ? null : section.payload();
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

	// What an export of no parameters answers under wasmtime, null where none is.
	static @Nullable String invoke(Path dir, byte[] module, String export) throws IOException, InterruptedException {
		if (!onPath("wasmtime")) {
			return null;
		}
		Path file = dir.resolve("run.wasm");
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
