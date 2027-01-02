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
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A local's null test that calls a function when it is null, on hand-assembled modules:
 * the sites of one call and type become calls of one function doing the test on its
 * parameter, where they pay for it.
 */
class WasmNullTestsTest {

	private static byte[] module(List<byte[]> bodies) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			// Type 0: (eqref) -> eqref; type 1: () -> eqref.
			.writeTypeSection(types -> types.addFunc(new Type[] { Type.EQ }, new Type[] { Type.EQ })
				.addFunc(new Type[] {}, new Type[] { Type.EQ }))
			.writeFunction(functions -> {
				functions.addFunction(1);
				for (int i = 1; i < bodies.size(); i++) {
					functions.addFunction(0);
				}
			})
			.writeExport(exports -> {
				for (int i = 1; i < bodies.size(); i++) {
					exports.addExport("f" + i, ExternalKind.FUNCTION, i);
				}
			})
			.writeCode(code -> {
				for (byte[] body : bodies) {
					code.addFunction(body);
				}
			});
		return out.toByteArray();
	}

	private static byte[] body(Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write(0);
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	// The parameter tested; null answered by a call of function 0.
	private static byte[] site() {
		return body(w -> {
			w.write(Instruction.GET_LOCAL);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.REF_IS_NULL);
			w.write(Instruction.IF);
			w.write(Type.EQ.code());
			w.write(Instruction.CALL);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.ELSE);
			w.write(Instruction.GET_LOCAL);
			w.writeUnsignedLeb128(0);
			w.write(Instruction.END);
		});
	}

	private static List<String> code(byte[] module, int definedIndex) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		WasmCodeModel.TypeSection types = WasmCodeModel
			.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, 1)).payload());
		byte[] entry = WasmSections.parseCodeEntries(Objects.requireNonNull(WasmSections.find(sections, 10)).payload())
			.get(definedIndex);
		List<String> out = new ArrayList<>();
		for (Instr in : WasmCodeModel.decode(entry, types).code()) {
			out.add(switch (in.op) {
				case Instruction.GET_LOCAL, Instruction.CALL -> String.format("%02x %d", in.op, in.a);
				default -> String.format("%02x", in.op);
			});
		}
		return out;
	}

	private static void validate(byte[] module) {
		try {
			if (new ProcessBuilder("which", "wasm-tools").start().waitFor() != 0) {
				return;
			}
			Path file = Files.createTempFile("null-tests", ".wasm");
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
	void theNullTestsOfOneCallCallOneFunctionTestingItsParameter() {
		byte[] answer = body(w -> {
			w.write(Instruction.REF_NULL);
			w.write(Type.EQ.code());
		});
		byte[] module = module(List.of(answer, site(), site(), site(), site()));

		byte[] outlined = WasmNullTests.outline(module, f -> f != 4);

		validate(outlined);
		assertThat(outlined.length).isLessThan(module.length);
		for (int f = 1; f <= 3; f++) {
			assertThat(code(outlined, f)).containsExactly("20 0", "10 5", "0b");
		}
		// The one not named stays as it is.
		assertThat(code(outlined, 4)).isEqualTo(code(module, 4));
		// The function has the sites' type, (eqref) -> eqref, and does what they did.
		assertThat(WasmSections.parseFunctionSection(
				Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(outlined), 3)).payload()))
			.containsExactly(1, 0, 0, 0, 0, 0);
		assertThat(code(outlined, 5)).isEqualTo(code(module, 1));
		assertThat(WasmNullTests.outline(outlined, f -> f != 4)).isEqualTo(outlined);
		// One site pays for no function.
		byte[] alone = module(List.of(answer, site()));
		assertThat(WasmNullTests.outline(alone, f -> true)).isEqualTo(alone);
	}

}
