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
 * The renumbering of a module's functions, globals and types on a hand-assembled module:
 * what the code names most takes the one-byte indices, the rest keeps its order, a global
 * still follows the one its initializer reads, a recursion group moves whole behind the
 * groups it names, every reference follows what it named, and a type or a global nothing
 * names goes.
 */
class WasmIndexOrderTest {

	private static final int FUNCTIONS = 200;

	// Globals 0-127 function 1 reads once each; 128 function 0 and the initializer of 129
	// read, 130 only the initializer of 131, and no one that.
	private static final int GLOBALS = 132;

	// Types 0-127 function 1 names once each; 128 a struct, the group of 129 and 130 a
	// struct naming 128 and the type of every function. 131 only 132 names, and no one
	// that.
	private static final int PLAIN_TYPES = 128;

	private static final int FUNCTION_TYPE = PLAIN_TYPES + 2;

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

	// Function 0, exported, calls 150 five times and 2 once, reads global 129 three
	// times and 128 twice, and pushes a null of type 128; every other function answers
	// its index. Global 129 is initialized from 128.
	private static byte[] module() {
		List<byte[]> bodies = new ArrayList<>();
		bodies.add(body(w -> {
			for (int i = 0; i < 5; i++) {
				op(w, Instruction.CALL, 150);
				w.write(Instruction.DROP);
			}
			op(w, Instruction.CALL, 2);
			w.write(Instruction.DROP);
			for (int i = 0; i < 3; i++) {
				op(w, Instruction.GET_GLOBAL, 129);
				w.write(Instruction.DROP);
			}
			for (int i = 0; i < 2; i++) {
				op(w, Instruction.GET_GLOBAL, 128);
				w.write(Instruction.DROP);
			}
			w.write(Instruction.REF_NULL);
			w.writeSignedLeb128(PLAIN_TYPES);
			w.write(Instruction.DROP);
			w.write(Instruction.I32_CONST);
			w.writeSignedLeb128(0);
		}));
		for (int f = 1; f < FUNCTIONS; f++) {
			int value = f;
			bodies.add(body(w -> {
				for (int t = 0; value == 1 && t < PLAIN_TYPES; t++) {
					w.write(Instruction.REF_NULL);
					w.writeSignedLeb128(t);
					w.write(Instruction.DROP);
					op(w, Instruction.GET_GLOBAL, t);
					w.write(Instruction.DROP);
				}
				w.write(Instruction.I32_CONST);
				w.writeSignedLeb128(value);
			}));
		}
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm").writeLittleEndian4(1).writeTypeSection(types -> {
			for (int t = 0; t < PLAIN_TYPES; t++) {
				// Seven parameters, i32 or i64 by the bits of t: no two types alike.
				Type[] params = new Type[7];
				for (int bit = 0; bit < params.length; bit++) {
					params[bit] = (t >> bit & 1) == 0 ? Type.I32 : Type.I64;
				}
				types.addFunc(params, new Type[] {});
			}
			types.addRecGroup(
					group -> group.addSubFinalStruct(fields -> fields.addField(false, w -> w.write(Type.I32))));
			types.addRecGroup(group -> group.addSubFinalStruct(fields -> fields.addField(false, w -> {
				w.write(Type.REFNULL.code());
				w.writeSignedLeb128(PLAIN_TYPES);
			})).addSubFinalFunc(new Type[] {}, new Type[] { Type.I32 }));
			types
				.addRecGroup(group -> group.addSubFinalStruct(fields -> fields.addField(true, w -> w.write(Type.I64))));
			types.addRecGroup(group -> group.addSubFinalStruct(fields -> fields.addField(true, w -> {
				w.write(Type.REFNULL.code());
				w.writeSignedLeb128(FUNCTION_TYPE + 1);
			})));
		}).writeFunction(functions -> {
			for (int f = 0; f < FUNCTIONS; f++) {
				functions.addFunction(FUNCTION_TYPE);
			}
		}).writeGlobal(globals -> {
			for (int g = 0; g < GLOBALS; g++) {
				int index = g;
				globals.add(w -> {
					w.write(Type.I32);
					w.write(Mutability.CONST.code());
					if (index == 129 || index == 131) {
						op(w, Instruction.GET_GLOBAL, index - 1);
					}
					else {
						w.write(Instruction.I32_CONST);
						w.writeSignedLeb128(index);
					}
					w.write(Instruction.END);
				});
			}
		}).writeExport(exports -> exports.addExport("main", ExternalKind.FUNCTION, 0)).writeCode(code -> {
			for (byte[] b : bodies) {
				code.addFunction(b);
			}
		});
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
			if (in.op != Instruction.DROP && in.op != Instruction.END) {
				out.add(String.format("%02x %d", in.op, in.a));
			}
		}
		return out;
	}

	private static void validate(byte[] module) {
		try {
			if (new ProcessBuilder("which", "wasm-tools").start().waitFor() != 0) {
				return;
			}
			Path file = Files.createTempFile("index-order", ".wasm");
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
	void whatTheCodeNamesMostTakesTheShortIndices() {
		byte[] module = module();

		WasmIndexOrder.Reordered reordered = WasmIndexOrder.reorder(module);

		byte[] out = reordered.module();
		validate(out);
		assertThat(out.length).isLessThan(module.length);
		int[] remap = Objects.requireNonNull(reordered.funcRemap());
		// 150 takes the last one-byte index, the functions of each length in their order:
		// 127 moves out to the first two-byte one.
		assertThat(remap[150]).isEqualTo(127);
		assertThat(remap[127]).isEqualTo(128);
		assertThat(remap[0]).isZero();
		assertThat(remap[2]).isEqualTo(2);
		assertThat(remap[199]).isEqualTo(199);
		assertThat(WasmExports.names(out)).containsExactly("main");
		assertThat(code(out, 127)).containsExactly("41 150");
		// Globals 128 and 129 take the last one-byte indices, 129 still after 128, whose
		// value its initializer reads; 131 goes, and 130 with it.
		assertThat(code(out, 0)).containsExactly("10 127", "10 127", "10 127", "10 127", "10 127", "10 2", "23 127",
				"23 127", "23 127", "23 126", "23 126", "d0 61", "41 0");
		// The functions' type takes the last index a signed LEB128 byte holds, its group
		// whole behind the struct it names; the types of each length keep their order:
		// 0-60 in front, 125-127 out to two-byte ones.
		List<WasmSections.Section> sections = WasmSections.parseSections(out);
		assertThat(WasmSections.parseFunctionSection(Objects.requireNonNull(WasmSections.find(sections, 3)).payload()))
			.containsOnly(63);
		List<WasmSections.TypeEntry> types = WasmSections
			.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, 1)).payload());
		assertThat(types.get(62).typeCount()).isEqualTo(2);
		assertThat(types.get(62).refs()).extracting(WasmSections.Ref::index).containsExactly(61);
		assertThat(types).hasSize(PLAIN_TYPES + 2);
		assertThat(WasmSections.scanGlobalEntries(Objects.requireNonNull(WasmSections.find(sections, 6)).payload()))
			.hasSize(130);
		assertThat(WasmIndexOrder.reorder(out).module()).isEqualTo(out);
	}

	// A slot of a table and a declaration are a use each: 160 in five slots and 170
	// declared go in front of 126, no one's; the slots keep their order, a function a
	// slot names is declared by it, and the declarations are sorted.
	@Test
	void theFunctionsASegmentNamesFollow() {
		List<WasmSections.Section> sections = new ArrayList<>(WasmSections.parseSections(module()));
		sections.add(2, new WasmSections.Section(4, new byte[] { 1, 0x70, 0, 7 }));
		sections
			.add(sections.size() - 1,
					new WasmSections.Section(9,
							WasmSections.elementPayload(List.of(
									new WasmSections.ElementSegment(1, new int[] { 160, 3, 160, 160, 160, 160 }),
									new WasmSections.ElementSegment(-1, new int[] { 170, 3, 0, 170 })))));
		byte[] module = WasmSections.assemble(sections);
		validate(module);

		WasmIndexOrder.Reordered reordered = WasmIndexOrder.reorder(module);

		validate(reordered.module());
		int[] remap = Objects.requireNonNull(reordered.funcRemap());
		assertThat(remap[150]).isEqualTo(125);
		assertThat(remap[160]).isEqualTo(126);
		assertThat(remap[170]).isEqualTo(127);
		List<WasmSections.ElementSegment> elements = Objects.requireNonNull(WasmSections
			.parseElements(Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(reordered.module()), 9))
				.payload()));
		assertThat(elements).hasSize(2);
		assertThat(elements.get(0).offset()).isEqualTo(1);
		assertThat(elements.get(0).funcs()).containsExactly(126, 3, 126, 126, 126, 126);
		assertThat(elements.get(1).declares()).isTrue();
		assertThat(elements.get(1).funcs()).containsExactly(0, 127);
	}

}
