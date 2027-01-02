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
 * An integer read with its two traps, on hand-assembled modules: the sites of one callee
 * and field width become calls of one function doing the call and both traps, where they
 * pay for it.
 */
class WasmCheckedReadsTest {

	private static byte[] module(List<byte[]> bodies) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			// Type 0: (i32) -> (i64 i32); type 1: (i32) -> i64.
			.writeTypeSection(types -> types.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I64, Type.I32 })
				.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I64 }))
			.writeFunction(functions -> {
				functions.addFunction(0);
				for (int i = 1; i < bodies.size(); i++) {
					functions.addFunction(1);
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

	private static byte[] body(boolean i64Local, Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		if (i64Local) {
			w.write(1);
			w.write(1);
			w.write(Type.I64);
		}
		else {
			w.write(0);
		}
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	private static void op(WasmWriter w, int opcode, int immediate) {
		w.write(opcode);
		w.writeUnsignedLeb128(immediate);
	}

	private static void trap(WasmWriter w) {
		w.write(Instruction.IF);
		w.write(0x40);
		w.write(Instruction.UNREACHABLE);
		w.write(Instruction.END);
	}

	// The parameter read as an integer, trapping where it is none and where it is no
	// 32-bit value.
	private static byte[] site() {
		return body(true, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.CALL, 0);
			w.write(0x45); // i32.eqz
			trap(w);
			op(w, Instruction.TEE_LOCAL, 1);
			w.write(0xC4); // i64.extend32_s
			op(w, Instruction.GET_LOCAL, 1);
			w.write(0x52); // i64.ne
			trap(w);
			op(w, Instruction.GET_LOCAL, 1);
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
				case Instruction.GET_LOCAL, Instruction.SET_LOCAL, Instruction.TEE_LOCAL, Instruction.CALL ->
					String.format("%02x %d", in.op, in.a);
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
			Path file = Files.createTempFile("checked-reads", ".wasm");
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
	void theReadsOfOneCalleeAndWidthCallOneFunctionTrappingAsTheyDid() {
		byte[] reading = body(false, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			w.write(0xAC); // i64.extend_i32_s
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(1);
		});
		byte[] module = module(List.of(reading, site(), site(), site(), site()));

		byte[] outlined = WasmCheckedReads.outline(module, f -> f != 4);

		validate(outlined);
		assertThat(outlined.length).isLessThan(module.length);
		for (int f = 1; f <= 3; f++) {
			assertThat(code(outlined, f)).containsExactly("20 0", "10 5", "21 1", "20 1", "0b");
		}
		// The one not named stays as it is.
		assertThat(code(outlined, 4)).isEqualTo(code(module, 4));
		// The function has the sites' type, (i32) -> i64, and does what they did.
		assertThat(WasmSections.parseFunctionSection(
				Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(outlined), 3)).payload()))
			.containsExactly(0, 1, 1, 1, 1, 1);
		assertThat(code(outlined, 5)).isEqualTo(code(module, 1));
		assertThat(WasmCheckedReads.outline(outlined, f -> f != 4)).isEqualTo(outlined);
		// One site pays for no function.
		byte[] alone = module(List.of(reading, site()));
		assertThat(WasmCheckedReads.outline(alone, f -> true)).isEqualTo(alone);
	}

}
