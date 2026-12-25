package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.io.File;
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

/**
 * A global whose readers fill it with an object made of constants, against the ones that
 * only look like it.
 */
class WasmConstantGlobalsTest {

	@TempDir
	Path tempDir;

	@Test
	void anObjectEverySiteMakesOfTheSameConstantsIsTheGlobalsFromTheStart() throws Exception {
		Consumer<WasmWriter> box = w -> {
			// A number given last (WasmLateConstants), as a function value's is.
			WasmLateConstants.write(w, 5);
			w.write(Instruction.REF_NULL, Type.EQ.code(), Instruction.GC_PREFIX, Instruction.STRUCT_NEW, 0);
		};
		byte[] f = body(w -> fill(w, 0, box));
		byte[] main = body(w -> {
			// 1: read where it may still be null. 2: two builds. 3: the host's too.
			read(w, 1);
			w.write(Instruction.DROP);
			dropped(w, 1, box);
			dropped(w, 2, box);
			dropped(w, 2, b -> boxed(b, 6));
			dropped(w, 3, box);
			// 4: as long as its operand says. 5: no constant.
			dropped(w, 4,
					b -> b.write(Instruction.I32_CONST, 9, Instruction.GC_PREFIX, Instruction.ARRAY_NEW_DEFAULT, 1));
			dropped(w, 5, b -> b.write(Instruction.GET_LOCAL, 0, Instruction.GC_PREFIX, Instruction.I31_REF_NEW));
			// 6 and 7: what a body says in fewer bytes, as a call and as six reads.
			dropped(w, 6, b -> array(b, 4));
			dropped(w, 7, b -> array(b, 6));
			// 0: one object, whoever asks first.
			fill(w, 0, box);
			w.write(Instruction.CALL, 0, Instruction.REF_EQ);
		});
		byte[] module = module(f, main);

		byte[] out = WasmConstantGlobals.initialize(module, false);
		byte[] besideRuns = WasmConstantGlobals.initialize(module, true);

		assertThat(immutable(out)).containsExactly(0, 6);
		assertThat(immutable(besideRuns)).containsExactly(0);
		assertThat(code(out, 0)).containsExactly("23 0", "0b");
		assertThat(code(out, 1)).endsWith("23 0", "10 0", "d3", "0b");
		assertThat(WasmConstantGlobals.initialize(out, false)).as("nothing left to do").isSameAs(out);
		assertThat(WasmLateConstants.shorten(out)).as("the initializer's number, and the three left in a body")
			.hasSize(out.length - 4);
		for (byte[] each : List.of(module, out, besideRuns, WasmLateConstants.shorten(out))) {
			assertThat(answer(each)).isIn("1", "");
		}
	}

	// global.get G; ref.is_null; if; <build>; global.set G; end; global.get G
	private static void fill(WasmWriter w, int global, Consumer<WasmWriter> build) {
		read(w, global);
		w.write(Instruction.REF_IS_NULL, Instruction.IF, 0x40);
		build.accept(w);
		w.write(Instruction.SET_GLOBAL);
		w.writeUnsignedLeb128(global);
		w.write(Instruction.END);
		read(w, global);
	}

	private static void dropped(WasmWriter w, int global, Consumer<WasmWriter> build) {
		fill(w, global, build);
		w.write(Instruction.DROP);
	}

	private static void read(WasmWriter w, int global) {
		w.write(Instruction.GET_GLOBAL);
		w.writeUnsignedLeb128(global);
	}

	private static void boxed(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST, value, Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
	}

	private static void array(WasmWriter w, int length) {
		for (int i = 0; i < length; i++) {
			boxed(w, i);
		}
		w.write(Instruction.GC_PREFIX, Instruction.ARRAY_NEW_FIXED, 1, length);
	}

	private static byte[] body(Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write(1, 1, Type.I32.code());
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	// Type 0: a struct of an i32 and an eqref; type 1: an array of eqref; function 0:
	// () -> eqref; function 1: () -> i32, exported. Eight (mut eqref) null, the fourth
	// exported.
	private static byte[] module(byte[] f, byte[] main) {
		Consumer<WasmWriter> eqref = w -> w.writeRefType(true, Type.EQ.code());
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types
				.addRecGroup(rec -> rec
					.addSubFinalStruct(fields -> fields.addField(false, w -> w.write(Type.I32)).addField(false, eqref)))
				.addRecGroup(rec -> rec.addSubFinalArray(w -> {
					eqref.accept(w);
					w.write(Mutability.VAR.code());
				}))
				.addFunc(new Type[] {}, new Type[] { Type.EQ })
				.addFunc(new Type[] {}, new Type[] { Type.I32 }))
			.writeFunction(functions -> functions.addFunction(2).addFunction(3))
			.writeGlobal(globals -> {
				for (int g = 0; g < 8; g++) {
					globals.add(w -> {
						eqref.accept(w);
						w.write(Mutability.VAR.code());
						w.write(Instruction.REF_NULL, Type.EQ.code(), Instruction.END);
					});
				}
			})
			.writeExport(exports -> {
				exports.addExport("main", ExternalKind.FUNCTION, 1);
				exports.addExport("g3", ExternalKind.GLOBAL, 3);
			})
			.writeCode(code -> code.addFunction(f).addFunction(main));
		return out.toByteArray();
	}

	private static List<Integer> immutable(byte[] module) {
		byte[] payload = section(module, 6);
		List<WasmSections.GlobalEntry> globals = WasmSections.scanGlobalEntries(payload);
		List<Integer> out = new ArrayList<>();
		for (int g = 0; g < globals.size(); g++) {
			if (payload[WasmSections.initializer(payload, globals.get(g)) - 1] == 0) {
				out.add(g);
			}
		}
		return out;
	}

	private static List<String> code(byte[] module, int function) {
		List<String> out = new ArrayList<>();
		for (Instr in : WasmCodeModel
			.decode(WasmSections.parseCodeEntries(section(module, 10)).get(function),
					WasmCodeModel.parseTypeSection(section(module, 1)))
			.code()) {
			out.add(in.op == Instruction.GET_GLOBAL || in.op == Instruction.CALL ? "%02x %d".formatted(in.op, in.a)
					: "%02x".formatted(in.op));
		}
		return out;
	}

	private static byte[] section(byte[] module, int id) {
		return Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(module), id)).payload();
	}

	// What the module answers, empty where there is no wasmtime on the PATH.
	private String answer(byte[] module) throws Exception {
		if (java.util.Arrays.stream(Objects.requireNonNullElse(System.getenv("PATH"), "").split(File.pathSeparator))
			.noneMatch(dir -> Files.isExecutable(Path.of(dir, "wasmtime")))) {
			return "";
		}
		Path file = Files.write(this.tempDir.resolve("run.wasm"), module);
		Path answered = this.tempDir.resolve("answer.txt");
		Process run = new ProcessBuilder("wasmtime", "run", "-W", "gc=y,function-references=y", "--invoke", "main",
				file.toString())
			.redirectInput(new File("/dev/null"))
			.redirectOutput(answered.toFile())
			.start();
		String errors = new String(run.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(run.waitFor()).as("wasmtime run failed:%n%s", errors).isZero();
		return Files.readString(answered).trim();
	}

}
