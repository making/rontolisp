package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

import am.ik.wasm.WasmCarriedLocals.Carry;
import am.ik.wasm.WasmMirroredLocals.Placement;
import am.ik.wasm.WasmMirroredLocals.Site;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Where the mirror stores go, on hand-assembled code of i32 locals whose store into the
 * mirror is {@code local.get L; global.set L}: each test assembles the code it hands the
 * pass and, beside it, the code the pass must answer.
 */
class WasmMirroredLocalsTest {

	/** Code under construction, the stores where a test expects them included. */
	private static final class Asm {

		final ByteArrayOutputStream out = new ByteArrayOutputStream();

		final WasmWriter w = new WasmWriter(this.out);

		final List<Site> sites = new ArrayList<>();

		final List<Carry> carries = new ArrayList<>();

		int size() {
			return this.out.size();
		}

		Asm op(int opcode, int immediate) {
			this.w.write(opcode);
			this.w.writeUnsignedLeb128(immediate);
			return this;
		}

		Asm set(int local, int value) {
			this.w.write(Instruction.I32_CONST);
			this.w.writeSignedLeb128(value);
			return op(Instruction.SET_LOCAL, local);
		}

		Asm raw(int... bytes) {
			for (int b : bytes) {
				this.w.write(b);
			}
			return this;
		}

		Asm site(int... locals) {
			this.sites.add(new Site(size(), locals));
			return this;
		}

		Asm store(int... locals) {
			for (int local : locals) {
				this.w.write(storeOf(local));
			}
			return this;
		}

		/**
		 * A protected region as the compilers lay it out: the push of {@code carried} in
		 * front of a landing block, {@code body} in a {@code try_table} inside it, the
		 * set of the payload into {@code payload} behind it, and the write-back -- then
		 * {@code behind}, a test's expected stores.
		 */
		Asm region(int[] carried, int payload, Runnable body, Runnable behind) {
			raw(Instruction.BLOCK, Type.I32.code());
			int pushStart = size();
			for (int local : carried) {
				op(Instruction.GET_LOCAL, local);
			}
			int pushEnd = size();
			raw(Instruction.BLOCK, Type.I32.code());
			raw(Instruction.TRY_TABLE, Type.I32.code(), 1, Instruction.CATCH, 0, 0);
			body.run();
			op(Instruction.CALL, 0);
			raw(Instruction.I32_CONST, 0, Instruction.END);
			op(Instruction.BR, 1);
			raw(Instruction.END);
			op(Instruction.SET_LOCAL, payload);
			int popStart = size();
			for (int i = carried.length - 1; i >= 0; i--) {
				op(Instruction.SET_LOCAL, carried[i]);
			}
			this.carries.add(new Carry(pushStart, pushEnd, popStart, size()));
			behind.run();
			raw(Instruction.I32_CONST, 0, Instruction.END, Instruction.DROP);
			return this;
		}

		byte[] code() {
			raw(Instruction.END);
			return this.out.toByteArray();
		}

	}

	private static byte[] storeOf(int local) {
		return new byte[] { Instruction.GET_LOCAL, (byte) local, Instruction.SET_GLOBAL, (byte) local };
	}

	private static Placement place(Asm a, int... writesElsewhere) {
		return WasmMirroredLocals.place(a.code(), a.sites, a.carries, writesElsewhere, WasmMirroredLocalsTest::storeOf);
	}

	private static BitSet locals(int... locals) {
		BitSet set = new BitSet();
		for (int local : locals) {
			set.set(local);
		}
		return set;
	}

	@Test
	void aLocalWithFewerWritesThanSitesIsStoredBehindItsWritesAndNowhereElse() {
		// 1 is written once and needed at three sites, 2 written three times, 3 written
		// nowhere in the code but three times by the caller, at two sites.
		Asm given = new Asm().set(1, 1).set(2, 2).set(2, 3).site(1, 2, 3).set(2, 4).site(1, 2, 3).site(1, 2);
		Asm placed = new Asm().set(1, 1).store(1).set(2, 2).set(2, 3).store(2, 3).set(2, 4).store(2, 3).store(2);

		Placement placement = place(given, 0, 0, 0, 3);

		assertThat(placement.writeThrough()).isEqualTo(locals(1));
		assertThat(placement.code()).isEqualTo(placed.code());
	}

	@Test
	void aWriteALoopRepeatsOrACarriedBlockMakesKeepsTheStoresAtTheSites() {
		// 1 is written in a loop, 4 inside a block that carries it: their stores stay at
		// the two sites. 3 is carried but written outside, so its write-back is no write,
		// and the store behind 5 -- the set of the block's result -- goes behind the
		// write-back, which must follow that set directly.
		Asm given = new Asm().set(3, 1).raw(Instruction.LOOP, 0x40).set(1, 1).raw(Instruction.END);
		given.region(new int[] { 3, 4 }, 5, () -> given.set(4, 2), () -> {
		}).site(1, 3, 4, 5).site(1, 3, 4, 5);
		Asm placed = new Asm().set(3, 1).store(3).raw(Instruction.LOOP, 0x40).set(1, 1).raw(Instruction.END);
		placed.region(new int[] { 3, 4 }, 5, () -> placed.set(4, 2), () -> placed.store(5)).store(1, 4).store(1, 4);

		Placement placement = place(given);

		assertThat(placement.writeThrough()).isEqualTo(locals(3, 5));
		assertThat(placement.code()).isEqualTo(placed.code());
		// The carry, moved through the maps, is still one: its push in front of the
		// block, its write-back right behind the set of the block's result.
		Carry carry = given.carries.get(0);
		Carry moved = new Carry(placement.start().applyAsInt(carry.pushStart()),
				placement.end().applyAsInt(carry.pushEnd()), placement.start().applyAsInt(carry.popStart()),
				placement.end().applyAsInt(carry.popEnd()));
		assertThat(moved).isEqualTo(placed.carries.get(0));
		byte[] entry = new byte[placement.code().length + 1];
		System.arraycopy(placement.code(), 0, entry, 1, placement.code().length);
		WasmCarriedLocals.narrow(entry, List
			.of(new Carry(moved.pushStart() + 1, moved.pushEnd() + 1, moved.popStart() + 1, moved.popEnd() + 1)));
	}

}
