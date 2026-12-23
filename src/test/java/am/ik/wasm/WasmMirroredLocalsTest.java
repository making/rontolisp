package am.ik.wasm;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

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

		byte[] code() {
			raw(Instruction.END);
			return this.out.toByteArray();
		}

	}

	private static byte[] storeOf(int local) {
		return new byte[] { Instruction.GET_LOCAL, (byte) local, Instruction.SET_GLOBAL, (byte) local };
	}

	private static Placement place(Asm a, int... writesElsewhere) {
		return WasmMirroredLocals.place(a.code(), a.sites, writesElsewhere, WasmMirroredLocalsTest::storeOf);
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
	void aWriteALoopRepeatsKeepsTheStoresAtTheSites() {
		// 1 is written in a loop, 2 behind it, 4 is needed at no site. What stands behind
		// the loop moves by the store of 3 in front of it.
		Asm given = new Asm().set(3, 1).raw(Instruction.LOOP, 0x40).set(1, 1).raw(Instruction.END);
		int behindTheLoop = given.size();
		given.set(2, 1).set(4, 1).site(1, 2, 3).site(1, 2, 3);
		Asm placed = new Asm().set(3, 1).store(3).raw(Instruction.LOOP, 0x40).set(1, 1).raw(Instruction.END);
		int moved = placed.size();
		placed.set(2, 1).store(2).set(4, 1).store(1).store(1);

		Placement placement = place(given);

		assertThat(placement.writeThrough()).isEqualTo(locals(2, 3));
		assertThat(placement.code()).isEqualTo(placed.code());
		assertThat(placement.moved().applyAsInt(behindTheLoop)).isEqualTo(moved);
	}

}
