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
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Dropping the parameters a function never reads, on hand-assembled modules: the argument
 * each call pushes goes with the parameter, and a parameter whose argument is no single
 * deletable push, or whose function is reached other than by a call, stays.
 */
class WasmUnusedParamsTest {

	// Type 0: (i32 i32) -> i32; type 1: (i32) -> i32; type 2: () -> i32.
	private static final Consumer<TypeDef> TYPES = types -> types
		.addFunc(new Type[] { Type.I32, Type.I32 }, new Type[] { Type.I32 })
		.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 })
		.addFunc(new Type[] {}, new Type[] { Type.I32 });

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
			out.add(in.op == Instruction.GET_LOCAL || in.op == Instruction.SET_LOCAL || in.op == Instruction.I32_CONST
					|| in.op == Instruction.CALL ? String.format("%02x %d", in.op, in.a)
							: String.format("%02x", in.op));
		}
		return out;
	}

	private static int[] functionTypes(byte[] module) {
		return WasmSections.parseFunctionSection(
				Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(module), 3)).payload());
	}

	private static void validate(byte[] module) {
		try {
			if (new ProcessBuilder("which", "wasm-tools").start().waitFor() != 0) {
				return;
			}
			Path file = Files.createTempFile("unused-params", ".wasm");
			Files.write(file, module);
			Process process = new ProcessBuilder("wasm-tools", "validate", file.toString()).redirectErrorStream(true)
				.start();
			String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			int exit = process.waitFor();
			Files.deleteIfExists(file);
			assertThat(exit).as("wasm-tools validate failed:%n%s", output).isZero();
		}
		catch (IOException | InterruptedException ex) {
			throw new IllegalStateException(ex);
		}
	}

	@Test
	void aParameterNoBodyReadsGoesWithTheArgumentEveryCallPushes() {
		// 0: reads only its second parameter, through a local of its own; 1, 2: call it,
		// the first argument a constant and a local's value.
		byte[] second = body(1, w -> {
			op(w, Instruction.GET_LOCAL, 1);
			op(w, Instruction.SET_LOCAL, 2);
			op(w, Instruction.GET_LOCAL, 2);
		});
		byte[] byConstant = body(0, w -> {
			constant(w, 5);
			constant(w, 7);
			op(w, Instruction.CALL, 0);
		});
		byte[] byLocal = body(1, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			constant(w, 9);
			op(w, Instruction.CALL, 0);
		});
		byte[] module = module(new int[] { 0, 2, 2 }, List.of(second, byConstant, byLocal), Map.of("a", 1, "b", 2));

		byte[] dropped = WasmUnusedParams.drop(module);

		validate(dropped);
		// The callee takes the module's (i32) -> i32, its locals renumbered down by one.
		assertThat(functionTypes(dropped)).containsExactly(1, 2, 2);
		assertThat(code(dropped, 0)).containsExactly("20 0", "21 1", "20 1", "0b");
		// Each caller lost the push of the first argument, nothing else.
		assertThat(code(dropped, 1)).containsExactly("41 7", "10 0", "0b");
		assertThat(code(dropped, 2)).containsExactly("41 9", "10 0", "0b");
		assertThat(WasmUnusedParams.drop(dropped)).isEqualTo(dropped);
	}

	@Test
	void aCalleeAHandingCallerHandsItsParametersOnToKeepsTheFirst() {
		// 0..29: callees reading only their second parameter. 30: a caller handing its
		// parameters on to each behind a constant in the place of the first, the callee
		// chosen by its first parameter -- what a dispatcher whose callees become the
		// slots of a table is. 31: calls callee 0 once and callee 1 five times.
		List<byte[]> bodies = new ArrayList<>();
		for (int k = 0; k < 30; k++) {
			int callee = k;
			bodies.add(body(0, w -> {
				op(w, Instruction.GET_LOCAL, 1);
				constant(w, callee);
				w.write(Instruction.I32_ADD);
			}));
		}
		bodies.add(body(0, w -> {
			for (int k = 0; k < 30; k++) {
				op(w, Instruction.GET_LOCAL, 0);
				constant(w, k);
				w.write(Instruction.I32_EQ);
				w.write(Instruction.IF, 0x40);
				constant(w, 0);
				op(w, Instruction.GET_LOCAL, 1);
				op(w, Instruction.RETURN_CALL, k);
				w.write(Instruction.END);
			}
			constant(w, -1);
		}));
		bodies.add(body(0, w -> {
			constant(w, 5);
			constant(w, 7);
			op(w, Instruction.CALL, 0);
			for (int site = 0; site < 5; site++) {
				constant(w, 5);
				constant(w, 7);
				op(w, Instruction.CALL, 1);
				w.write(Instruction.I32_ADD);
			}
		}));
		int[] funcTypes = new int[32];
		funcTypes[31] = 2;
		byte[] module = module(funcTypes, bodies, Map.of("h", 30, "g", 31));
		validate(module);

		byte[] dropped = WasmUnusedParams.drop(module, new int[] { 30 });

		validate(dropped);
		// A callee keeps its first parameter, to be the table's slot as it is, where at
		// most one other call names it: callee 1, called five times besides, alone takes
		// (i32) -> i32.
		int[] kept = new int[32];
		kept[1] = 1;
		kept[31] = 2;
		assertThat(functionTypes(dropped)).containsExactly(kept);
		assertThat(code(dropped, 0)).containsExactly("20 1", "41 0", "6a", "0b");
		assertThat(code(dropped, 1)).containsExactly("20 0", "41 1", "6a", "0b");
		assertThat(code(dropped, 31)).startsWith("41 5", "41 7", "10 0", "41 7", "10 1");
		// With no handing caller every callee loses the parameter; and so with fewer
		// callees than a table pays for.
		int[] all = new int[32];
		java.util.Arrays.fill(all, 0, 30, 1);
		all[31] = 2;
		assertThat(functionTypes(WasmUnusedParams.drop(module))).containsExactly(all);
		List<byte[]> few = new ArrayList<>(bodies.subList(0, 30));
		few.add(body(0, w -> {
			constant(w, 0);
			op(w, Instruction.GET_LOCAL, 1);
			op(w, Instruction.RETURN_CALL, 2);
		}));
		few.add(bodies.get(31));
		int[] fewTypes = functionTypes(
				WasmUnusedParams.drop(module(funcTypes, few, Map.of("h", 30, "g", 31)), new int[] { 30 }));
		assertThat(fewTypes[2]).isEqualTo(1);
	}

	@Test
	void aComputedArgumentACarriedValueOrAnExportKeepsTheParameter() {
		byte[] second = body(0, w -> op(w, Instruction.GET_LOCAL, 1));
		// The first argument computed: no one instruction stands for it.
		byte[] computed = body(0, w -> {
			constant(w, 1);
			constant(w, 2);
			w.write(Instruction.I32_ADD);
			constant(w, 3);
			op(w, Instruction.CALL, 0);
		});
		byte[] keptByComputed = module(new int[] { 0, 2 }, List.of(second, computed), Map.of("g", 1));
		assertThat(WasmUnusedParams.drop(keptByComputed)).isEqualTo(keptByComputed);
		// The first argument also what a branch out of the block carries.
		Consumer<WasmWriter> onTrue = w -> {
			constant(w, 0);
			op(w, Instruction.BR_IF, 0);
		};
		Consumer<WasmWriter> onNull = w -> {
			w.write(Instruction.REF_NULL);
			w.writeHeapType(Type.EQ.code());
			op(w, Instruction.BR_ON_NULL, 0);
			w.write(Instruction.DROP);
		};
		for (Consumer<WasmWriter> branch : List.of(onTrue, onNull)) {
			byte[] carried = body(0, w -> {
				w.write(Instruction.BLOCK);
				w.write(Type.I32);
				constant(w, 1);
				branch.accept(w);
				constant(w, 3);
				op(w, Instruction.CALL, 0);
				w.write(Instruction.END);
			});
			byte[] keptByBranch = module(new int[] { 0, 2 }, List.of(second, carried), Map.of("g", 1));
			assertThat(WasmUnusedParams.drop(keptByBranch)).isEqualTo(keptByBranch);
		}
		// An exported function is called with the signature it has.
		byte[] byConstant = body(0, w -> {
			constant(w, 5);
			constant(w, 7);
			op(w, Instruction.CALL, 0);
		});
		byte[] exported = module(new int[] { 0, 2 }, List.of(second, byConstant), Map.of("f", 0, "g", 1));
		assertThat(WasmUnusedParams.drop(exported)).isEqualTo(exported);
	}

}
