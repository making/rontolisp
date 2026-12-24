package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import am.ik.wasm.WasmCodeModel.Instr;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * A field read again of one local, on a hand-assembled module: a read that stands in
 * front of another in a frame keeps its value for it, one whose cast branches too, one in
 * an arm of its own does not, nor one of a local the body assigns or of a field the
 * module stores, and every function answers what it answered.
 */
class WasmFieldsOnceTest {

	@TempDir
	Path tempDir;

	/** The functions with reads, in the order of {@link #module}. */
	private static final List<String> READERS = List.of("twice", "arms", "assigned", "nested", "alone", "branching",
			"behind");

	// Types: 0 an array of eqref, 1 struct { i32, slots } whose slots are read, 2 struct
	// { eqref, slots } whose slots a function stores; 3 (eqref) -> i32, 4 (i32) -> i32.
	// Function 0 stores a field: of type 2, or of type 1 where `stores`. Then the
	// readers, and behind them one each that makes an object of type 1 holding its
	// argument and twice that, and hands it to the reader ("run-" and the name); the
	// last hands "branching" what is no object ("miss").
	private static byte[] module(boolean stores) {
		List<byte[]> readers = List.of(
				// two reads, one behind the other
				body(w -> {
					element(w, 0);
					element(w, 1);
					w.write(Instruction.I32_ADD);
				}),
				// one in an arm of its own, then two behind it
				body(w -> {
					w.write(Instruction.I32_CONST);
					w.writeSignedLeb128(1);
					w.write(Instruction.IF, Type.I32.code());
					element(w, 0);
					w.write(Instruction.ELSE);
					w.write(Instruction.I32_CONST);
					w.writeSignedLeb128(0);
					w.write(Instruction.END);
					element(w, 1);
					element(w, 0);
					w.write(Instruction.I32_ADD);
					w.write(Instruction.I32_ADD);
				}),
				// the local is assigned between the two
				body(w -> {
					element(w, 0);
					op(w, Instruction.GET_LOCAL, 0);
					op(w, Instruction.SET_LOCAL, 0);
					element(w, 1);
					w.write(Instruction.I32_ADD);
				}),
				// the second in an arm behind the first
				body(w -> {
					element(w, 0);
					w.write(Instruction.I32_CONST);
					w.writeSignedLeb128(1);
					w.write(Instruction.IF, Type.I32.code());
					element(w, 1);
					w.write(Instruction.ELSE);
					w.write(Instruction.I32_CONST);
					w.writeSignedLeb128(0);
					w.write(Instruction.END);
					w.write(Instruction.I32_ADD);
				}),
				// one read pays for no local
				body(w -> element(w, 0)),
				// a read whose cast branches where it fails, then one behind it
				body(w -> {
					w.write(Instruction.BLOCK, Type.EQ.code());
					branching(w, 0);
					element(w, 1);
					w.write(Instruction.I32_ADD);
					w.write(Instruction.RETURN);
					w.write(Instruction.END);
					w.write(Instruction.DROP);
					w.write(Instruction.I32_CONST);
					w.writeSignedLeb128(-1);
				}),
				// a read, then one whose cast branches behind it
				body(w -> {
					element(w, 0);
					w.write(Instruction.DROP);
					w.write(Instruction.BLOCK, Type.EQ.code());
					branching(w, 1);
					w.write(Instruction.RETURN);
					w.write(Instruction.END);
					w.write(Instruction.DROP);
					w.write(Instruction.I32_CONST);
					w.writeSignedLeb128(-1);
				}));
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types.addRecGroup(group -> group.addSubFinalArray(w -> {
				w.writeRefType(true, Type.EQ.code());
				w.write(Mutability.VAR);
			}).addSubFinalStruct(fields -> fields.addField(true, w -> w.write(Type.I32)).addField(true, w -> {
				w.write(Type.REFNULL);
				w.writeHeapType(0);
			}))
				.addSubFinalStruct(
						fields -> fields.addField(true, w -> w.writeRefType(true, Type.EQ.code())).addField(true, w -> {
							w.write(Type.REFNULL);
							w.writeHeapType(0);
						})))
				.addFunc(new Type[] { Type.EQ }, new Type[] { Type.I32 })
				.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 }))
			.writeFunction(functions -> {
				for (int i = 0; i < 1 + READERS.size(); i++) {
					functions.addFunction(3);
				}
				for (int i = 0; i <= READERS.size(); i++) {
					functions.addFunction(4);
				}
			})
			.writeExport(exports -> {
				for (int i = 0; i < READERS.size(); i++) {
					exports.addExport("run-" + READERS.get(i), ExternalKind.FUNCTION, 1 + READERS.size() + i);
				}
				exports.addExport("miss", ExternalKind.FUNCTION, 1 + 2 * READERS.size());
			})
			.writeCode(code -> {
				int stored = stores ? 1 : 2;
				code.addFunction(body(w -> {
					op(w, Instruction.GET_LOCAL, 0);
					w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
					w.writeHeapType(stored);
					w.write(Instruction.REF_NULL);
					w.writeHeapType(0);
					w.write(Instruction.GC_PREFIX, Instruction.STRUCT_SET);
					w.writeUnsignedLeb128(stored);
					w.writeUnsignedLeb128(1);
					w.write(Instruction.I32_CONST);
					w.writeSignedLeb128(0);
				}));
				readers.forEach(code::addFunction);
				for (int i = 0; i < READERS.size(); i++) {
					int reader = 1 + i;
					code.addFunction(body(w -> {
						w.write(Instruction.I32_CONST);
						w.writeSignedLeb128(7);
						op(w, Instruction.GET_LOCAL, 0);
						w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
						op(w, Instruction.GET_LOCAL, 0);
						w.write(Instruction.I32_CONST);
						w.writeSignedLeb128(2);
						w.write(Instruction.I32_MUL);
						w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
						w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_FIXED);
						w.writeUnsignedLeb128(0);
						w.writeUnsignedLeb128(2);
						w.write(Instruction.GC_PREFIX, Instruction.STRUCT_NEW);
						w.writeUnsignedLeb128(1);
						op(w, Instruction.CALL, reader);
					}));
				}
				code.addFunction(body(w -> {
					op(w, Instruction.GET_LOCAL, 0);
					w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
					op(w, Instruction.CALL, 1 + READERS.indexOf("branching"));
				}));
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

	// The integer in a slot of the object in local 0: its slots read off it, then the
	// element.
	private static void element(WasmWriter w, int index) {
		op(w, Instruction.GET_LOCAL, 0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(1);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(1);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(index);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31.code());
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
	}

	// The integer in a slot of the object in local 0, the cast of the object leaving
	// the block around for anything else.
	private static void branching(WasmWriter w, int index) {
		op(w, Instruction.GET_LOCAL, 0);
		w.write(Instruction.GC_PREFIX, Instruction.BR_ON_CAST_FAIL);
		w.write(0x01);
		w.writeUnsignedLeb128(0);
		w.writeHeapType(Type.EQ.code());
		w.writeHeapType(1);
		w.write(Instruction.GC_PREFIX, Instruction.STRUCT_GET);
		w.writeUnsignedLeb128(1);
		w.writeUnsignedLeb128(1);
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(index);
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_GET);
		w.writeUnsignedLeb128(0);
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31.code());
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
	}

	// A reader's instructions but the elements' own: what reads the slots and what
	// holds them, and the blocks.
	private static List<String> code(byte[] module, String name) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		WasmCodeModel.TypeSection types = WasmCodeModel
			.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, 1)).payload());
		byte[] entry = WasmSections.parseCodeEntries(Objects.requireNonNull(WasmSections.find(sections, 10)).payload())
			.get(1 + READERS.indexOf(name));
		List<String> out = new ArrayList<>();
		for (Instr in : WasmCodeModel.decode(entry, types).code()) {
			switch (in.op) {
				case Instruction.GET_LOCAL, Instruction.SET_LOCAL, Instruction.TEE_LOCAL ->
					out.add(String.format("%02x %d", in.op, in.a));
				case Instruction.GC_PREFIX -> {
					if (in.sub == Instruction.STRUCT_GET || in.sub == Instruction.REF_CAST && in.a == 1
							|| in.isCastBranch()) {
						out.add(String.format("fb %02x", in.sub));
					}
				}
				case Instruction.BLOCK, Instruction.IF, Instruction.ELSE, Instruction.END ->
					out.add(String.format("%02x", in.op));
				default -> {
				}
			}
		}
		return out;
	}

	private void validate(byte[] module) throws Exception {
		assumeTrue(onPath("wasm-tools"), "wasm-tools not on PATH; skipping validation");
		Path file = this.tempDir.resolve("validated.wasm");
		Files.write(file, module);
		Process process = new ProcessBuilder("wasm-tools", "validate", file.toString()).redirectErrorStream(true)
			.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor()).as("wasm-tools validate failed:%n%s", output).isZero();
	}

	private String invoke(byte[] module, String export, int argument) throws Exception {
		Path file = this.tempDir.resolve("run.wasm");
		Files.write(file, module);
		Process process = new ProcessBuilder("wasmtime", "run", "--invoke", export, file.toString(),
				Integer.toString(argument))
			.redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null")))
			.start();
		String stdout = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		String stderr = new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor()).as("wasmtime run failed:%n%s", stderr).isZero();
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

	@Test
	void aFieldReadAgainBehindAReadOfItIsThatReadsValue() throws Exception {
		byte[] module = module(false);
		validate(module);

		byte[] once = WasmFieldsOnce.rewrite(module);

		validate(once);
		assertThat(once.length).isLessThan(module.length);
		// The first read keeps the slots in a local of its own, the second reads it.
		assertThat(code(once, "twice")).containsExactly("20 0", "fb 16", "fb 02", "22 1", "20 1", "0b");
		// A read in an arm of its own is not in front of what stands behind the if: the
		// first read there keeps the slots for the next.
		assertThat(code(once, "arms")).containsExactly("04", "20 0", "fb 16", "fb 02", "05", "0b", "20 0", "fb 16",
				"fb 02", "22 1", "20 1", "0b");
		// A local the body assigns may hold another object at the second read.
		assertThat(code(once, "assigned")).isEqualTo(code(module, "assigned"));
		// A read in an arm stands behind what is in front of the if.
		assertThat(code(once, "nested")).containsExactly("20 0", "fb 16", "fb 02", "22 1", "04", "20 1", "05", "0b",
				"0b");
		assertThat(code(once, "alone")).isEqualTo(code(module, "alone"));
		// A read whose cast branches keeps the slots for the read behind it as any
		// other.
		assertThat(code(once, "branching")).containsExactly("02", "20 0", "fb 19", "fb 02", "22 1", "20 1", "0b", "0b");
		// Behind a read it is a read of the local, its cast gone; the block the cast
		// left for goes with the blocks no branch names.
		assertThat(code(once, "behind")).containsExactly("20 0", "fb 16", "fb 02", "22 1", "02", "20 1", "0b", "0b");
		byte[] unwrapped = WasmUntargetedBlocks.unwrap(once);
		validate(unwrapped);
		assertThat(code(unwrapped, "behind")).containsExactly("20 0", "fb 16", "fb 02", "22 1", "20 1", "0b");
		assertThat(WasmFieldsOnce.rewrite(once)).isEqualTo(once);
		// A field the module stores may hold another value at the second read.
		byte[] storing = module(true);
		assertThat(WasmFieldsOnce.rewrite(storing)).isEqualTo(storing);
		assumeTrue(onPath("wasmtime"), "wasmtime not on PATH; skipping execution");
		for (String name : READERS) {
			assertThat(invoke(once, "run-" + name, 5)).as(name).isEqualTo(invoke(module, "run-" + name, 5));
			assertThat(invoke(unwrapped, "run-" + name, 5)).as(name).isEqualTo(invoke(module, "run-" + name, 5));
		}
		assertThat(invoke(once, "run-behind", 5)).isEqualTo("10");
		// What is no object leaves the block where the cast fails, as it did.
		assertThat(invoke(once, "miss", 5)).isEqualTo(invoke(module, "miss", 5)).isEqualTo("-1");
		assertThat(invoke(once, "run-twice", 5)).isEqualTo("15");
		assertThat(invoke(once, "run-arms", 5)).isEqualTo("20");
		assertThat(invoke(once, "run-nested", 5)).isEqualTo("15");
	}

}
