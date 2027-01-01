package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.function.IntUnaryOperator;

import am.ik.rontolisp.testsupport.HostWasmtime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.testcontainers.images.builder.Transferable;

import static org.assertj.core.api.Assertions.assertThat;

@EnabledIf("am.ik.rontolisp.testsupport.HostWasmtime#isAvailable")
class WasmLiteralTableTest {

	private static final HostWasmtime wasmtime = HostWasmtime.INSTANCE;

	/** The places of {@code sum} that read global 7 beyond its first. */
	private static final int AGAIN = 12;

	/**
	 * A module whose start function builds {@code literals[k]} ({@code offset, length})
	 * into global {@code k} with {@code build(off, len) = off * 1000 + len}, the first
	 * half itself and the rest in the function it calls last; {@code sum} answers
	 * {@code Σ global_k * (k + 1)}, global 7 added {@link #AGAIN} times more, and what it
	 * builds of the memory's first four bytes. A function nothing calls assigns global 3.
	 * @param memory what the memory begins with
	 */
	private static byte[] module(List<int[]> literals, byte[] memory) {
		return module(literals, memory, 1, 0, k -> k + 1);
	}

	/**
	 * @param rounds how many times {@code sum} adds the literals up
	 * @param spare functions nothing calls
	 * @param factor what it multiplies literal {@code k} by
	 */
	private static byte[] module(List<int[]> literals, byte[] memory, int rounds, int spare, IntUnaryOperator factor) {
		int half = literals.size() / 2;
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types.addFunc(new Type[] { Type.I32, Type.I32 }, new Type[] { Type.I32 })
				.addFunc(new Type[0], new Type[0])
				.addFunc(new Type[0], new Type[] { Type.I32 }))
			.writeFunction(functions -> {
				functions.addFunction(0).addFunction(1).addFunction(1).addFunction(2).addFunction(1);
				for (int i = 0; i < spare; i++) {
					functions.addFunction(1);
				}
			})
			.writeMemory(memories -> memories.addMemory(1))
			.writeGlobal(globals -> {
				for (int k = 0; k < literals.size(); k++) {
					globals.addGlobal(Type.I32, Mutability.VAR, w -> w.write(Instruction.I32_CONST).write(0));
				}
			})
			.writeExport(exports -> exports.addExport("sum", ExternalKind.FUNCTION, 3))
			.writeStartSection(1)
			.writeCode(code -> {
				code.addFunction(body(w -> {
					w.write(Instruction.GET_LOCAL, 0, Instruction.I32_CONST);
					w.writeSignedLeb128(1000);
					w.write(Instruction.I32_MUL, Instruction.GET_LOCAL, 1, Instruction.I32_ADD);
				}));
				code.addFunction(body(w -> {
					literals(w, literals, 0, half);
					w.write(Instruction.CALL, 2);
				}));
				code.addFunction(body(w -> literals(w, literals, half, literals.size())));
				code.addFunction(body(w -> {
					w.write(Instruction.I32_CONST, 0);
					for (int i = 0; i < rounds * literals.size(); i++) {
						int k = i % literals.size();
						w.write(Instruction.GET_GLOBAL);
						w.writeUnsignedLeb128(k);
						w.write(Instruction.I32_CONST);
						w.writeSignedLeb128(factor.applyAsInt(k));
						w.write(Instruction.I32_MUL, Instruction.I32_ADD);
					}
					for (int k = 0; k < AGAIN; k++) {
						w.write(Instruction.GET_GLOBAL, Math.min(7, literals.size() - 1), Instruction.I32_ADD);
					}
					w.write(Instruction.I32_CONST, 0, Instruction.I32_CONST, 4, Instruction.CALL, 0,
							Instruction.I32_ADD);
				}));
				code.addFunction(body(
						w -> w.write(Instruction.I32_CONST, 1, Instruction.SET_GLOBAL, literals.size() > 3 ? 3 : 0)));
				for (int i = 0; i < spare; i++) {
					code.addFunction(body(w -> {
					}));
				}
			})
			.writeDataSection(data -> data.addActiveData(0, 0, memory));
		return out.toByteArray();
	}

	private static void literals(WasmWriter w, List<int[]> literals, int from, int to) {
		for (int k = from; k < to; k++) {
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(literals.get(k)[0]);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(literals.get(k)[1]);
			w.write(Instruction.CALL, 0, Instruction.SET_GLOBAL);
			w.writeUnsignedLeb128(k);
		}
	}

	private static byte[] body(java.util.function.Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write(0);
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	private static String sum(byte[] module, String name) throws Exception {
		String path = Files.createTempDirectory("literal-table").resolve(name + ".wasm").toString();
		wasmtime.copyFileToContainer(Transferable.of(module), path);
		HostWasmtime.ExecResult result = wasmtime.execInContainer("wasmtime", "run", "--invoke", "sum", path);
		assertThat(result.getExitCode()).as("stderr: %s", result.getStderr()).isZero();
		return result.getStdout().strip();
	}

	@Test
	void theStartFunctionsLiteralsAreReadFromATableAcrossTheFunctionItCalls() throws Exception {
		// Literals end to end with a gap now and then -- one of 300, and one 200 long, so
		// an entry takes two bytes -- in no order, and one that starts where another
		// does and runs further: by offset it overlaps the one before, and keeps its
		// instructions.
		List<int[]> literals = new ArrayList<>();
		int offset = 100;
		for (int k = 0; k < 150; k++) {
			int length = k == 50 ? 200 : 1 + k % 9;
			literals.add(new int[] { offset, length });
			offset += length + (k % 10 == 9 ? 5 : 0) + (k == 70 ? 300 : 0);
		}
		literals.add(new int[] { literals.get(3)[0], literals.get(3)[1] + 4 });
		Collections.shuffle(literals, new Random(1));
		int expected = AGAIN * (literals.get(7)[0] * 1000 + literals.get(7)[1]) + 4;
		for (int k = 0; k < literals.size(); k++) {
			expected += (literals.get(k)[0] * 1000 + literals.get(k)[1]) * (k + 1);
		}
		byte[] unquoted = { 1, 1, 1, 1 };
		byte[] module = module(literals, unquoted);

		byte[] tabled = WasmLiteralTable.rewrite(module, f -> f == 0);

		assertThat(tabled.length).isLessThan(module.length);
		assertThat(sum(tabled, "tabled")).isEqualTo(sum(module, "spelled")).isEqualTo(String.valueOf(expected));
		// A table costs more than two literals save.
		byte[] few = module(literals.subList(0, 2), unquoted);
		assertThat(WasmLiteralTable.rewrite(few, f -> f == 0)).isSameAs(few);

		// At the size levels the literals are elements of one array, the one built where
		// it is read with them; global 3 stays, assigned elsewhere too, and so does the
		// one that overlaps. The one read in many places gets a global again.
		byte[] held = WasmIndexOrder.reorder(WasmLiteralTable.rewrite(module, f -> f == 0, true)).module();
		byte[] settled = WasmIndexOrder.reorder(WasmLiteralArray.settle(held)).module();

		assertThat(held.length).isLessThan(WasmIndexOrder.reorder(tabled).module().length);
		assertThat(settled.length).isLessThan(held.length);
		assertThat(sum(held, "held")).isEqualTo(sum(settled, "settled")).isEqualTo(String.valueOf(expected));
		assertThat(globals(module)).isEqualTo(151);
		assertThat(globals(held)).isEqualTo(3);
		assertThat(globals(settled)).isEqualTo(4);
		assertThat(WasmLiteralArray.settle(tabled)).isSameAs(tabled);
		assertThat(WasmLiteralTable.rewrite(few, f -> f == 0, true)).isSameAs(few);

		// The array is weighed as the passes behind leave it. Of two hundred functions
		// its reader, the last, has a short index once they are in the order of their
		// uses; and where one instruction stands behind many reads, the reader's call
		// goes into the function those places share.
		byte[] often = module(literals, unquoted, 4, 200, k -> k + 1);
		byte[] read = WasmLiteralTable.rewrite(often, f -> f == 0, true);
		byte[] tabledOften = WasmLiteralTable.rewrite(often, f -> f == 0);
		assertThat(read.length).isGreaterThan(tabledOften.length);
		assertThat(WasmIndexOrder.reorder(read).module().length)
			.isLessThan(WasmIndexOrder.reorder(tabledOften).module().length);
		byte[] alike = module(literals, unquoted, 5, 0, k -> 3);
		byte[] readAlike = WasmIndexOrder.reorder(WasmLiteralTable.rewrite(alike, f -> f == 0, true)).module();
		byte[] tabledAlike = WasmIndexOrder.reorder(WasmLiteralTable.rewrite(alike, f -> f == 0)).module();
		assertThat(readAlike.length).isGreaterThan(tabledAlike.length);
		assertThat(outlined(readAlike).length).isLessThan(outlined(tabledAlike).length);
		assertThat(sum(outlined(readAlike), "alike")).isEqualTo(sum(alike, "alike-spelled"));

		// A text between two double quotes tells its own length: of those the table has
		// how many stand one behind another, and the length of one that is a quote alone,
		// of one with a quote inside and of the ones no quote is around.
		byte[] texts = new byte[offset];
		Arrays.fill(texts, (byte) 'x');
		Arrays.fill(texts, 0, 4, (byte) 1);
		for (int[] literal : literals) {
			if (literal[1] < 200) {
				texts[literal[0]] = '"';
				texts[literal[0] + literal[1] - 1] = '"';
			}
			if (literal[1] == 9) {
				texts[literal[0] + 3] = '"';
			}
		}
		byte[] written = module(literals, texts);
		byte[] counted = WasmLiteralTable.rewrite(written, f -> f == 0, true);
		assertThat(written.length - counted.length)
			.isGreaterThan(module.length - WasmLiteralTable.rewrite(module, f -> f == 0, true).length);
		assertThat(sum(counted, "counted")).isEqualTo(String.valueOf(expected));
		assertThat(sum(WasmLiteralArray.settle(counted), "counted-settled")).isEqualTo(String.valueOf(expected));
	}

	private static byte[] outlined(byte[] module) {
		return WasmOutliner.outline(module, f -> false, f -> false).module();
	}

	private static int globals(byte[] module) {
		return WasmSections.scanGlobalEntries(
				java.util.Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(module), 6)).payload())
			.size();
	}

}
