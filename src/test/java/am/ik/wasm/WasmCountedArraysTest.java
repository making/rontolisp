package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;

import am.ik.rontolisp.codegen.wasm.WasmLispCompiler;
import am.ik.rontolisp.compiler.OptimizeLevel;
import am.ik.rontolisp.reader.LispReader;
import am.ik.rontolisp.testsupport.HostWasmtime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.testcontainers.images.builder.Transferable;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIf("am.ik.rontolisp.testsupport.HostWasmtime#isAvailable")
class WasmCountedArraysTest {

	private static final HostWasmtime wasmtime = HostWasmtime.INSTANCE;

	/**
	 * A module whose function {@code f<k>} makes the array of
	 * {@code element(7, elements[k][i])}, where {@code element(a, b) = a * 100 + b}, by
	 * {@code array.new_fixed} and answers its digits in base 3.
	 */
	private static byte[] module(int[]... elements) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types.addRecGroup(rec -> rec.addSubFinalArray(w -> {
				w.write(Type.I32);
				w.write(Mutability.VAR.code());
			}))
				.addFunc(new Type[] { Type.I32, Type.I32 }, new Type[] { Type.I32 })
				.addFunc(new Type[0], new Type[] { Type.I32 }))
			.writeFunction(functions -> {
				functions.addFunction(1);
				for (int[] each : elements) {
					functions.addFunction(2);
				}
			})
			.writeExport(exports -> {
				for (int k = 0; k < elements.length; k++) {
					exports.addExport("f" + k, ExternalKind.FUNCTION, k + 1);
				}
			})
			.writeCode(code -> {
				code.addFunction(body(w -> {
					w.write(0);
					w.write(Instruction.GET_LOCAL, 0);
					constant(w, 100);
					w.write(Instruction.I32_MUL, Instruction.GET_LOCAL, 1, Instruction.I32_ADD);
				}));
				for (int[] each : elements) {
					code.addFunction(body(w -> digits(w, each)));
				}
			});
		return out.toByteArray();
	}

	private static void digits(WasmWriter w, int[] elements) {
		int array = 0;
		int i = 1;
		int sum = 2;
		w.write(2, 1, 0x63, 0, 2);
		w.write(Type.I32);
		for (int element : elements) {
			constant(w, 7);
			constant(w, element);
			w.write(Instruction.CALL, 0);
		}
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_FIXED, 0);
		w.writeUnsignedLeb128(elements.length);
		w.write(Instruction.SET_LOCAL, array, Instruction.LOOP, 0x40, Instruction.GET_LOCAL, sum);
		constant(w, 3);
		w.write(Instruction.I32_MUL, Instruction.GET_LOCAL, array, Instruction.GET_LOCAL, i);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET, 0, Instruction.I32_ADD, Instruction.SET_LOCAL, sum);
		w.write(Instruction.GET_LOCAL, i);
		constant(w, 1);
		w.write(Instruction.I32_ADD, Instruction.TEE_LOCAL, i, Instruction.GET_LOCAL, array);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_LEN, Instruction.I32_LT_U, Instruction.BR_IF, 0);
		w.write(Instruction.END, Instruction.GET_LOCAL, sum);
	}

	private static void constant(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

	private static byte[] body(java.util.function.Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	private static List<byte[]> bodies(byte[] module) {
		return WasmSections.parseCodeEntries(
				Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(module), 10)).payload());
	}

	private static String digits(byte[] module, String function) throws Exception {
		String path = Files.createTempDirectory("counted-arrays").resolve("module.wasm").toString();
		wasmtime.copyFileToContainer(Transferable.of(module), path);
		HostWasmtime.ExecResult result = wasmtime.execInContainer("wasmtime", "run", "-W", "gc=y,function-references=y",
				"--invoke", function, path);
		assertThat(result.getExitCode()).as("stderr: %s", result.getStderr()).isZero();
		return result.getStdout().strip();
	}

	@Test
	void anArrayOverConsecutiveIntegersIsMadeByOneFunctionThatCounts() throws Exception {
		// Two that count, from 10 and from 500; one that misses 20; one that counts by
		// two; one of the same integer over and over.
		int[][] elements = { IntStream.range(10, 30).toArray(), IntStream.range(500, 700).toArray(),
				IntStream.range(10, 30).map(i -> i < 20 ? i : i + 1).toArray(),
				IntStream.range(10, 30).map(i -> i * 2).toArray(), IntStream.range(10, 30).map(i -> 5).toArray() };
		byte[] module = module(elements);

		byte[] counted = WasmCountedArrays.count(module);

		assertThat(counted.length).isLessThan(module.length);
		assertThat(bodies(counted)).hasSize(bodies(module).size() + 1);
		for (int k = 0; k < elements.length; k++) {
			int digits = IntStream.of(elements[k]).reduce(0, (sum, element) -> sum * 3 + 700 + element);
			assertThat(digits(counted, "f" + k)).as("f%d", k)
				.isEqualTo(digits(module, "f" + k))
				.isEqualTo(String.valueOf(digits));
			if (k >= 2) {
				assertThat(bodies(counted).get(k + 1)).as("f%d", k).isEqualTo(bodies(module).get(k + 1));
			}
		}
		// A vector of function values is such an array: their numbers follow one another.
		StringBuilder vector = new StringBuilder("(defvar *fs* (vector");
		for (int i = 0; i < 100; i++) {
			vector.append(" (lambda (x) (+ x ").append(i * 7).append("))");
		}
		vector.append(")) (print (loop for f across *fs* sum (funcall f 1)))");
		byte[] compiled = WasmLispCompiler.builder()
			.optimize(OptimizeLevel.SIZE)
			.build()
			.compile(LispReader.readAllFromString(vector.toString()));
		WasmCodeModel.TypeSection types = WasmCodeModel.parseTypeSection(
				Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(compiled), 1)).payload());
		assertThat(bodies(compiled).stream()
			.flatMap(body -> WasmCodeModel.decode(body, types).code().stream())
			.filter(in -> in.op == Instruction.GC_PREFIX && in.sub == Instruction.ARRAY_NEW_FIXED)
			.map(in -> in.b)).allMatch(length -> length < 100);
		// The function costs more than one short array saves.
		byte[] few = module(IntStream.range(10, 15).toArray());
		assertThat(WasmCountedArrays.count(few)).isSameAs(few);
	}

}
