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
 * The misses of a body's null tests and casts, on a hand-assembled module: the sites of a
 * body leave for one landing where it pays, a {@code try_table}'s inside it, and every
 * function answers what it answered -- a miss caught where it was caught.
 */
class WasmMissLandingsTest {

	@TempDir
	Path tempDir;

	/** Function 0: () -> eqref, throws. */
	private static final int NPE = 0;

	/** Function 1: (eqref) -> eqref, throws. */
	private static final int MISS = 1;

	/** The functions with sites, in the order of {@link #module()}. */
	private static final List<String> SITES = List.of("nulls", "one", "tried", "cast", "store", "both", "tails");

	// Types: 0 the tag's, 1 () -> eqref, 2 (eqref) -> eqref, 3 (i32) -> i32. Functions
	// 0 and 1 throw; then one function a site shape, each exported under its name, and
	// behind them one a site function that answers -1 where that one throws
	// ("caught-" and the name).
	private static byte[] module() {
		List<byte[]> sites = List.of(
				// two null tests in the body, the second over the first's integer
				body(w -> {
					nullTest(w, 1);
					nullTest(w, 1);
					w.write(Instruction.I32_ADD);
				}),
				// one alone pays for no landing
				body(w -> nullTest(w, 1)),
				// two of local 2 outside a try_table and two of local 1 inside it, whose
				// catch goes on to answer -2
				body(w -> {
					nullTest(w, 2);
					w.write(Instruction.DROP);
					w.write(Instruction.BLOCK, 0x40);
					w.write(Instruction.TRY_TABLE, Type.I32.code());
					w.writeUnsignedLeb128(1);
					w.write(Instruction.CATCH);
					w.writeUnsignedLeb128(0);
					w.writeUnsignedLeb128(0);
					nullTest(w, 1);
					nullTest(w, 1);
					w.write(Instruction.I32_ADD);
					w.write(Instruction.END);
					w.write(Instruction.RETURN);
					w.write(Instruction.END);
					nullTest(w, 2);
					w.write(Instruction.DROP);
					w.write(Instruction.I32_CONST);
					w.writeSignedLeb128(-2);
				}),
				// a cast whose miss takes what it failed on
				body(w -> {
					w.write(Instruction.BLOCK, Type.EQ.code());
					w.write(Instruction.BLOCK, Type.EQ.code());
					op(w, Instruction.GET_LOCAL, 1);
					castFail(w);
					op(w, Instruction.BR, 1);
					w.write(Instruction.END);
					op(w, Instruction.CALL, MISS);
					w.write(Instruction.END);
					value(w);
				}),
				// a cast of the blocks' parameter whose miss reads the local again
				body(w -> {
					op(w, Instruction.GET_LOCAL, 1);
					w.write(Instruction.BLOCK);
					w.writeSignedLeb128(2);
					w.write(Instruction.BLOCK);
					w.writeSignedLeb128(2);
					castFail(w);
					op(w, Instruction.BR, 1);
					w.write(Instruction.END);
					op(w, Instruction.GET_LOCAL, 1);
					op(w, Instruction.CALL, MISS);
					w.write(Instruction.UNREACHABLE);
					w.write(Instruction.END);
					value(w);
				}),
				// two null tests and a cast: a landing each
				body(w -> {
					nullTest(w, 1);
					nullTest(w, 1);
					w.write(Instruction.I32_ADD);
					w.write(Instruction.BLOCK, Type.EQ.code());
					w.write(Instruction.BLOCK, Type.EQ.code());
					op(w, Instruction.GET_LOCAL, 1);
					castFail(w);
					op(w, Instruction.BR, 1);
					w.write(Instruction.END);
					op(w, Instruction.CALL, MISS);
					w.write(Instruction.END);
					value(w);
					w.write(Instruction.I32_ADD);
				}),
				// two casts whose reads leave the function, one in the other's block
				body(w -> {
					w.write(Instruction.BLOCK, Type.EQ.code());
					op(w, Instruction.GET_LOCAL, 1);
					castFail(w);
					w.write(Instruction.DROP);
					w.write(Instruction.BLOCK, Type.EQ.code());
					op(w, Instruction.GET_LOCAL, 2);
					castFail(w);
					value(w);
					w.write(Instruction.RETURN);
					w.write(Instruction.END);
					op(w, Instruction.CALL, MISS);
					w.write(Instruction.UNREACHABLE);
					w.write(Instruction.END);
					op(w, Instruction.CALL, MISS);
					w.write(Instruction.UNREACHABLE);
				}));
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types.addFunc(new Type[] {}, new Type[] {})
				.addFunc(new Type[] {}, new Type[] { Type.EQ })
				.addFunc(new Type[] { Type.EQ }, new Type[] { Type.EQ })
				.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 }))
			.writeFunction(functions -> {
				functions.addFunction(1);
				functions.addFunction(2);
				for (int i = 0; i < 2 * SITES.size(); i++) {
					functions.addFunction(3);
				}
			})
			.writeTagSection(tags -> tags.addTag(0))
			.writeExport(exports -> {
				for (int i = 0; i < SITES.size(); i++) {
					exports.addExport(SITES.get(i), ExternalKind.FUNCTION, 2 + i);
					exports.addExport("caught-" + SITES.get(i), ExternalKind.FUNCTION, 2 + SITES.size() + i);
				}
			})
			.writeCode(code -> {
				for (int thrower = 0; thrower < 2; thrower++) {
					code.addFunction(plain(w -> op(w, Instruction.THROW, 0)));
				}
				sites.forEach(code::addFunction);
				for (int i = 0; i < SITES.size(); i++) {
					int called = 2 + i;
					code.addFunction(plain(w -> {
						w.write(Instruction.BLOCK, 0x40);
						w.write(Instruction.TRY_TABLE, Type.I32.code());
						w.writeUnsignedLeb128(1);
						w.write(Instruction.CATCH);
						w.writeUnsignedLeb128(0);
						w.writeUnsignedLeb128(0);
						op(w, Instruction.GET_LOCAL, 0);
						op(w, Instruction.CALL, called);
						w.write(Instruction.END);
						w.write(Instruction.RETURN);
						w.write(Instruction.END);
						w.write(Instruction.I32_CONST);
						w.writeSignedLeb128(-1);
					}));
				}
			});
		return out.toByteArray();
	}

	private static byte[] plain(Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write(0);
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	/** The instructions of a site function in front of its sites, as {@link #code}. */
	private static final List<String> PROLOGUE = List.of("20 0", "04", "20 0", "fb 1c", "05", "d0", "0b", "21", "20 0",
			"fb 1c", "21");

	// A site function: local 1 holds the parameter as an i31, null for 0; local 2 an
	// i31 whatever the parameter.
	private static byte[] body(Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		w.write(1);
		w.write(2);
		w.write(Type.EQ.code());
		op(w, Instruction.GET_LOCAL, 0);
		w.write(Instruction.IF, Type.EQ.code());
		op(w, Instruction.GET_LOCAL, 0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		w.write(Instruction.ELSE);
		w.write(Instruction.REF_NULL);
		w.writeHeapType(Type.EQ.code());
		w.write(Instruction.END);
		op(w, Instruction.SET_LOCAL, 1);
		op(w, Instruction.GET_LOCAL, 0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
		op(w, Instruction.SET_LOCAL, 2);
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	private static void op(WasmWriter w, int opcode, int immediate) {
		w.write(opcode);
		w.writeUnsignedLeb128(immediate);
	}

	// A local tested for null, function 0 answering the null; then its integer.
	private static void nullTest(WasmWriter w, int local) {
		w.write(Instruction.BLOCK, Type.EQ.code());
		op(w, Instruction.GET_LOCAL, local);
		op(w, Instruction.BR_ON_NON_NULL, 0);
		op(w, Instruction.CALL, NPE);
		w.write(Instruction.END);
		value(w);
	}

	private static void castFail(WasmWriter w) {
		w.write(Instruction.GC_PREFIX, Instruction.BR_ON_CAST_FAIL);
		w.write(0x01);
		w.writeUnsignedLeb128(0);
		w.writeHeapType(Type.EQ.code());
		w.writeHeapType(Type.I31.code());
	}

	// The integer of the i31 on the stack.
	private static void value(WasmWriter w) {
		w.write(Instruction.GC_PREFIX, Instruction.REF_CAST);
		w.writeHeapType(Type.I31.code());
		w.write(Instruction.GC_PREFIX, Instruction.I31_GET_S);
	}

	private static List<String> code(byte[] module, String name) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		WasmCodeModel.TypeSection types = WasmCodeModel
			.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, 1)).payload());
		byte[] entry = WasmSections.parseCodeEntries(Objects.requireNonNull(WasmSections.find(sections, 10)).payload())
			.get(2 + SITES.indexOf(name));
		List<String> out = new ArrayList<>();
		for (Instr in : WasmCodeModel.decode(entry, types).code()) {
			out.add(switch (in.op) {
				case Instruction.GET_LOCAL, Instruction.CALL, Instruction.BR, Instruction.BR_ON_NULL,
						Instruction.BR_ON_NON_NULL ->
					String.format("%02x %d", in.op, in.a);
				case Instruction.GC_PREFIX ->
					in.isCastBranch() ? String.format("fb %02x %d", in.sub, in.a) : String.format("fb %02x", in.sub);
				default -> String.format("%02x", in.op);
			});
		}
		// The sites alone: a landing's block opens in front of the locals' stores.
		int prologue = java.util.Collections.indexOfSubList(out, PROLOGUE);
		out.subList(prologue, prologue + PROLOGUE.size()).clear();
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

	// What an export answers for an argument, or "threw" where it does not return.
	private String invoke(byte[] module, String export, int argument) throws Exception {
		Path file = this.tempDir.resolve("run.wasm");
		Files.write(file, module);
		Process process = new ProcessBuilder("wasmtime", "run", "--invoke", export, file.toString(),
				Integer.toString(argument))
			.redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null")))
			.start();
		String stdout = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		process.getErrorStream().readAllBytes();
		return process.waitFor() == 0 ? stdout.trim() : "threw";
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
	void theMissesOfABodyLeaveForOneLandingWhereItPays() throws Exception {
		byte[] module = module();
		validate(module);

		byte[] landed = WasmMissLandings.rewrite(module);

		validate(landed);
		assertThat(landed.length).isLessThan(module.length);
		// A block around the body, each test a branch out of it, the body's return,
		// the call once and a trap: an eqref is not what the function answers.
		assertThat(code(landed, "nulls")).containsExactly("02", "20 1", "d5 0", "fb 16", "fb 1d", "20 1", "d5 0",
				"fb 16", "fb 1d", "6a", "0f", "0b", "10 0", "00", "0b");
		assertThat(code(landed, "one")).isEqualTo(code(module, "one"));
		// The try_table's two leave for a landing inside it, which its catch still
		// covers; the two around it for the body's.
		assertThat(code(landed, "tried")).containsExactly("02", "20 2", "d5 0", "fb 16", "fb 1d", "1a", "02", "1f",
				"02", "20 1", "d5 0", "fb 16", "fb 1d", "20 1", "d5 0", "fb 16", "fb 1d", "6a", "0c 1", "0b", "10 0",
				"00", "0b", "0f", "0b", "20 2", "d5 0", "fb 16", "fb 1d", "1a", "41", "0f", "0b", "10 0", "00", "0b");
		// The cast leaves for the landing with what it failed on.
		assertThat(code(landed, "cast")).containsExactly("02", "20 1", "fb 19 0", "fb 16", "fb 1d", "0f", "0b", "10 1",
				"00", "0b");
		// So does the cast of a parameter, whose miss read the local again.
		assertThat(code(landed, "store")).isEqualTo(code(landed, "cast"));
		// A landing each, the null tests' inside the cast's: what its call leaves is
		// what that one takes, so no trap stands between the two.
		assertThat(code(landed, "both")).containsExactly("02", "02", "20 1", "d5 0", "fb 16", "fb 1d", "20 1", "d5 0",
				"fb 16", "fb 1d", "6a", "20 1", "fb 19 1", "fb 16", "fb 1d", "6a", "0f", "0b", "10 0", "0b", "10 1",
				"00", "0b");
		// A read that leaves the function has its block for a landing already: two
		// of them share one.
		assertThat(code(landed, "tails")).containsExactly("02", "20 1", "fb 19 0", "1a", "20 2", "fb 19 0", "fb 16",
				"fb 1d", "0f", "0b", "10 1", "00", "0b");
		assertThat(WasmMissLandings.rewrite(landed)).isEqualTo(landed);
		assumeTrue(onPath("wasmtime"), "wasmtime not on PATH; skipping execution");
		for (String name : SITES) {
			for (int argument : new int[] { 7, 0 }) {
				for (String export : List.of(name, "caught-" + name)) {
					assertThat(invoke(landed, export, argument)).as("%s of %d", export, argument)
						.isEqualTo(invoke(module, export, argument));
				}
			}
		}
		assertThat(invoke(landed, "nulls", 7)).isEqualTo("14");
		assertThat(invoke(landed, "nulls", 0)).isEqualTo("threw");
		assertThat(invoke(landed, "caught-nulls", 0)).isEqualTo("-1");
		assertThat(invoke(landed, "tried", 0)).isEqualTo("-2");
		assertThat(invoke(landed, "both", 7)).isEqualTo("21");
	}

}
