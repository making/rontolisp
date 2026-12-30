package am.ik.rontolisp.codegen.wasm;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Random;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins a mirror of the arithmetic {@link WasmSchubfachRuntimeBuilder} emits against
 * {@code Double.toString} and {@code Float.toString}: the algorithm-level gate, over more
 * values than an emitted module is run on. {@code java-spec.yaml}'s
 * {@code a-double-prints-as-the-shortest-text-that-reads-back} runs the emitted one.
 */
class ShortestDecimalTest {

	private static final int UNIT = 135;

	private static final int LOG10_2 = 315653;

	private final byte[] window = new byte[WasmSchubfachRuntimeBuilder.WINDOW_BYTES];

	private final ByteBuffer memory = ByteBuffer.wrap(this.window).order(ByteOrder.LITTLE_ENDIAN);

	// _dec_scale, a pass of nine powers of ten where speed is set, one of one where not
	private long scaled(long c, int p, int k, boolean speed) {
		Arrays.fill(this.window, (byte) 0);
		int from = p >> 3;
		this.memory.putLong(from, c << (p & 7));
		while (k != 0) {
			boolean up = k < 0;
			long factor = 1;
			do {
				factor *= 10;
				k += up ? 1 : -1;
			}
			while (speed && k != 0 && factor < 1_000_000_000L);
			long carry = 0;
			if (up) {
				for (int at = from; at < UNIT + 8; at += 4) {
					carry += (this.memory.getInt(at) & 0xffffffffL) * factor;
					this.memory.putInt(at, (int) carry);
					carry >>>= 32;
				}
			}
			else {
				for (int at = from + 4; at >= UNIT - 16; at -= 4) {
					carry = carry << 32 | this.memory.getInt(at) & 0xffffffffL;
					this.memory.putInt(at, (int) (carry / factor));
					carry %= factor;
				}
			}
		}
		return this.memory.getLong(UNIT) | (this.memory.getLong(UNIT - 8) != 0 ? 1 : 0);
	}

	// _dec over the bits of a magnitude, then _dec_fmt's layout
	private String text(boolean negative, long b, int bits, int bias, boolean speed) {
		int e = (int) (b >>> bits);
		e -= e != 0 ? 1 : 0;
		int p = e + bias;
		long c = b - ((long) e << bits);
		int k = (p * LOG10_2 - 8 * UNIT * LOG10_2 - (1 << 20)) >> 20;
		long value = scaled(4 * c, p, k, speed);
		long low = scaled(4 * c - 2 + (c == 1L << bits ? 1 : 0), p, k, speed) | c & 1;
		long high = scaled(4 * c + 2, p, k, speed) - (c & 1);
		long step = 4000;
		long nearest;
		do {
			step /= 10;
			nearest = Long.divideUnsigned(value + (step >> 1) + (Long.divideUnsigned(value, step) & 1) - 1, step);
			nearest = (nearest + (Long.compareUnsigned(nearest * step, low) < 0 ? 1 : 0)) * step;
		}
		while (Long.compareUnsigned(nearest, high) > 0 || Long.compareUnsigned(value, 10 * step) < 0);
		String digits = Long.toString(nearest >>> 2);
		int exponent = k + digits.length() - 1;
		boolean scientific = exponent < -3 || exponent > 6;
		// how many digits are in front of the point
		int whole = scientific ? 1 : exponent + 1;
		digits = "0".repeat(Math.max(0, 1 - whole)) + digits;
		whole = Math.max(1, whole);
		digits = digits + "0".repeat(Math.max(0, whole + 1 - digits.length()));
		int end = digits.length();
		while (end > whole + 1 && digits.charAt(end - 1) == '0') {
			end--;
		}
		return (negative ? "-" : "") + digits.substring(0, whole) + "." + digits.substring(whole, end)
				+ (scientific ? "E" + exponent : "");
	}

	private void check(double value, boolean speed) {
		if (value - value == 0 && value != 0) {
			assertThat(text(value < 0, Double.doubleToRawLongBits(Math.abs(value)), 52, 8 * UNIT - 1074, speed))
				.isEqualTo(Double.toString(value));
		}
	}

	private void check(float value, boolean speed) {
		if (value - value == 0 && value != 0) {
			assertThat(text(value < 0, Float.floatToRawIntBits(Math.abs(value)), 23, 8 * UNIT - 149, speed))
				.isEqualTo(Float.toString(value));
		}
	}

	@Test
	void aDoublesDigitsAreTheHostsOwn() {
		// The two doubles of all whose fraction below the unit is not zero and shows in
		// neither of the eight bytes _dec_scale reads, and what is beside them.
		for (double value : new double[] { 1.3605202075612124E216, 6.80260103780606E216, 6.802601037806061E216,
				1.360520207561212E217, 1.3605202075612123E217, Double.MAX_VALUE, Double.MIN_NORMAL }) {
			check(value, true);
			check(value, false);
		}
		for (int p = -340; p <= 310; p++) {
			check(Double.parseDouble("1e" + p), (p & 7) != 0);
		}
		for (int e = 0; e < 2047; e++) {
			for (int near = -2; near <= 2; near++) {
				check(Double.longBitsToDouble(((long) e << 52) + near), true);
			}
			check(Double.longBitsToDouble((long) e << 52), false);
		}
		for (long bits = 1; bits <= 20_000; bits++) {
			check(Double.longBitsToDouble(bits), true);
		}
		Random random = new Random(20260817);
		for (int i = 0; i < 200_000; i++) {
			check(Double.longBitsToDouble(random.nextLong()), true);
			check((random.nextLong() >> 40) / 100.0, false);
			check(random.nextDouble(), false);
		}
	}

	@Test
	void aFloatsDigitsAreTheHostsOwn() {
		for (int e = 0; e < 255; e++) {
			for (int near = -100; near <= 100; near++) {
				check(Float.intBitsToFloat((e << 23) + near), (near & 1) != 0);
			}
		}
		for (int bits = 1; bits <= 20_000; bits++) {
			check(Float.intBitsToFloat(bits), true);
		}
		Random random = new Random(20260817);
		for (int i = 0; i < 500_000; i++) {
			check(Float.intBitsToFloat(random.nextInt()), true);
		}
	}

}
