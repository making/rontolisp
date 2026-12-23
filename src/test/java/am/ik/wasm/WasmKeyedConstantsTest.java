package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.IntUnaryOperator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The constants of a dispatch's arms in a table of the static data, on a hand-assembled
 * module: arms the same but for one constant are one arm reading it by the key, whatever
 * the constants' width, the arms of another kind stay, and a dispatch stays as it is
 * where the table does not pay, where a branch besides the table's comes to its arms -- a
 * test's or a null test's --, where few of its arms push a constant, where they leave for
 * blocks of their own and where the room is taken.
 */
class WasmKeyedConstantsTest {

	// Where the tables may go.
	private static final int ROOM = 0x1000;

	@TempDir
	Path tempDir;

	@Test
	void theArmsTheSameButForAConstantAreOneReadingItByTheKey() throws Exception {
		List<byte[]> bodies = new ArrayList<>();
		// 0: x * 7 + c, what the arms hand their constant to.
		bodies.add(body(0, w -> {
			op(w, Instruction.GET_LOCAL, 0);
			constant(w, 7);
			w.write(Instruction.I32_MUL);
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.I32_ADD);
		}));
		// 1: nine such arms, one named by two keys, an arm of its own instructions and a
		// hole between them.
		List<Consumer<WasmWriter>> mixed = pushing(9, k -> 58_628 + 12 * k * k);
		mixed.add(returning(5));
		mixed.add(returning(7));
		bodies.add(dispatch(mixed, new int[] { 0, 1, 2, 10, 3, 4, 9, 5, 6, 7, 8, 1 }, 10, false));
		// 2: constants past sixteen bits, eight apart at the least; no key but theirs.
		List<Consumer<WasmWriter>> wide = pushing(12, k -> 0x60000 + 8 * 1031 * k);
		wide.add(returning(7));
		bodies.add(dispatch(wide, labels(12), 12, false));
		// 3: constants two bytes hold none of, the least below zero.
		List<Consumer<WasmWriter>> spread = pushing(12, k -> 1_000_003 * k - 3);
		spread.add(returning(7));
		bodies.add(dispatch(spread, labels(12), 12, false));
		// 4: three arms save less than a table costs. 5, 6: tests in front of the table
		// come to its arms with no key of theirs, by br_if and by br_on_null. 7: nine
		// arms of a hundred.
		List<Consumer<WasmWriter>> few = pushing(3, k -> 58_628 + 12 * k);
		few.add(returning(7));
		bodies.add(dispatch(few, new int[] { 0, 1, 2, 0, 1, 2, 0, 1 }, 3, false));
		bodies.add(dispatch(mixed, labels(9), 10, true));
		bodies.add(dispatch(mixed, labels(9), 10, 0x40, w -> {
			for (int i = 0; i < mixed.size(); i++) {
				op(w, Instruction.GET_LOCAL, 1);
				constant(w, 10 + i);
				w.write(Instruction.I32_EQ);
				w.write(Instruction.IF, Type.FUNCREF.code(), Instruction.REF_NULL, Type.FUNCREF.code(),
						Instruction.ELSE);
				op(w, Instruction.REF_FUNC, 10);
				w.write(Instruction.END);
				op(w, Instruction.BR_ON_NULL, i);
				w.write(Instruction.DROP);
			}
		}));
		List<Consumer<WasmWriter>> others = pushing(9, k -> 58_628 + 12 * k);
		for (int k = 0; k < 91; k++) {
			int alone = k;
			others.add(w -> {
				op(w, Instruction.GET_LOCAL, 0);
				w.write(Instruction.I32_CTZ);
				for (int bit = 0; bit < 7; bit++) {
					w.write((alone >> bit & 1) == 0 ? Instruction.I32_EQZ : Instruction.I32_CLZ);
				}
				w.write(Instruction.RETURN);
			});
		}
		others.add(returning(7));
		bodies.add(dispatch(others, labels(100), 100, false));
		// 8: arms a null test leaves for a block of each one's own, by one label. 9: five
		// it leaves for one block, by a label each.
		List<Consumer<WasmWriter>> apart = new ArrayList<>();
		List<Consumer<WasmWriter>> together = new ArrayList<>();
		for (int k = 0; k < 9; k++) {
			apart.add(leaving(w -> w.write(Instruction.REF_NULL, Type.I31.code()), 0, k));
			apart.add(returning(20 + k));
			if (k < 5) {
				together.add(leaving(WasmKeyedConstantsTest::reference, 4 - k, k));
			}
		}
		apart.add(returning(7));
		together.add(returning(7));
		bodies.add(dispatch(apart, new int[] { 0, 2, 4, 6, 8, 10, 12, 14, 16 }, 18, false));
		bodies.add(dispatch(together, new int[] { 0, 1, 2, 3, 4, 5, 5, 5 }, 5, false));
		bodies.add(answers(1, 9, f -> f == 7 ? 101 : 21));
		byte[] module = module(bodies);
		WasmLadderArmsTest.validate(module);

		byte[] tabled = WasmKeyedConstants.table(module, ROOM - 1, 2 * ROOM, true);

		assertThat(tabled.length).isLessThan(module.length);
		WasmLadderArmsTest.validate(tabled);
		// The tables behind one another from the room's first even address, the dispatch
		// saving the most first: 2's (c - 0x60000) >> 3, 3's four bytes each, 1's, whose
		// hole and whose key of another arm repeat the constant in front of them, 9's.
		ByteArrayOutputStream tables = new ByteArrayOutputStream();
		for (int k = 0; k < 12; k++) {
			entry(tables, 1031 * k, 2);
		}
		for (int k = 0; k < 12; k++) {
			entry(tables, 1_000_003 * k - 3, 4);
		}
		for (int k : new int[] { 0, 1, 2, 2, 3, 4, 4, 5, 6, 7, 8, 1 }) {
			entry(tables, 58_628 + 12 * k * k, 2);
		}
		for (int k = 0; k < 5; k++) {
			entry(tables, 58_628 + 12 * k, 2);
		}
		byte[] written = tables.toByteArray();
		assertThat(section(tabled, 11))
			.startsWith(2, 0, Instruction.I32_CONST, 8, Instruction.END, 3, 1, 2, 3, 0, Instruction.I32_CONST, 0x80,
					0x20, Instruction.END, written.length)
			.endsWith(written)
			.hasSize(15 + written.length);
		// The arms gone leave a block with nothing behind it, the last pass's to take.
		byte[] unwrapped = WasmUntargetedBlocks.unwrap(tabled);
		WasmLadderArmsTest.validate(unwrapped);
		List<byte[]> entries = WasmSections.parseCodeEntries(section(unwrapped, 10));
		assertThat(entries.get(1)).containsExactly(1, 1, Type.I32.code(), Instruction.BLOCK, 0x40, Instruction.BLOCK,
				0x40, Instruction.BLOCK, 0x40, Instruction.GET_LOCAL, 1, Instruction.TEE_LOCAL, 2, Instruction.BR_TABLE,
				12, 0, 0, 0, 2, 0, 0, 1, 0, 0, 0, 0, 0, 2, Instruction.END, Instruction.GET_LOCAL, 0,
				Instruction.GET_LOCAL, 2, Instruction.CALL, 13, Instruction.RETURN_CALL, 0, Instruction.END,
				Instruction.I32_CONST, 5, Instruction.RETURN, Instruction.END, Instruction.I32_CONST, 7,
				Instruction.RETURN, Instruction.END);
		// one arm but the default's: a comparison
		for (int f = 2; f <= 3; f++) {
			assertThat(entries.get(f)).containsExactly(1, 1, Type.I32.code(), Instruction.BLOCK, 0x40,
					Instruction.BLOCK, 0x40, Instruction.GET_LOCAL, 1, Instruction.TEE_LOCAL, 2, Instruction.I32_CONST,
					12, Instruction.I32_LT_U, Instruction.BR_IF, 0, Instruction.BR, 1, Instruction.END,
					Instruction.GET_LOCAL, 0, Instruction.GET_LOCAL, 2, Instruction.CALL, 9 + f,
					Instruction.RETURN_CALL, 0, Instruction.END, Instruction.I32_CONST, 7, Instruction.RETURN,
					Instruction.END);
		}
		assertThat(entries.get(9)).containsExactly(1, 1, Type.I32.code(), Instruction.BLOCK, 0x40, Instruction.BLOCK,
				0x40, Instruction.GET_LOCAL, 1, Instruction.TEE_LOCAL, 2, Instruction.BR_TABLE, 8, 0, 0, 0, 0, 0, 1, 1,
				1, 1, Instruction.END, Instruction.I32_CONST, 0, Instruction.GC_PREFIX, Instruction.I31_REF_NEW,
				Instruction.BR_ON_NULL, 0, Instruction.DROP, Instruction.GET_LOCAL, 0, Instruction.GET_LOCAL, 2,
				Instruction.CALL, 14, Instruction.RETURN_CALL, 0, Instruction.END, Instruction.I32_CONST, 7,
				Instruction.RETURN, Instruction.END);
		for (int f = 4; f < 9; f++) {
			assertThat(WasmSections.parseCodeEntries(section(tabled, 10)).get(f)).as("function %d", f)
				.isEqualTo(bodies.get(f));
		}
		assertThat(entries.get(11)).containsExactly(0, Instruction.GET_LOCAL, 0, Instruction.I32_CONST, 1,
				Instruction.I32_SHL, Instruction.I32_LOAD16_U, 1, 0x80, 0x20, Instruction.I32_CONST, 3,
				Instruction.I32_SHL, Instruction.I32_CONST, 0x80, 0x80, 0x18, Instruction.I32_ADD, Instruction.END);
		assertThat(entries.get(12)).containsExactly(0, Instruction.GET_LOCAL, 0, Instruction.I32_CONST, 2,
				Instruction.I32_SHL, Instruction.I32_LOAD, 1, 0x98, 0x20, Instruction.END);
		assertThat(entries.get(13)).containsExactly(0, Instruction.GET_LOCAL, 0, Instruction.I32_CONST, 1,
				Instruction.I32_SHL, Instruction.I32_LOAD16_U, 1, 0xC8, 0x20, Instruction.END);
		assertThat(WasmOperandParamsTest.invoke(this.tempDir, unwrapped, "f"))
			.isEqualTo(WasmOperandParamsTest.invoke(this.tempDir, module, "f"));
		// a room for the one of the least bytes alone, and for none
		assertThat(section(WasmKeyedConstants.table(module, ROOM, ROOM + 25, true), 11)).hasSize(15 + 24);
		assertThat(WasmKeyedConstants.table(module, ROOM, ROOM + 9, true)).isSameAs(module);
	}

	private static void entry(ByteArrayOutputStream out, int value, int bytes) {
		for (int b = 0; b < bytes; b++) {
			out.write(value >>> 8 * b);
		}
	}

	static byte[] section(byte[] module, int id) {
		return Objects.requireNonNull(WasmSections.find(WasmSections.parseSections(module), id)).payload();
	}

	private static List<Consumer<WasmWriter>> pushing(int count, IntUnaryOperator value) {
		List<Consumer<WasmWriter>> arms = new ArrayList<>();
		for (int k = 0; k < count; k++) {
			int pushed = value.applyAsInt(k);
			arms.add(w -> {
				op(w, Instruction.GET_LOCAL, 0);
				constant(w, pushed);
				op(w, Instruction.RETURN_CALL, 0);
			});
		}
		return arms;
	}

	// Pushes a reference that is not null.
	private static void reference(WasmWriter w) {
		constant(w, 0);
		w.write(Instruction.GC_PREFIX, Instruction.I31_REF_NEW);
	}

	// The k-th arm of `pushing`, but where the reference it makes first is null.
	private static Consumer<WasmWriter> leaving(Consumer<WasmWriter> reference, int label, int k) {
		return w -> {
			reference.accept(w);
			op(w, Instruction.BR_ON_NULL, label);
			w.write(Instruction.DROP);
			pushing(k + 1, i -> 58_628 + 12 * i).get(k).accept(w);
		};
	}

	// () -> i32: what the functions `from` to `to` answer for 3 and every key from -1 to
	// their last, folded into one number.
	static byte[] answers(int from, int to, IntUnaryOperator last) {
		return body(1, w -> {
			for (int f = from; f <= to; f++) {
				for (int key = -1; key <= last.applyAsInt(f); key++) {
					op(w, Instruction.GET_LOCAL, 0);
					constant(w, 31);
					w.write(Instruction.I32_MUL);
					constant(w, 3);
					constant(w, key);
					op(w, Instruction.CALL, f);
					w.write(Instruction.I32_ADD);
					op(w, Instruction.SET_LOCAL, 0);
				}
			}
			op(w, Instruction.GET_LOCAL, 0);
		});
	}

	static Consumer<WasmWriter> returning(int value) {
		return w -> {
			constant(w, value);
			w.write(Instruction.RETURN);
		};
	}

	private static int[] labels(int count) {
		return java.util.stream.IntStream.range(0, count).toArray();
	}

	private static byte[] dispatch(List<Consumer<WasmWriter>> arms, int[] labels, int otherwise, boolean tested) {
		return dispatch(arms, labels, otherwise, 0x40, w -> {
			for (int i = 0; tested && i < arms.size(); i++) {
				op(w, Instruction.GET_LOCAL, 1);
				constant(w, 100 + i);
				w.write(Instruction.I32_EQ);
				op(w, Instruction.BR_IF, i);
			}
		});
	}

	// (x, key) -> i32: a block of the type an arm -- of (i32) -> (i32) the first
	// parameter handed in --, what stands in front of the table, the table over the
	// second parameter, and behind each block's end its arm.
	static byte[] dispatch(List<Consumer<WasmWriter>> arms, int[] labels, int otherwise, int blockType,
			Consumer<WasmWriter> front) {
		return body(0, w -> {
			if (blockType != 0x40) {
				op(w, Instruction.GET_LOCAL, 0);
			}
			for (int i = 0; i < arms.size(); i++) {
				w.write(Instruction.BLOCK, blockType);
			}
			front.accept(w);
			op(w, Instruction.GET_LOCAL, 1);
			w.write(Instruction.BR_TABLE);
			w.writeUnsignedLeb128(labels.length);
			for (int label : labels) {
				w.writeUnsignedLeb128(label);
			}
			w.writeUnsignedLeb128(otherwise);
			for (Consumer<WasmWriter> arm : arms) {
				w.write(Instruction.END);
				arm.accept(w);
			}
		});
	}

	private static byte[] module(List<byte[]> bodies) {
		return module(bodies, f -> f < bodies.size() - 1 ? 0 : 1);
	}

	// The functions of the types 0: (i32, i32) -> i32, 1: () -> i32, 2: (i32) -> i32 --
	// a block's too -- and 3: (i32, funcref) -> i32; the last one exported.
	static byte[] module(List<byte[]> bodies, IntUnaryOperator typeOf) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		new WasmWriter(out).write("\0asm")
			.writeLittleEndian4(1)
			.writeTypeSection(types -> types.addFunc(new Type[] { Type.I32, Type.I32 }, new Type[] { Type.I32 })
				.addFunc(new Type[] {}, new Type[] { Type.I32 })
				.addFunc(new Type[] { Type.I32 }, new Type[] { Type.I32 })
				.addFunc(new Type[] { Type.I32, Type.FUNCREF }, new Type[] { Type.I32 }))
			.writeFunction(functions -> {
				for (int f = 0; f < bodies.size(); f++) {
					functions.addFunction(typeOf.applyAsInt(f));
				}
			})
			.writeMemory(memories -> memories.addMemory(1))
			.writeExport(exports -> exports.addExport("f", ExternalKind.FUNCTION, bodies.size() - 1))
			.writeCode(code -> bodies.forEach(code::addFunction))
			.writeDataSection(data -> data.addActiveData(0, 8, new byte[] { 1, 2, 3 }));
		return out.toByteArray();
	}

	static byte[] body(int i32Locals, Consumer<WasmWriter> instructions) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		WasmWriter w = new WasmWriter(out);
		if (i32Locals == 0) {
			w.write(0);
		}
		else {
			w.write(1, i32Locals);
			w.write(Type.I32);
		}
		instructions.accept(w);
		w.write(Instruction.END);
		return out.toByteArray();
	}

	static void op(WasmWriter w, int opcode, int immediate) {
		w.write(opcode);
		w.writeUnsignedLeb128(immediate);
	}

	static void constant(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

}
