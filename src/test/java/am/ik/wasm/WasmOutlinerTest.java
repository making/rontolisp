package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

import am.ik.wasm.WasmCodeModel.FuncType;
import am.ik.wasm.WasmCodeModel.ValType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The runs of instructions a module repeats, on hand-assembled modules: a run becomes one
 * function of the values it takes and the locals it reads, and stands where it stood when
 * a frame more would count or nothing would be saved.
 */
class WasmOutlinerTest {

	private static final int I32 = 0x7F;

	private static final int EQREF = 0x6D;

	private static final int GET = Instruction.GET_LOCAL;

	private static final int CALL = Instruction.CALL;

	// i32.const 1000; i32.mul; i32.const 77; i32.sub: eight bytes of a run.
	private static final int[] SCALED = { 0x41, 0xE8, 0x07, 0x6C, 0x41, 0xCD, 0x00, 0x6B };

	// Type 0: (i32 i32) -> i32. Type 1: (i32) -> i32.
	private static byte[] module(int[] functionTypes, List<byte[]> bodies) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm").writeLittleEndian4(1).writeTypeSection(types -> {
			types.addFunc(new Type[] { Type.I32, Type.I32 }, new Type[] { Type.I32 });
			types.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 });
		}).writeFunction(functions -> {
			for (int type : functionTypes) {
				functions.addFunction(type);
			}
		}).writeExport(exports -> {
			for (int i = 0; i < bodies.size(); i++) {
				exports.addExport("f" + i, ExternalKind.FUNCTION, i);
			}
		}).writeCode(code -> {
			for (byte[] body : bodies) {
				code.addFunction(body);
			}
		});
		return out.toByteArray();
	}

	private static int[] all(int type, int count) {
		int[] types = new int[count];
		Arrays.fill(types, type);
		return types;
	}

	// A code entry with no locals of its own: the bytes, then end.
	private static byte[] body(int[]... pieces) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.write(0);
		for (int[] piece : pieces) {
			for (int b : piece) {
				out.write(b);
			}
		}
		out.write(Instruction.END);
		return out.toByteArray();
	}

	// The same with an eqref local.
	private static byte[] withEqrefLocal(byte[] body) {
		byte[] out = new byte[body.length + 2];
		out[0] = 1;
		out[1] = 1;
		out[2] = EQREF;
		System.arraycopy(body, 1, out, 3, body.length - 1);
		return out;
	}

	private static int[] bytes(int... bytes) {
		return bytes;
	}

	private static List<byte[]> entries(byte[] module) {
		return WasmSections.parseCodeEntries(
				Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(module), 10)).payload());
	}

	private static FuncType typeOf(byte[] module, int function) {
		List<WasmSections.Section> sections = WasmSections.parseSections(module);
		int[] types = WasmSections
			.parseFunctionSection(Objects.requireNonNull(WasmSections.find(sections, 3)).payload());
		return WasmCodeModel.parseTypeSection(Objects.requireNonNull(WasmSections.find(sections, 1)).payload())
			.func(types[function]);
	}

	private static void validate(byte[] module) {
		try {
			if (new ProcessBuilder("which", "wasm-tools").start().waitFor() != 0) {
				return;
			}
			Path file = Files.createTempFile("outliner", ".wasm");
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
	void aRunIsOneFunctionOfTheValuesItTakesAndTheLocalsItReads() {
		// (c + b) * (a ? b : 1000) over a constant c of each function's own: the run
		// takes the constant off the stack and reads local 1, then local 0, then local 1
		// again inside a block of its own.
		int[] run = bytes(GET, 1, 0x6A, GET, 0, 0x04, I32, GET, 1, 0x05, 0x41, 0xE8, 0x07, 0x0B, 0x6C);
		List<byte[]> bodies = new ArrayList<>();
		for (int k = 0; k < 5; k++) {
			bodies.add(body(bytes(0x41, 10 + k), run));
		}
		byte[] module = module(all(0, 5), bodies);

		WasmOutliner.Outlined outlined = WasmOutliner.outline(module, f -> false);

		validate(outlined.module());
		assertThat(outlined.module().length).isLessThan(module.length);
		assertThat(outlined.funcRemap()).isNull();
		List<byte[]> entries = entries(outlined.module());
		assertThat(entries).hasSize(6);
		// A place: what it had under the run, the locals in the order the run first
		// reads them, the call.
		for (int k = 0; k < 5; k++) {
			assertThat(entries.get(k)).isEqualTo(body(bytes(0x41, 10 + k, GET, 1, GET, 0, CALL, 5)));
		}
		// The function: the value taken first, then the locals, each read where it was.
		assertThat(typeOf(outlined.module(), 5))
			.isEqualTo(new FuncType(List.of(ValType.I32, ValType.I32, ValType.I32), List.of(ValType.I32)));
		assertThat(entries.get(5)).isEqualTo(
				body(bytes(GET, 0, GET, 1, 0x6A, GET, 2, 0x04, I32, GET, 1, 0x05, 0x41, 0xE8, 0x07, 0x0B, 0x6C)));
		assertThat(WasmOutliner.outline(outlined.module(), f -> false).module()).isSameAs(outlined.module());
	}

	@Test
	void aRunStandsWhereAFrameMoreWouldCountAndEndsWhereALocalIsWritten() {
		List<byte[]> bodies = new ArrayList<>();
		// Function 0 calls function 1, which calls it five times: a function of that run
		// would be a frame on every turn of the two. Functions 2 to 5 hold the same run
		// and nothing calls them; 5 is one the caller keeps whole.
		bodies.add(body(bytes(GET, 0, CALL, 1)));
		int[] calls = bytes(GET, 0, CALL, 0, CALL, 0, CALL, 0, CALL, 0, CALL, 0);
		for (int f = 1; f <= 5; f++) {
			bodies.add(body(calls));
		}
		// Functions 6 to 9: a run, its value written to local 1, another run reading it.
		int[] write = bytes(Instruction.SET_LOCAL, 1);
		int[] masked = bytes(GET, 1, 0x41, 0x0D, 0x73, 0x41, 0xF4, 0x03, 0x6A);
		for (int f = 6; f <= 9; f++) {
			bodies.add(body(bytes(GET, 0), SCALED, write, masked));
		}
		int[] types = { 1, 1, 1, 1, 1, 1, 0, 0, 0, 0 };
		byte[] module = module(types, bodies);

		byte[] outlined = WasmOutliner.outline(module, f -> f == 5).module();

		validate(outlined);
		List<byte[]> entries = entries(outlined);
		// The functions made, the one saving the most first: 10, 11 and 12.
		assertThat(entries).hasSize(13);
		assertThat(entries.get(1)).isEqualTo(body(calls));
		assertThat(entries.get(5)).isEqualTo(body(calls));
		for (int f = 2; f <= 4; f++) {
			assertThat(entries.get(f)).isEqualTo(body(bytes(GET, 0, CALL, 11)));
		}
		assertThat(entries.get(11)).isEqualTo(body(calls));
		for (int f = 6; f <= 9; f++) {
			assertThat(entries.get(f)).isEqualTo(body(bytes(GET, 0, CALL, 10), write, bytes(GET, 1, CALL, 12)));
		}
		assertThat(entries.get(10)).isEqualTo(body(bytes(GET, 0), SCALED));
		assertThat(entries.get(12)).isEqualTo(body(bytes(GET, 0, 0x41, 0x0D, 0x73, 0x41, 0xF4, 0x03, 0x6A)));

		// A tail call, direct or through a reference, leaves the function it stands in:
		// no run holds one.
		for (int[] tail : List.of(bytes(Instruction.RETURN_CALL, 0), bytes(0xD2, 0, Instruction.RETURN_CALL_REF, 1))) {
			List<byte[]> tails = new ArrayList<>();
			for (int k = 0; k < 4; k++) {
				tails.add(body(bytes(0x41, 10 + k, GET, 0, 0x04, I32, GET, 0), tail,
						bytes(0x05, 0x41, 0xE8, 0x07, 0x0B, 0x6C)));
			}
			byte[] leaving = module(all(1, 4), tails);
			validate(leaving);
			assertThat(WasmOutliner.outline(leaving, f -> false).module()).isSameAs(leaving);
		}

		// Two places of a run pay for no function, and a module with a table is one the
		// index order does not read: both come back as they were.
		byte[] twice = module(all(0, 2), List.of(body(bytes(GET, 0), SCALED), body(bytes(GET, 0), SCALED)));
		assertThat(WasmOutliner.outline(twice, f -> false).module()).isSameAs(twice);
		List<WasmSections.Section> sections = new ArrayList<>(WasmSections.parseSections(module));
		sections.add(2, new WasmSections.Section(4, new byte[] { 1, 0x70, 0, 0 }));
		byte[] tabled = WasmSections.assemble(sections);
		validate(tabled);
		assertThat(WasmOutliner.outline(tabled, f -> false).module()).isSameAs(tabled);
	}

	@Test
	void theOutlineIsTheSameWhateverThreadsRunIt() {
		// Twenty functions with one run repeated across them: the analysis, the window
		// counts and the places are spread over threads of any count and come back the
		// same bytes and the same shares.
		List<byte[]> bodies = new ArrayList<>();
		bodies.add(body(bytes(GET, 0, CALL, 1)));
		int[] calls = bytes(GET, 0, CALL, 0, CALL, 0, CALL, 0, CALL, 0, CALL, 0);
		for (int f = 1; f <= 19; f++) {
			bodies.add(body(calls));
		}
		byte[] module = module(all(1, 20), bodies);

		byte[] one = WasmOutliner.outline(module, f -> f == 5, 1).module();
		assertThat(one.length).isLessThan(module.length);
		for (int threads : new int[] { 2, 3, 8 }) {
			assertThat(WasmOutliner.outline(module, f -> f == 5, threads).module()).isEqualTo(one);
		}
		assertThat(WasmOutliner.savingByFunction(module, f -> true, 2))
			.isEqualTo(WasmOutliner.savingByFunction(module, f -> true, 1));
		assertThat(WasmOutliner.savingByFunction(module, f -> true, 8))
			.isEqualTo(WasmOutliner.savingByFunction(module, f -> true, 1));
	}

	@Test
	void aValueAConditionalBranchLeavesHasTheTypeItsLabelGivesIt() {
		// An i31 under a br_if to a block of eqref, or a null test's branch: past the
		// branch it is an eqref, what a validator has there, and the run that takes it is
		// a function of an eqref.
		int[] run = bytes(0xFB, 0x14, 0x6C, 0x41, 0xE8, 0x07, 0x6C, 0x41, 0xCD, 0x00, 0x6B, 0x1A, 0xD0, EQREF);
		ValType eqref = new ValType(0x63, WasmCodeModel.HEAP_EQ, true);
		for (int[] branch : List.of(bytes(GET, 0, 0x0D, 0),
				bytes(0xD0, EQREF, Instruction.BR_ON_NULL, 0, Instruction.SET_LOCAL, 1))) {
			List<byte[]> bodies = new ArrayList<>();
			for (int k = 0; k < 4; k++) {
				bodies.add(withEqrefLocal(
						body(bytes(0x02, EQREF, 0x41, 5 + k, 0xFB, 0x1C), branch, run, bytes(0x0B, 0xD1))));
			}
			byte[] module = module(all(1, 4), bodies);
			validate(module);

			byte[] outlined = WasmOutliner.outline(module, f -> false).module();

			validate(outlined);
			assertThat(typeOf(outlined, 4)).isEqualTo(new FuncType(List.of(eqref), List.of(eqref)));
			List<byte[]> entries = entries(outlined);
			assertThat(entries.get(4)).isEqualTo(body(bytes(GET, 0), run));
			for (int k = 0; k < 4; k++) {
				assertThat(entries.get(k)).isEqualTo(withEqrefLocal(
						body(bytes(0x02, EQREF, 0x41, 5 + k, 0xFB, 0x1C), branch, bytes(CALL, 4, 0x0B, 0xD1))));
			}
		}
	}

}
