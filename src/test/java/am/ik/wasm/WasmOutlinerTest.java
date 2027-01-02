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
import java.util.function.IntFunction;
import java.util.stream.IntStream;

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

	private static final int TAIL_CALL = Instruction.RETURN_CALL;

	// i32.const 1000; i32.mul; i32.const 77; i32.sub: eight bytes of a run.
	private static final int[] SCALED = { 0x41, 0xE8, 0x07, 0x6C, 0x41, 0xCD, 0x00, 0x6B };

	// if (result i32) local 0 of function 1 else local 0.
	private static final int[] CALLS_ONE = { GET, 0, 0x04, I32, GET, 0, CALL, 1, 0x05, GET, 0, 0x0B };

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

	// The same with a local.
	private static byte[] withLocal(int type, byte[] body) {
		byte[] out = new byte[body.length + 2];
		out[0] = 1;
		out[1] = 1;
		out[2] = (byte) type;
		System.arraycopy(body, 1, out, 3, body.length - 1);
		return out;
	}

	private static int[] bytes(int... bytes) {
		return bytes;
	}

	private static int[] joined(int[]... pieces) {
		return Arrays.stream(pieces).flatMapToInt(Arrays::stream).toArray();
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

	private static byte[] outlined(byte[] module) {
		return WasmOutliner.outline(module, f -> false, f -> false).module();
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

		WasmOutliner.Outlined outlined = WasmOutliner.outline(module, f -> false, f -> false);

		validate(outlined.module());
		assertThat(outlined.module().length).isLessThan(module.length);
		assertThat(outlined.funcRemap()).isNull();
		assertThat(outlined.made().stream()).containsExactly(5);
		List<byte[]> entries = entries(outlined.module());
		assertThat(entries).hasSize(6);
		// A place: what it had under the run, the locals in the order the run first
		// reads them, the call, a tail call since the function ends with the run.
		for (int k = 0; k < 5; k++) {
			assertThat(entries.get(k)).isEqualTo(body(bytes(0x41, 10 + k, GET, 1, GET, 0, TAIL_CALL, 5)));
		}
		// The function: the value taken first, then the locals, each read where it was.
		assertThat(typeOf(outlined.module(), 5))
			.isEqualTo(new FuncType(List.of(ValType.I32, ValType.I32, ValType.I32), List.of(ValType.I32)));
		assertThat(entries.get(5)).isEqualTo(
				body(bytes(GET, 0, GET, 1, 0x6A, GET, 2, 0x04, I32, GET, 1, 0x05, 0x41, 0xE8, 0x07, 0x0B, 0x6C)));
		assertThat(outlined(outlined.module())).isSameAs(outlined.module());
	}

	@Test
	void aRunStandsWhereAFrameMoreWouldCount() {
		// Function 0 may call function 1, which calls it five times: a function of that
		// run would be a frame on every turn of the two. Functions 2 to 5 hold the same
		// run and nothing calls them; 5 is one the caller keeps whole.
		int[] calls = bytes(GET, 0, CALL, 0, CALL, 0, CALL, 0, CALL, 0, CALL, 0);
		int[] add = bytes(0x6A);
		List<byte[]> bodies = turning(calls);
		byte[] module = module(all(1, 6), bodies);

		byte[] outlined = WasmOutliner.outline(module, f -> f == 5, f -> false).module();

		validate(outlined);
		List<byte[]> entries = entries(outlined);
		assertThat(entries).hasSize(7);
		assertThat(entries.get(1)).isEqualTo(bodies.get(1));
		assertThat(entries.get(5)).isEqualTo(bodies.get(5));
		for (int f = 2; f <= 4; f++) {
			assertThat(entries.get(f)).isEqualTo(place(bytes(GET, 0, CALL, 6), f, add));
		}
		assertThat(entries.get(6)).isEqualTo(body(bytes(GET, 0, CALL, 0, CALL, 0, CALL, 0, CALL, 0, TAIL_CALL, 0)));

		// Function 1 calls function 2 back on the way to a trap alone, as what reports a
		// failure does: a frame more is paid with it, and 2 calls the run as 3 and 4 do.
		bodies.set(1, body(bytes(GET, 0, 0x04, 0x40, GET, 0, CALL, 2, 0x1A, 0x00, 0x0B, GET, 0)));
		outlined = WasmOutliner.outline(module(all(1, 6), bodies), f -> f == 5, f -> false).module();
		validate(outlined);
		entries = entries(outlined);
		assertThat(entries).hasSize(7);
		for (int f = 2; f <= 4; f++) {
			assertThat(entries.get(f)).isEqualTo(place(bytes(GET, 0, CALL, 6), f, add));
		}

		// A run's last call that answers all it leaves is a tail call of the function
		// made of it, and may come back.
		int[] scaled = joined(bytes(GET, 0), SCALED);
		bodies = turning(joined(scaled, bytes(CALL, 0)));
		outlined = outlined(module(all(1, 6), bodies));
		validate(outlined);
		entries = entries(outlined);
		assertThat(entries).hasSize(7);
		for (int f = 1; f <= 5; f++) {
			assertThat(entries.get(f)).isEqualTo(place(bytes(GET, 0, CALL, 6), f, add));
		}
		assertThat(entries.get(6)).isEqualTo(body(scaled, bytes(TAIL_CALL, 0)));

		// Function 0 a host's: called as it was.
		List<WasmSections.Section> sections = new ArrayList<>(
				WasmSections.parseSections(module(all(1, 5), bodies.subList(1, 6))));
		sections.add(1, new WasmSections.Section(2, new byte[] { 1, 1, 'h', 1, 'f', 0, 1 }));
		outlined = outlined(WasmSections.assemble(sections));
		validate(outlined);
		assertThat(entries(outlined).get(5)).isEqualTo(body(scaled, bytes(CALL, 0)));

		// Two places of a run pay for no function, and a module with a table is one the
		// index order does not read: both come back as they were.
		byte[] twice = module(all(0, 2), List.of(body(bytes(GET, 0), SCALED), body(bytes(GET, 0), SCALED)));
		assertThat(outlined(twice)).isSameAs(twice);
		sections = new ArrayList<>(WasmSections.parseSections(module));
		sections.add(2, new WasmSections.Section(4, new byte[] { 1, 0x70, 0, 0 }));
		byte[] tabled = WasmSections.assemble(sections);
		validate(tabled);
		assertThat(outlined(tabled)).isSameAs(tabled);
	}

	// Function 0, which may call function 1, and five that add a constant to a run's.
	private static List<byte[]> turning(int[] run) {
		List<byte[]> bodies = new ArrayList<>();
		bodies.add(body(CALLS_ONE));
		for (int f = 1; f <= 5; f++) {
			bodies.add(place(run, f, bytes(0x6A)));
		}
		return bodies;
	}

	@Test
	void aRunLeavesItsFunctionWhereNothingOfItRunsBehind() {
		// The function ends with the run or returns behind it, the blocks around it end
		// with the function and a branch goes there, or the arm it stands in does: one
		// run, whatever labels it leaves by. The place is a tail call, and what stood
		// behind it to leave by is gone.
		int[] blocks = bytes(0x02, I32, 0x02, I32);
		int[] arm = bytes(GET, 0, 0x04, I32);
		int[] otherArm = bytes(0x05, 0x41, 7, 0x0B);
		int[] call = bytes(GET, 0, TAIL_CALL, 4);
		byte[] module = module(all(1, 4), List.of(body(leaving(0, 0)), body(leaving(1, 0), bytes(0x0F)),
				body(blocks, leaving(2, 1), bytes(0x0C, 0, 0x0B, 0x0B)), body(arm, leaving(3, 1), otherArm)));
		validate(module);
		byte[] outlined = outlined(module);
		validate(outlined);
		List<byte[]> entries = entries(outlined);
		assertThat(entries).hasSize(5);
		assertThat(entries.get(0)).isEqualTo(body(bytes(0x41, 0), call));
		assertThat(entries.get(1)).isEqualTo(body(bytes(0x41, 1), call));
		assertThat(entries.get(2)).isEqualTo(body(blocks, bytes(0x41, 2), call, bytes(0x0B, 0x0B)));
		assertThat(entries.get(3)).isEqualTo(body(arm, bytes(0x41, 3), call, otherArm));
		assertThat(entries.get(4)).isEqualTo(body(bytes(GET, 0), exits(1, 0)));

		// Not where the function goes on, nor under a catch of it, which what is thrown
		// behind a tail call would pass by.
		int[] caught = bytes(0x02, 0x40, Instruction.TRY_TABLE, I32, 1, 0x02, 0);
		for (IntFunction<byte[]> staying : List.<IntFunction<byte[]>>of(k -> place(leaving(9, 0), k, bytes(0x6A)),
				k -> body(caught, leaving(k, 2), bytes(0x0F, 0x0B, 0x0F, 0x0B, 0x41, 7)))) {
			byte[] stays = module(all(1, 4), IntStream.range(0, 4).mapToObj(staying).toList());
			validate(stays);
			assertThat(outlined(stays)).isSameAs(stays);
		}

		// Four bytes are a run, there and where the call leaves a frame; three are none.
		int[] scale = bytes(0x41, 0xE8, 0x07, 0x6C);
		assertThat(entries(outlined(
				module(all(1, 16), IntStream.range(0, 16).mapToObj(k -> body(bytes(0x41, k), scale)).toList()))))
			.hasSize(17);
		assertThat(entries(outlined(module(all(1, 16),
				IntStream.range(0, 16).mapToObj(k -> place(joined(bytes(GET, 0), scale), k, bytes(0x6A))).toList()))))
			.hasSize(17);
		byte[] three = module(all(1, 60),
				IntStream.range(0, 60).mapToObj(k -> body(bytes(0x41, k), bytes(0x41, 3, 0x6C))).toList());
		assertThat(outlined(three)).isSameAs(three);
	}

	// A constant and what leaves with it.
	private static int[] leaving(int constant, int label) {
		return joined(bytes(0x41, constant), exits(0, label));
	}

	// Adds the local to the value on the stack and leaves by the label, from outside
	// every block of its own and from inside two, by a return, by a tail call behind a
	// call that comes back, function 0 holding it too, and by one through a reference.
	private static int[] exits(int local, int label) {
		return bytes(GET, local, 0x6A, GET, local, 0x0D, label, 0x04, I32, GET, local, CALL, 0, TAIL_CALL, 0, 0x05, GET,
				local, 0x04, 0x40, GET, local, 0x0C, label + 2, 0x0B, GET, local, 0x04, 0x40, GET, local, 0x0F, 0x0B,
				GET, local, 0xD2, 0, Instruction.RETURN_CALL_REF, 1, 0x0B);
	}

	@Test
	void aRunMayWriteALocal() {
		int set = Instruction.SET_LOCAL;
		int[] scale = bytes(GET, 0, 0x41, 0xE8, 0x07, 0x6C, 0x41, 0xCD, 0x00, 0x6B, set, 1);
		int[] add = bytes(0x6A);
		// Local 1 written, read, and never again: the function has it to itself.
		int[] masked = bytes(GET, 1, 0x41, 0x0D, 0x73, 0x41, 0xF4, 0x03, 0x6A);
		List<byte[]> entries = places(joined(scale, masked), add);
		assertThat(entries).hasSize(5);
		assertThat(entries.get(3)).isEqualTo(place(bytes(GET, 0, CALL, 4), 3, add));
		assertThat(entries.get(4)).isEqualTo(withLocal(I32, body(scale, masked)));
		// Read again behind the run: what the function answers.
		int[] checked = bytes(GET, 1, 0x45, 0x04, 0x40, 0x00, 0x0B);
		int[] addLocal = bytes(GET, 1, 0x6A);
		entries = places(joined(scale, checked), addLocal);
		assertThat(entries).hasSize(5);
		assertThat(entries.get(3)).isEqualTo(place(bytes(GET, 0, CALL, 4, set, 1), 3, addLocal));
		assertThat(entries.get(4)).isEqualTo(withLocal(I32, body(scale, checked, bytes(GET, 1))));
		// Written on one way through the run alone: the function takes what it held.
		int[] maybe = bytes(GET, 0, 0x04, 0x40, 0x41, 0xE8, 0x07, set, 1, 0x0B, GET, 1, GET, 0, 0x6C);
		entries = places(maybe, add);
		assertThat(entries).hasSize(5);
		assertThat(entries.get(3)).isEqualTo(place(bytes(GET, 0, GET, 1, CALL, 4), 3, add));
		assertThat(entries.get(4)).isEqualTo(body(maybe));
		// Read where what the run throws is caught: it would hold what it held before.
		int[] thrown = bytes(0x02, 0x40, Instruction.TRY_TABLE, 0x40, 1, 0x02, 0, GET, 0, 0x41, 0xE8, 0x07, 0x6C, set,
				1, GET, 0, GET, 0, CALL, 0, GET, 1, 0x6A);
		int[] caught = bytes(0x6A, 0x0F, 0x0B, 0x00, 0x0B, GET, 1);
		assertThat(places(thrown, caught).get(3)).isEqualTo(place(thrown, 3, caught));
		// The same in a run that catches it itself: the function takes what the local
		// held. Where the catch lands outside, the try_table is no run's.
		int[] tried = joined(bytes(0x02, 0x40, Instruction.TRY_TABLE, 0x40, 1, 0x02, 0, GET, 0, GET, 0, CALL, 0),
				SCALED, bytes(set, 1, 0x0B, 0x0B));
		entries = places(tried, addLocal);
		assertThat(entries).hasSize(5);
		assertThat(entries.get(3)).isEqualTo(place(bytes(GET, 0, GET, 1, CALL, 4, set, 1), 3, addLocal));
		assertThat(entries.get(4)).isEqualTo(body(tried, bytes(GET, 1)));
		assertThat(places(bytes(0x02, 0x40), bytes(0x1A, Instruction.TRY_TABLE, 0x40, 1, 0x02, 0, GET, 0, GET, 0, CALL,
				0, set, 1, 0x0B, 0x0B, GET, 1)))
			.hasSize(4);
	}

	// A function of a run, a constant of its own and what takes it.
	private static byte[] place(int[] run, int constant, int[] behind) {
		return body(run, bytes(0x41, constant), behind);
	}

	// The bodies of four such functions, and behind them the ones the pass makes.
	private static List<byte[]> places(int[] run, int[] behind) {
		List<byte[]> bodies = new ArrayList<>();
		for (int k = 0; k < 4; k++) {
			bodies.add(place(run, k, behind));
		}
		byte[] module = module(all(0, 4), bodies);
		validate(module);
		byte[] outlined = outlined(module);
		validate(outlined);
		return entries(outlined);
	}

	@Test
	void coldCodeAloneIsOutlinedWhereSpeedCounts() {
		// Eight functions hold one run where they come back from, and one in front of a
		// trap: five bytes and the read, calling the first of them, which holds it too.
		int[] hot = bytes(GET, 0, GET, 1, 0x6C, 0x41, 0xCD, 0x00, 0x6B, 0x41, 0xF4, 0x03, 0x6A, 0x04, I32);
		int[] trap = bytes(GET, 0, 0x41, 0x05, CALL, 0, 0x1A);
		List<byte[]> bodies = new ArrayList<>();
		for (int k = 0; k < 8; k++) {
			bodies.add(body(hot, trap, bytes(0x00, 0x05, 0x41, k, 0x0B)));
		}
		byte[] module = module(all(0, 8), bodies);

		byte[] cold = WasmOutliner.outlineAside(module, f -> false, f -> false).module();

		validate(cold);
		List<byte[]> entries = entries(cold);
		assertThat(entries).hasSize(9);
		for (int k = 0; k < 8; k++) {
			assertThat(entries.get(k)).isEqualTo(body(hot, bytes(GET, 0, CALL, 8, 0x00, 0x05, 0x41, k, 0x0B)));
		}
		assertThat(entries.get(8)).isEqualTo(body(trap));
		// All of a function that runs once is cold.
		assertThat(entries(WasmOutliner.outlineAside(module, f -> false, f -> true).module())).hasSize(10);
		// Of a function written for its bytes every run is made one, in the others none.
		byte[] some = WasmOutliner.outlineAside(module, f -> f < 4, f -> false).module();
		validate(some);
		assertThat(entries(some)).hasSize(10);
		for (int k = 0; k < 8; k++) {
			assertThat(entries(some).get(k).length < entries.get(k).length).isEqualTo(k < 4);
		}
	}

	@Test
	void aMissIsOutlinedWhereSpeedCountsAndTheWayItsCastHoldsOnIsNot() {
		// Eight functions hold one run where a cast holds and one where it fails.
		int[] run = joined(bytes(GET, 0), SCALED, bytes(GET, 0, 0x6C), SCALED, bytes(GET, 0, 0x6C), SCALED);
		List<byte[]> entries = entries(WasmOutliner.outlineAside(misses(run), f -> false, f -> false).module());
		assertThat(entries).hasSize(9);
		for (int k = 0; k < 8; k++) {
			assertThat(entries.get(k)).isEqualTo(body(cast(run, k), bytes(0x1A, GET, 0, CALL, 8, 0x41, 16 + k, 0x6A)));
		}
		assertThat(entries.get(8)).isEqualTo(body(run));
		// A miss that asks for another type is a dispatch.
		int[] asks = bytes(GET, 0, 0xFB, 0x1C, 0xFB, 0x14, 0x6C, 0x6A);
		int[] dispatch = joined(bytes(GET, 0), SCALED, bytes(GET, 0, 0x6C), SCALED, asks, SCALED);
		assertThat(entries(WasmOutliner.outlineAside(misses(dispatch), f -> false, f -> false).module())).hasSize(8);
	}

	// Leaves with the run's value and the constant where the cast holds.
	private static int[] cast(int[] run, int constant) {
		return joined(bytes(0x02, EQREF, GET, 0, 0xFB, 0x1C, 0xFB, 0x19, 1, 0, 0x6D, 0x6C, 0x1A), run,
				bytes(0x41, constant, 0x6A, 0x0F, 0x0B));
	}

	private static byte[] misses(int[] run) {
		List<byte[]> bodies = new ArrayList<>();
		for (int k = 0; k < 8; k++) {
			bodies.add(body(cast(run, k), bytes(0x1A), run, bytes(0x41, 16 + k, 0x6A)));
		}
		byte[] module = module(all(0, 8), bodies);
		validate(module);
		return module;
	}

	@Test
	void theOutlineIsTheSameWhateverThreadsRunIt() {
		// Twenty functions with one run repeated across them: the analysis, the window
		// counts and the places are spread over threads of any count and come back the
		// same bytes and the same shares.
		List<byte[]> bodies = new ArrayList<>();
		bodies.add(body(CALLS_ONE));
		int[] calls = bytes(GET, 0, CALL, 0, CALL, 0, CALL, 0, CALL, 0, CALL, 0);
		for (int f = 1; f <= 19; f++) {
			bodies.add(body(calls));
		}
		byte[] module = module(all(1, 20), bodies);

		byte[] one = WasmOutliner.outline(module, f -> f == 5, f -> false, 1).module();
		assertThat(one.length).isLessThan(module.length);
		for (int threads : new int[] { 2, 3, 8 }) {
			assertThat(WasmOutliner.outline(module, f -> f == 5, f -> false, threads).module()).isEqualTo(one);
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
		// a function of an eqref. (Local 1 is read behind the run, so that the run does
		// not write it.)
		int[] behind = bytes(0x0B, 0xD1, GET, 1, 0xD1, 0x6A);
		int[] run = bytes(0xFB, 0x14, 0x6C, 0x41, 0xE8, 0x07, 0x6C, 0x41, 0xCD, 0x00, 0x6B, 0x1A, 0xD0, EQREF);
		ValType eqref = new ValType(0x63, WasmCodeModel.HEAP_EQ, true);
		for (int[] branch : List.of(bytes(GET, 0, 0x0D, 0),
				bytes(0xD0, EQREF, Instruction.BR_ON_NULL, 0, Instruction.SET_LOCAL, 1))) {
			List<byte[]> bodies = new ArrayList<>();
			for (int k = 0; k < 4; k++) {
				bodies.add(withLocal(EQREF, body(bytes(0x02, EQREF, 0x41, 5 + k, 0xFB, 0x1C), branch, run, behind)));
			}
			byte[] module = module(all(1, 4), bodies);
			validate(module);

			byte[] outlined = outlined(module);

			validate(outlined);
			assertThat(typeOf(outlined, 4)).isEqualTo(new FuncType(List.of(eqref), List.of(eqref)));
			List<byte[]> entries = entries(outlined);
			assertThat(entries.get(4)).isEqualTo(body(bytes(GET, 0), run));
			for (int k = 0; k < 4; k++) {
				assertThat(entries.get(k)).isEqualTo(withLocal(EQREF,
						body(bytes(0x02, EQREF, 0x41, 5 + k, 0xFB, 0x1C), branch, bytes(CALL, 4), behind)));
			}
		}
	}

}
