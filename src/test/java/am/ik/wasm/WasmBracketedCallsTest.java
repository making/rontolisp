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
 * A call between stores of constants to one global, on hand-assembled modules: the sites
 * of one callee and constants become calls of one function of the callee's type doing all
 * of it, where they pay for it.
 */
class WasmBracketedCallsTest {

	private static byte[] module(List<byte[]> bodies) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			// Type 0: (i32) -> i32.
			.writeTypeSection(types -> types.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 }))
			.writeFunction(functions -> {
				for (int i = 0; i < bodies.size(); i++) {
					functions.addFunction(0);
				}
			})
			.writeGlobal(globals -> globals.add(w -> {
				w.write(Type.I32);
				w.write(Mutability.VAR.code());
				w.write(Instruction.I32_CONST);
				w.writeSignedLeb128(0);
				w.write(Instruction.END);
			}))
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

	private static void op(WasmWriter w, int opcode, int immediate) {
		w.write(opcode);
		w.writeUnsignedLeb128(immediate);
	}

	private static void store(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
		op(w, Instruction.SET_GLOBAL, 0);
	}

	// The callee's argument, the register set, the call, and the register cleared unless
	// the callee never returns.
	private static byte[] site(int value, boolean cleared) {
		return body(w -> {
			op(w, Instruction.GET_LOCAL, 0);
			store(w, value);
			op(w, Instruction.CALL, 0);
			if (cleared) {
				store(w, 0);
			}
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
			out.add(in.op == Instruction.END ? "end" : String.format("%02x %d", in.op, in.a));
		}
		return out;
	}

	private static void validate(byte[] module) {
		try {
			if (new ProcessBuilder("which", "wasm-tools").start().waitFor() != 0) {
				return;
			}
			Path file = Files.createTempFile("bracketed-calls", ".wasm");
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
	void theSitesOfOneCalleeAndConstantsCallOneFunctionDoingAllOfIt() {
		byte[] callee = body(w -> op(w, Instruction.GET_LOCAL, 0));
		// Three sites under the register's 7 and four under its 9 with no clear, as in
		// front of a callee that never returns; one site under 8, which pays for no
		// function, and one under 7 in a function not named.
		List<byte[]> bodies = List.of(callee, site(7, true), site(7, true), site(7, true), site(9, false),
				site(9, false), site(9, false), site(9, false), site(8, true), site(7, true));
		byte[] module = module(bodies);

		byte[] outlined = WasmBracketedCalls.outline(module, f -> f != 9);

		validate(outlined);
		assertThat(outlined.length).isLessThan(module.length);
		assertThat(code(outlined, 1)).containsExactly("20 0", "10 10", "end");
		assertThat(code(outlined, 3)).isEqualTo(code(outlined, 1));
		assertThat(code(outlined, 4)).containsExactly("20 0", "10 11", "end");
		assertThat(code(outlined, 7)).isEqualTo(code(outlined, 4));
		assertThat(code(outlined, 8)).isEqualTo(code(module, 8));
		assertThat(code(outlined, 9)).isEqualTo(code(module, 9));
		// Each function has the callee's type and does what the sites did.
		assertThat(code(outlined, 10)).containsExactly("41 7", "24 0", "20 0", "10 0", "41 0", "24 0", "end");
		assertThat(code(outlined, 11)).containsExactly("41 9", "24 0", "20 0", "10 0", "end");
		assertThat(WasmBracketedCalls.outline(outlined, f -> f != 9)).isEqualTo(outlined);
		// A site of each alone pays for nothing.
		byte[] alone = module(List.of(callee, site(7, true), site(9, false)));
		assertThat(WasmBracketedCalls.outline(alone, f -> true)).isEqualTo(alone);
	}

}
