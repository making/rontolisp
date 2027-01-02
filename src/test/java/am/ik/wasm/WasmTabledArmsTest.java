package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntPredicate;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A {@code br_table} whose arms each leave the function as one
 * {@code return_call_indirect} through a table of functions, on hand-assembled modules:
 * an arm handing the call's arguments on is its callee's slot, any other arm a function
 * appended, a dispatch that grows a little is taken where another pays for it, and one an
 * arm of which goes on in its function stays as it is.
 */
class WasmTabledArmsTest {

	@TempDir
	Path tempDir;

	// Type 0: (i32, i32) -> i32; type 1: (i32, i32) -> (i32, i32), a block's that hands
	// two values on; type 2: () -> i32 and type 3: (i32) -> i32, callees of arms that
	// push their own arguments.
	private static final Consumer<TypeDef> TYPES = types -> types
		.addFunc(new Type[] { Type.I32, Type.I32 }, new Type[] { Type.I32 })
		.addFunc(new Type[] { Type.I32, Type.I32 }, new Type[] { Type.I32, Type.I32 })
		.addFunc(new Type[] {}, new Type[] { Type.I32 })
		.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 });

	private static final int[] LABELS = { 0, 1, 2, 3, 4, 5, 6, 7, 0, 1, 2, 3 };

	/** No function asks for its bytes alone. */
	private static final IntPredicate NONE = f -> false;

	@Test
	void aDispatchWhoseArmsLeaveGoesThroughATable() throws Exception {
		// 0..5: x + i + 10 * (k + 1).
		List<byte[]> bodies = new ArrayList<>();
		List<Consumer<WasmWriter>> arms = new ArrayList<>();
		List<Consumer<WasmWriter>> handed = new ArrayList<>();
		for (int k = 0; k < 6; k++) {
			int callee = k;
			bodies.add(body(0, w -> {
				op(w, Instruction.GET_LOCAL, 0);
				op(w, Instruction.GET_LOCAL, 1);
				w.write(Instruction.I32_ADD);
				constant(w, 10 * (callee + 1));
				w.write(Instruction.I32_ADD);
			}));
			arms.add(w -> {
				op(w, Instruction.GET_LOCAL, 0);
				op(w, Instruction.GET_LOCAL, 1);
				op(w, Instruction.RETURN_CALL, callee);
			});
			handed.add(w -> op(w, Instruction.RETURN_CALL, callee));
		}
		// 6: the dispatcher over its second parameter, a label an arm but the last four,
		// which name the first four again; the default the last arm, which falls off the
		// function's end. An arm of its own instructions, what it returns the one value
		// left; an arm writing a local of the dispatcher before it reads it.
		arms.add(w -> {
			op(w, Instruction.GET_LOCAL, 0);
			constant(w, 100);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.RETURN);
		});
		arms.add(w -> {
			op(w, Instruction.GET_LOCAL, 1);
			op(w, Instruction.SET_LOCAL, 2);
			op(w, Instruction.GET_LOCAL, 2);
			op(w, Instruction.GET_LOCAL, 0);
			w.write(Instruction.I32_MUL);
			w.write(Instruction.RETURN);
		});
		arms.add(w -> constant(w, 7));
		bodies.add(body(1, w -> dispatch(w, arms, LABELS, 8, 0x40, -1)));
		// 7: the parameters read once in front of blocks that hand them on, and a test
		// in front of the index that goes to the default's arm. An arm takes the values
		// handed in, one drops them, and the default, which leaves them under its own,
		// reads a local the first of them stands for.
		handed.add(w -> {
			w.write(Instruction.I32_ADD);
			w.write(Instruction.RETURN);
		});
		handed.add(w -> {
			w.write(Instruction.DROP);
			w.write(Instruction.DROP);
			constant(w, 9);
			w.write(Instruction.RETURN);
		});
		handed.add(w -> {
			op(w, Instruction.GET_LOCAL, 0);
			constant(w, 1000);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.RETURN);
		});
		bodies.add(body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.GET_LOCAL, 1);
			dispatch(w, handed, LABELS, 8, 1, 10);
		}));
		// 8: 400 labels of one arm, twelve bytes more through the table, a 34th of its
		// own: what the two above save pays for it. 9: 40 labels, more than a sixth: not
		// taken.
		bodies.add(body(0, w -> dispatch(w, arms.subList(0, 1), new int[400], 0, 0x40, -1)));
		bodies.add(body(0, w -> dispatch(w, arms.subList(0, 1), new int[40], 0, 0x40, -1)));
		// 10: arms that are tail calls of functions of another type, () -> i32, pushing
		// nothing: each its callee's slot. The default's arm reads the index, which no
		// such function has: it stays in the function, behind a test of the index, as
		// the test in front of it goes to it.
		List<Consumer<WasmWriter>> own = new ArrayList<>();
		for (int k = 0; k < 8; k++) {
			int callee = 12 + k % 4;
			own.add(w -> op(w, Instruction.RETURN_CALL, callee));
		}
		own.add(w -> {
			op(w, Instruction.GET_LOCAL, 1);
			constant(w, 1000);
			w.write(Instruction.I32_ADD);
			w.write(Instruction.RETURN);
		});
		bodies.add(body(0, w -> dispatch(w, own, new int[] { 0, 1, 2, 3, 4, 5, 6, 7 }, 8, 0x40, 6)));
		// 11: arms pushing the first parameter to functions of (i32) -> i32, labels that
		// name the default's arm, which is a function of that type too.
		List<Consumer<WasmWriter>> pushing = new ArrayList<>();
		for (int k = 0; k < 8; k++) {
			int callee = 16 + k % 2;
			pushing.add(w -> {
				op(w, Instruction.GET_LOCAL, 0);
				op(w, Instruction.RETURN_CALL, callee);
			});
		}
		pushing.add(w -> {
			constant(w, 5);
			w.write(Instruction.RETURN);
		});
		bodies.add(body(0, w -> dispatch(w, pushing, new int[] { 0, 1, 8, 2, 3, 8, 4, 5, 6, 7 }, 8, 0x40, -1)));
		// 12..15: () -> 200 + k; 16, 17: x -> x + 300 + k.
		for (int k = 0; k < 4; k++) {
			int value = 200 + k;
			bodies.add(body(0, w -> constant(w, value)));
		}
		for (int k = 0; k < 2; k++) {
			int value = 300 + k;
			bodies.add(body(0, w -> {
				op(w, Instruction.GET_LOCAL, 0);
				constant(w, value);
				w.write(Instruction.I32_ADD);
			}));
		}
		byte[] module = module(new int[] { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2, 2, 2, 2, 3, 3 }, bodies,
				Map.of("d", 6, "h", 7, "p", 8, "q", 9, "o", 10, "r", 11));
		validate(module);

		byte[] tabled = WasmTabledArms.table(module, NONE);

		assertThat(tabled.length).isLessThan(module.length);
		validate(tabled);
		List<WasmSections.Section> sections = WasmSections.parseSections(tabled);
		// one table: a slot a label and the default's, of 6, 7, 8 and 11, a label's of 10
		int slots = 13 + 13 + 401 + 8 + 11;
		assertThat(Objects.requireNonNull(WasmSections.find(sections, 4)).payload()).containsExactly(1, 0x70, 1,
				slots & 0x7F | 0x80, slots >> 7, slots & 0x7F | 0x80, slots >> 7);
		// the slots: a callee where the arm handed the arguments on, else the function
		// appended for the arm
		byte[] element = Objects.requireNonNull(WasmSections.find(sections, 9)).payload();
		assertThat(java.util.Arrays.copyOf(element, 7 + 26)).containsExactly(1, 0, Instruction.I32_CONST, 0,
				Instruction.END, slots & 0x7F | 0x80, slots >> 7, 0, 1, 2, 3, 4, 5, 18, 19, 0, 1, 2, 3, 20, 0, 1, 2, 3,
				4, 5, 21, 22, 0, 1, 2, 3, 23);
		assertThat(java.util.Arrays.copyOfRange(element, 7 + 26, 7 + 26 + 401)).containsOnly(0);
		// the callees of the arms that push their own arguments, whatever the type; the
		// default's arm a function of their type
		assertThat(java.util.Arrays.copyOfRange(element, 7 + 26 + 401, element.length)).containsExactly(12, 13, 14, 15,
				12, 13, 14, 15, 16, 17, 24, 16, 17, 24, 16, 17, 16, 17, 24);
		assertThat(WasmSections.parseFunctionSection(Objects.requireNonNull(WasmSections.find(sections, 3)).payload()))
			.containsExactly(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 2, 2, 2, 2, 3, 3, 0, 0, 0, 0, 0, 0, 3);
		List<byte[]> entries = WasmSections
			.parseCodeEntries(Objects.requireNonNull(WasmSections.find(sections, 10)).payload());
		// the parameters, the index kept for the bound, an index past the labels the
		// default's slot
		assertThat(entries.get(6)).containsExactly(1, 2, Type.I32.code(), Instruction.GET_LOCAL, 0,
				Instruction.GET_LOCAL, 1, Instruction.GET_LOCAL, 1, Instruction.TEE_LOCAL, 3, Instruction.I32_CONST, 12,
				Instruction.GET_LOCAL, 3, Instruction.I32_CONST, 12, Instruction.I32_LT_U, Instruction.SELECT,
				Instruction.RETURN_CALL_INDIRECT, 0, 0, Instruction.END);
		// the values in front as they stood, a value the test takes the default's slot
		assertThat(entries.get(7)).containsExactly(1, 1, Type.I32.code(), Instruction.GET_LOCAL, 0,
				Instruction.GET_LOCAL, 1, Instruction.GET_LOCAL, 1, Instruction.I32_CONST, 10, Instruction.I32_GT_U,
				Instruction.IF, Type.I32.code(), Instruction.I32_CONST, 12, Instruction.ELSE, Instruction.GET_LOCAL, 1,
				Instruction.END, Instruction.TEE_LOCAL, 2, Instruction.I32_CONST, 12, Instruction.GET_LOCAL, 2,
				Instruction.I32_CONST, 12, Instruction.I32_LT_U, Instruction.SELECT, Instruction.I32_CONST, 13,
				Instruction.I32_ADD, Instruction.RETURN_CALL_INDIRECT, 0, 0, Instruction.END);
		assertThat(entries.get(9)).isEqualTo(bodies.get(9));
		// the test in front of the index and the index past the labels go to the
		// default's arm behind the call
		assertThat(entries.get(10)).containsExactly(1, 1, Type.I32.code(), Instruction.BLOCK, 0x40,
				Instruction.GET_LOCAL, 1, Instruction.I32_CONST, 6, Instruction.I32_GT_U, Instruction.BR_IF, 0,
				Instruction.GET_LOCAL, 1, Instruction.TEE_LOCAL, 2, Instruction.I32_CONST, 8, Instruction.I32_GE_U,
				Instruction.BR_IF, 0, Instruction.GET_LOCAL, 2, Instruction.I32_CONST, 0xAB, 0x03, Instruction.I32_ADD,
				Instruction.RETURN_CALL_INDIRECT, 2, 0, Instruction.END, Instruction.GET_LOCAL, 1,
				Instruction.I32_CONST, 0xE8, 0x07, Instruction.I32_ADD, Instruction.RETURN, Instruction.END);
		// what the arms push in front of the index
		assertThat(entries.get(11)).containsExactly(1, 1, Type.I32.code(), Instruction.GET_LOCAL, 0,
				Instruction.GET_LOCAL, 1, Instruction.TEE_LOCAL, 2, Instruction.I32_CONST, 10, Instruction.GET_LOCAL, 2,
				Instruction.I32_CONST, 10, Instruction.I32_LT_U, Instruction.SELECT, Instruction.I32_CONST, 0xB3, 0x03,
				Instruction.I32_ADD, Instruction.RETURN_CALL_INDIRECT, 3, 0, Instruction.END);
		assertThat(entries.get(18)).containsExactly(0, Instruction.GET_LOCAL, 0, Instruction.I32_CONST, 0xE4, 0x00,
				Instruction.I32_ADD, Instruction.END);
		assertThat(entries.get(19)).containsExactly(1, 1, Type.I32.code(), Instruction.GET_LOCAL, 1,
				Instruction.SET_LOCAL, 2, Instruction.GET_LOCAL, 2, Instruction.GET_LOCAL, 0, Instruction.I32_MUL,
				Instruction.END);
		assertThat(entries.get(20)).containsExactly(0, Instruction.I32_CONST, 7, Instruction.END);
		// the values handed in pushed again for the arm that takes them, not for the one
		// that drops them nor the one that reaches under nothing
		assertThat(entries.get(21)).containsExactly(0, Instruction.GET_LOCAL, 0, Instruction.GET_LOCAL, 1,
				Instruction.I32_ADD, Instruction.END);
		assertThat(entries.get(22)).containsExactly(0, Instruction.I32_CONST, 9, Instruction.END);
		assertThat(entries.get(23)).containsExactly(0, Instruction.GET_LOCAL, 0, Instruction.I32_CONST, 0xE8, 0x07,
				Instruction.I32_ADD, Instruction.END);
		assertThat(entries.get(24)).containsExactly(0, Instruction.I32_CONST, 5, Instruction.END);
		for (String export : List.of("d", "h", "p", "q", "o", "r")) {
			for (int index : new int[] { 0, 5, 6, 7, 8, 10, 11, 12, 399, 400, 1000, -1 }) {
				@Nullable String answer = invoke(module, export, 3, index);
				if (answer != null) {
					assertThat(invoke(tabled, export, 3, index)).as("%s of index %d", export, index).isEqualTo(answer);
				}
			}
		}
		// a module whose dispatches are taken is left as it is
		assertThat(WasmTabledArms.table(tabled, NONE)).isSameAs(tabled);
		// A table the module holds already is the one the arms go on in, behind its
		// slots: the segment's offset and each dispatch's index past them.
		byte[] behind = WasmTabledArms.table(withTable(module, 5), NONE);
		validate(behind);
		List<WasmSections.Section> behindSections = WasmSections.parseSections(behind);
		assertThat(Objects.requireNonNull(WasmSections.find(behindSections, 4)).payload()).containsExactly(1, 0x70, 1,
				slots + 5 & 0x7F | 0x80, slots + 5 >> 7, slots + 5 & 0x7F | 0x80, slots + 5 >> 7);
		assertThat(Objects.requireNonNull(WasmSections.find(behindSections, 9)).payload()).startsWith(1, 0,
				Instruction.I32_CONST, 5, Instruction.END, slots & 0x7F | 0x80, slots >> 7, 0, 1, 2, 3, 4, 5);
		assertThat(
				WasmSections.parseCodeEntries(Objects.requireNonNull(WasmSections.find(behindSections, 10)).payload())
					.get(6))
			.containsExactly(1, 2, Type.I32.code(), Instruction.GET_LOCAL, 0, Instruction.GET_LOCAL, 1,
					Instruction.GET_LOCAL, 1, Instruction.TEE_LOCAL, 3, Instruction.I32_CONST, 12,
					Instruction.GET_LOCAL, 3, Instruction.I32_CONST, 12, Instruction.I32_LT_U, Instruction.SELECT,
					Instruction.I32_CONST, 5, Instruction.I32_ADD, Instruction.RETURN_CALL_INDIRECT, 0, 0,
					Instruction.END);
		for (int index : new int[] { 0, 5, 6, 7, 8, 12, 399 }) {
			@Nullable String answer = invoke(module, "d", 3, index);
			if (answer != null) {
				assertThat(invoke(behind, "d", 3, index)).as("d of index %d", index).isEqualTo(answer);
				assertThat(invoke(behind, "p", 3, index)).as("p of index %d", index)
					.isEqualTo(invoke(module, "p", 3, index));
			}
		}
		// a table may hold 20,000 slots: a dispatch that would pass them stays as it is
		byte[] full = withTable(module, WasmTabledArms.MAX_SLOTS - 5);
		assertThat(WasmTabledArms.table(full, NONE)).isSameAs(full);
		// and so does one whose functions an instance has no room for beside its globals
		byte[] crowded = WasmOperandParamsTest.withGlobals(module, 65_024);
		assertThat(WasmTabledArms.table(crowded, NONE)).isSameAs(crowded);
	}

	@Test
	void whatTheDispatchesThatShrinkSavePaysForTheLeastGrowthFirst() {
		// 0: x + i. 1: nine arms handing their parameters on to 0, fewer bytes through
		// the table. 2: 26 arms handing other values on, a function each and a byte
		// more. 3: 400 labels of one arm, twelve bytes more, a smaller part of its own:
		// taken first, and what is left does not pay for 2.
		Consumer<WasmWriter> handing = w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.GET_LOCAL, 1);
			op(w, Instruction.RETURN_CALL, 0);
		};
		List<Consumer<WasmWriter>> shrinking = new ArrayList<>();
		for (int k = 0; k < 9; k++) {
			shrinking.add(handing);
		}
		List<Consumer<WasmWriter>> own = new ArrayList<>();
		for (int k = 0; k < 26; k++) {
			int value = k;
			own.add(w -> {
				op(w, Instruction.GET_LOCAL, 0);
				constant(w, value);
				w.write(Instruction.I32_ADD);
				op(w, Instruction.GET_LOCAL, 1);
				op(w, Instruction.RETURN_CALL, 0);
			});
		}
		List<byte[]> bodies = new ArrayList<>();
		bodies.add(body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.I32_ADD);
		}));
		bodies.add(body(0, w -> dispatch(w, shrinking, labels(8), 8, 0x40, -1)));
		bodies.add(body(0, w -> dispatch(w, own, labels(25), 25, 0x40, -1)));

		assertThat(tabled(bodies, NONE)).containsExactly(1, 2);

		bodies.add(body(0, w -> dispatch(w, shrinking.subList(0, 1), new int[400], 0, 0x40, -1)));

		assertThat(tabled(bodies, NONE)).containsExactly(1, 3);
		// one in a function that asks for its bytes alone does not grow, one that shrinks
		// is taken there too
		assertThat(tabled(bodies, f -> f == 1 || f == 3)).containsExactly(1, 2);
	}

	// The functions of a module of these bodies whose dispatch goes through a table.
	private static List<Integer> tabled(List<byte[]> bodies, IntPredicate sized) {
		byte[] module = module(new int[bodies.size()], bodies, Map.of("d", 1));
		List<byte[]> entries = WasmSections.parseCodeEntries(Objects
			.requireNonNull(WasmSections.find(WasmSections.parseSections(WasmTabledArms.table(module, sized)), 10))
			.payload());
		List<Integer> tabled = new ArrayList<>();
		for (int f = 0; f < bodies.size(); f++) {
			if (!java.util.Arrays.equals(entries.get(f), bodies.get(f))) {
				tabled.add(f);
			}
		}
		return tabled;
	}

	private static int[] labels(int count) {
		return java.util.stream.IntStream.range(0, count).toArray();
	}

	// The module with a table of `slots` empty slots of its own.
	private static byte[] withTable(byte[] module, int slots) {
		ByteArrayOutputStream table = new ByteArrayOutputStream();
		table.write(1);
		table.write(0x70);
		table.write(1);
		WasmSections.writeU(table, slots);
		WasmSections.writeU(table, slots);
		List<WasmSections.Section> sections = new ArrayList<>();
		for (WasmSections.Section s : WasmSections.parseSections(module)) {
			sections.add(s);
			if (s.id() == 3) {
				sections.add(new WasmSections.Section(4, table.toByteArray()));
			}
		}
		return WasmSections.assemble(sections);
	}

	@Test
	void aDispatchAnArmOfWhichGoesOnInItsFunctionStaysAsItIs() throws Exception {
		List<byte[]> bodies = new ArrayList<>();
		List<Consumer<WasmWriter>> handingOn = new ArrayList<>();
		for (int k = 0; k < 8; k++) {
			int callee = k;
			bodies.add(body(0, w -> {
				op(w, Instruction.GET_LOCAL, 0);
				constant(w, callee);
				w.write(Instruction.I32_ADD);
			}));
			handingOn.add(w -> {
				op(w, Instruction.GET_LOCAL, 0);
				op(w, Instruction.GET_LOCAL, 1);
				op(w, Instruction.RETURN_CALL, callee);
			});
		}
		// 8: the last arm branches to the function's own label
		List<Consumer<WasmWriter>> branching = new ArrayList<>(handingOn);
		branching.add(w -> {
			constant(w, 7);
			op(w, Instruction.BR, 0);
		});
		bodies.add(body(1, w -> dispatch(w, branching, LABELS, 8, 0x40, -1)));
		// 9: an arm reads a local the dispatcher wrote in front of the dispatch (not the
		// default's, which would stay in the function)
		List<Consumer<WasmWriter>> reading = new ArrayList<>(handingOn);
		reading.add(w -> {
			op(w, Instruction.GET_LOCAL, 2);
			w.write(Instruction.RETURN);
		});
		bodies.add(body(1, w -> {
			constant(w, 42);
			op(w, Instruction.SET_LOCAL, 2);
			dispatch(w, reading, new int[] { 0, 1, 2, 3, 4, 5, 6, 7, 8, 1, 2, 3 }, 0, 0x40, -1);
		}));
		// 10: the dispatch stands in a try_table, whose handlers a tail call leaves
		List<Consumer<WasmWriter>> returning = new ArrayList<>(handingOn);
		returning.add(w -> {
			constant(w, 7);
			w.write(Instruction.RETURN);
		});
		bodies.add(body(1, w -> {
			w.write(Instruction.TRY_TABLE, Type.I32.code(), 0);
			dispatch(w, returning, LABELS, 8, 0x40, -1);
			w.write(Instruction.END);
		}));
		// 11: twelve bytes more through the table, a 34th of its own, and nothing to pay
		// for it
		bodies.add(body(0, w -> dispatch(w, handingOn.subList(0, 1), new int[400], 0, 0x40, -1)));
		// 12: arms that push their own arguments, and the default's in front of the last
		// one, whose block it names: outside the dispatch that is another
		List<Consumer<WasmWriter>> between = new ArrayList<>();
		for (int k = 0; k < 8; k++) {
			between.add(w -> {
				op(w, Instruction.GET_LOCAL, 0);
				op(w, Instruction.RETURN_CALL, 13);
			});
		}
		between.add(w -> {
			op(w, Instruction.GET_LOCAL, 1);
			op(w, Instruction.BR_IF, 0);
			constant(w, 1000);
			w.write(Instruction.RETURN);
		});
		between.add(w -> {
			constant(w, 7);
			w.write(Instruction.RETURN);
		});
		bodies.add(body(0, w -> dispatch(w, between, new int[] { 0, 1, 2, 3, 4, 5, 6, 7, 9 }, 8, 0x40, -1)));
		bodies.add(body(0, w -> op(w, Instruction.GET_LOCAL, 0)));
		byte[] module = module(new int[] { 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 3 }, bodies,
				Map.of("a", 8, "b", 9, "c", 10, "p", 11, "m", 12));
		validate(module);

		assertThat(WasmTabledArms.table(module, NONE)).isSameAs(module);
	}

	// The blocks of the arms, each of the block type, the index (the second parameter)
	// behind a test that goes to the default's arm where the parameter is over `guard`
	// (none for -1), the table, and each arm behind its block's end; a label an arm's
	// number, the innermost the first.
	private static void dispatch(WasmWriter w, List<Consumer<WasmWriter>> arms, int[] labels, int defaultArm,
			int blockType, int guard) {
		for (int i = 0; i < arms.size(); i++) {
			w.write(Instruction.BLOCK, blockType);
		}
		if (guard >= 0) {
			op(w, Instruction.GET_LOCAL, 1);
			constant(w, guard);
			w.write(Instruction.I32_GT_U);
			op(w, Instruction.BR_IF, defaultArm);
		}
		op(w, Instruction.GET_LOCAL, 1);
		w.write(Instruction.BR_TABLE);
		w.writeUnsignedLeb128(labels.length);
		for (int label : labels) {
			w.writeUnsignedLeb128(label);
		}
		w.writeUnsignedLeb128(defaultArm);
		for (Consumer<WasmWriter> arm : arms) {
			w.write(Instruction.END);
			arm.accept(w);
		}
	}

	private static byte[] module(int[] funcTypes, List<byte[]> bodies, Map<String, Integer> exports) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm").writeLittleEndian4(1).writeTypeSection(TYPES).writeFunction(functions -> {
			for (int t : funcTypes) {
				functions.addFunction(t);
			}
		})
			.writeExport(ex -> exports.entrySet()
				.stream()
				.sorted(Map.Entry.comparingByKey())
				.forEach(e -> ex.addExport(e.getKey(), ExternalKind.FUNCTION, e.getValue())))
			.writeCode(code -> {
				for (byte[] body : bodies) {
					code.addFunction(body);
				}
			});
		return out.toByteArray();
	}

	private static byte[] body(int i32Locals, Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		if (i32Locals == 0) {
			w.write(0);
		}
		else {
			w.write(1);
			w.write(i32Locals);
			w.write(Type.I32);
		}
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	private static void op(WasmWriter w, int opcode, int immediate) {
		w.write(opcode);
		w.writeUnsignedLeb128(immediate);
	}

	private static void constant(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

	private void validate(byte[] module) throws IOException, InterruptedException {
		if (!onPath("wasm-tools")) {
			return;
		}
		Path file = this.tempDir.resolve("tabled.wasm");
		Files.write(file, module);
		Process process = new ProcessBuilder("wasm-tools", "validate", file.toString()).redirectErrorStream(true)
			.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor()).as("wasm-tools validate failed:%n%s", output).isZero();
	}

	private @Nullable String invoke(byte[] module, String export, int... arguments)
			throws IOException, InterruptedException {
		if (!onPath("wasmtime")) {
			return null;
		}
		Path file = this.tempDir.resolve("run.wasm");
		Files.write(file, module);
		List<String> command = new ArrayList<>(List.of("wasmtime", "run", "--invoke", export, file.toString()));
		for (int argument : arguments) {
			command.add(Integer.toString(argument));
		}
		Process run = new ProcessBuilder(command)
			.redirectInput(ProcessBuilder.Redirect.from(new java.io.File("/dev/null")))
			.start();
		String stdout = new String(run.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		String stderr = new String(run.getErrorStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(run.waitFor()).as("wasmtime run failed:%n%s", stderr).isZero();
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

}
