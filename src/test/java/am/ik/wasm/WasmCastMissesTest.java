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
 * The re-read behind a block a failed cast alone leaves, on hand-assembled modules: the
 * {@code drop; local.get L} goes where the cast of {@code L} is the only way to the end,
 * and stays where another branch reaches it.
 */
class WasmCastMissesTest {

	private static byte[] module(byte[] site) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			// Type 0: (eqref) -> eqref.
			.writeTypeSection(types -> types.addFunc(new Type[] { Type.EQ }, new Type[] { Type.EQ }))
			.writeFunction(functions -> {
				functions.addFunction(0);
				functions.addFunction(0);
			})
			.writeExport(exports -> exports.addExport("f", ExternalKind.FUNCTION, 1))
			.writeCode(code -> {
				code.addFunction(body(w -> {
					w.write(Instruction.GET_LOCAL);
					w.writeUnsignedLeb128(0);
				}));
				code.addFunction(site);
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

	// An i31 read inline, anything else handed to function 0; `hit` is what the inner
	// block does with the i31 before it leaves.
	private static void site(WasmWriter w, Consumer<WasmWriter> hit) {
		w.write(Instruction.BLOCK);
		w.write(Type.EQ.code());
		w.write(Instruction.BLOCK);
		w.write(Type.EQ.code());
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.BR_ON_CAST_FAIL);
		w.write(0x01);
		w.writeUnsignedLeb128(0);
		w.writeHeapType(Type.EQ);
		w.writeHeapType(Type.I31);
		hit.accept(w);
		w.write(Instruction.BR);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.END);
		w.write(Instruction.DROP);
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.END);
	}

	private static List<String> code(byte[] module) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		WasmCodeModel.TypeSection types = WasmCodeModel
			.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, 1)).payload());
		byte[] entry = WasmSections.parseCodeEntries(Objects.requireNonNull(WasmSections.find(sections, 10)).payload())
			.get(1);
		List<String> out = new ArrayList<>();
		for (Instr in : WasmCodeModel.decode(entry, types).code()) {
			out.add(String.format("%02x", in.op));
		}
		return out;
	}

	private static void validate(byte[] module) {
		try {
			if (new ProcessBuilder("which", "wasm-tools").start().waitFor() != 0) {
				return;
			}
			Path file = Files.createTempFile("cast-misses", ".wasm");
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
	void theValueAFailedCastLeavesWithIsNotReadAgainWhereNothingElseReachesTheEnd() {
		byte[] module = module(body(w -> site(w, hit -> {
		})));

		byte[] rewritten = WasmCastMisses.rewrite(module);

		validate(rewritten);
		// block block local.get br_on_cast_fail br end call end, then the body's end.
		assertThat(code(rewritten)).containsExactly("02", "02", "20", "fb", "0c", "0b", "10", "0b", "0b");
		assertThat(WasmCastMisses.rewrite(rewritten)).isEqualTo(rewritten);
		// One read where the other's cast holds: its block opens behind the other's and
		// ends in front of it.
		byte[] nested = WasmCastMisses.rewrite(module(body(w -> site(w, hit -> {
			hit.write(Instruction.DROP);
			site(hit, inner -> {
			});
		}))));
		validate(nested);
		assertThat(code(nested)).containsExactly("02", "02", "20", "fb", "1a", "02", "02", "20", "fb", "0c", "0b", "10",
				"0b", "0c", "0b", "10", "0b", "0b");
		// Another branch to the inner block's end carries a value of its own.
		byte[] branching = module(body(w -> site(w, hit -> {
			hit.write(Instruction.I32_CONST);
			hit.writeSignedLeb128(0);
			hit.write(Instruction.BR_IF);
			hit.writeUnsignedLeb128(0);
		})));
		assertThat(WasmCastMisses.rewrite(branching)).isEqualTo(branching);
	}

}
