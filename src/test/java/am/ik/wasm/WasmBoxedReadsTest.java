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
 * An integer read off an {@code i31} or a boxing struct, on hand-assembled modules: the
 * {@code i31} arm stays at the site and the struct's arm is one function a struct and
 * field width, where the sites pay for it.
 */
class WasmBoxedReadsTest {

	// Type 0: struct { i64 }; type 1: (eqref) -> i64, the sites'; type 2: (eqref) ->
	// eqref.
	private static byte[] module(List<byte[]> bodies) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types
				.addRecGroup(group -> group.addSubFinalStruct(fields -> fields.addField(false, w -> w.write(Type.I64))))
				.addFunc(new Type[] { Type.EQ }, new Type[] { Type.I64 })
				.addFunc(new Type[] { Type.EQ }, new Type[] { Type.EQ }))
			.writeFunction(functions -> {
				for (int i = 0; i < bodies.size(); i++) {
					functions.addFunction(1);
				}
			})
			.writeExport(exports -> {
				for (int i = 0; i < bodies.size(); i++) {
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

	private static void op(WasmWriter w, int opcode, int immediate) {
		w.write(opcode);
		w.writeUnsignedLeb128(immediate);
	}

	// The parameter read as an integer: an i31's value, else the struct's field, which
	// traps where it is no value of `extend`'s width (0 for any); `again` reads the
	// trap's local once more behind the site; `teed` reads a local the site's first
	// instruction stores the parameter in.
	private static byte[] site(int extend, boolean again, boolean teed) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write(2);
		w.write(1);
		w.write(Type.I64);
		w.write(1);
		w.writeRefType(true, Type.EQ.code());
		int read = teed ? 2 : 0;
		op(w, Instruction.GET_LOCAL, 0);
		if (teed) {
			op(w, Instruction.TEE_LOCAL, 2);
		}
		w.write(Instruction.GC_PREFIX, Instruction.REF_TEST);
		w.writeHeapType(0x6C);
		w.write(Instruction.IF);
		w.write(Type.I64);
		op(w, Instruction.GET_LOCAL, read);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(0x6C);
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
		w.write(0xAC); // i64.extend_i32_s
		w.write(Instruction.ELSE);
		op(w, Instruction.GET_LOCAL, read);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(0);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(0);
		w.writeUnsignedLeb128(0);
		if (extend != 0) {
			op(w, Instruction.TEE_LOCAL, 1);
			w.write(extend);
			op(w, Instruction.GET_LOCAL, 1);
			w.write(0x52); // i64.ne
			w.write(Instruction.IF);
			w.write(0x40);
			w.write(Instruction.UNREACHABLE);
			w.write(Instruction.END);
			op(w, Instruction.GET_LOCAL, 1);
		}
		w.write(Instruction.END);
		if (again) {
			w.write(Instruction.DROP);
			op(w, Instruction.GET_LOCAL, 1);
		}
		w.write(Instruction.END);
		return out.toByteArray();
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
				case Instruction.GET_LOCAL, Instruction.TEE_LOCAL, Instruction.CALL, Instruction.BR ->
					String.format("%02x %d", in.op, in.a);
				case Instruction.GC_PREFIX -> String.format("fb %02x", in.sub);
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
			Path file = Files.createTempFile("boxed-reads", ".wasm");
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
	void theBoxedArmsOfOneStructAndWidthCallOneFunctionAndTheI31ArmStays() {
		byte[] wide = site(0xC4, false, false);
		byte[] module = module(
				List.of(wide, wide, site(0xC4, false, true), site(0xC4, true, false), site(0, false, false)));
		validate(module);

		byte[] outlined = WasmBoxedReads.outline(module);

		validate(outlined);
		assertThat(outlined.length).isLessThan(module.length);
		// The value, the two blocks over it, the i31 arm, the call of function 5.
		List<String> site = List.of("20 0", "02", "02", "fb 19", "fb 1d", "ac", "0c 1", "0b", "10 5", "0b", "0b");
		for (int f = 0; f < 2; f++) {
			assertThat(code(outlined, f)).containsExactlyElementsOf(site);
		}
		// A site whose first instruction stores the value keeps it in front of the
		// blocks.
		assertThat(code(outlined, 2)).containsExactly("20 0", "22 2", "02", "02", "fb 19", "fb 1d", "ac", "0c 1", "0b",
				"10 5", "0b", "0b");
		// A local the trap wrote and something else reads is still written.
		assertThat(code(outlined, 3)).containsExactly("20 0", "02", "02", "fb 19", "fb 1d", "ac", "0c 1", "0b", "10 5",
				"0b", "22 1", "1a", "20 1", "0b");
		// The one read of any width pays for no function of its own.
		assertThat(code(outlined, 4)).isEqualTo(code(module, 4));
		// The function is of the sites' type, (eqref) -> i64, and reads as the arm did.
		assertThat(WasmSections.parseFunctionSection(
				Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(outlined), 3)).payload()))
			.containsExactly(1, 1, 1, 1, 1, 1);
		assertThat(code(outlined, 5)).containsExactly("20 0", "fb 16", "fb 02", "22 1", "c4", "20 1", "52", "04", "00",
				"0b", "20 1", "0b");
		assertThat(WasmBoxedReads.outline(outlined)).isEqualTo(outlined);
		// One site pays for no function.
		byte[] alone = module(List.of(wide));
		assertThat(WasmBoxedReads.outline(alone)).isEqualTo(alone);
	}

}
