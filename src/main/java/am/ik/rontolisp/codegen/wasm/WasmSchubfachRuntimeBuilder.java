/*
 * The decimal selection in this file is Raffaello Giulietti's Schubfach
 * (https://github.com/c4f7fcce9cb06515/Schubfach, todec/src/math), adapted. Its notice:
 *
 * Copyright 2018-2020 Raffaello Giulietti
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 *
 * Notice: THIRD-PARTY-NOTICES.txt, "Schubfach".
 */
package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;

import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;
import org.jspecify.annotations.Nullable;

/**
 * Emits the shortest-decimal runtime shared by the two WASM backends: the digits
 * {@code Double.toString} and {@code Float.toString} print ({@code _dec}, over
 * {@code _dec_scale}) and the text of them ({@code _dec_fmt}).
 *
 * <p>
 * The selection is Schubfach's (Giulietti, "The Schubfach way to render doubles"; its
 * notice is at the top of this file, {@code .kb/java-frontend-provenance.md}). Two digit
 * printers share the formatter: the table of powers of ten in {@link SchubfachTables}
 * ({@code _schub_umulhi}/{@code _schub_g}/{@code _schub_rop}, the default speed level)
 * and the exact products made in a 272-byte window of linear memory ({@code _dec_scale}
 * and {@code _dec}, the size levels). {@code SchubfachTablesTest} and
 * {@code ShortestDecimalTest} mirror the two selections and hold them against
 * {@code Double.toString} and {@code Float.toString}.
 */
final class WasmSchubfachRuntimeBuilder {

	private WasmSchubfachRuntimeBuilder() {
	}

	/** The bytes of linear memory {@code _dec_scale} works in. */
	static final int WINDOW_BYTES = 272;

	/** The byte of the window the ones begin at: a subnormal's last place is in front. */
	private static final int UNIT = 135;

	/** The bit of the window the last place of the smallest double is, and float. */
	private static final int DOUBLE_BIAS = 8 * UNIT - 1074, SINGLE_BIAS = 8 * UNIT - 149;

	private static final int DOUBLE_BITS = 52, SINGLE_BITS = 23;

	/** log10(2) in 2^-20, near enough for the floor of every exponent's product. */
	private static final int LOG10_2 = 315653;

	/**
	 * {@code _dec_scale (c i64, p i32, k i32) -> i64}:
	 * {@code c * 2^(p - 8 * UNIT) / 10^k} without its fraction, the last bit set where
	 * there is one. A negative k multiplies, exactly, from the lowest byte that is not
	 * zero up; a positive one divides from the top down to sixteen bytes of fraction.
	 * Eight of them say whether there is a fraction for every double and float but three,
	 * whose digits are the same without.
	 * @param window the address of {@link #WINDOW_BYTES} bytes nothing else uses while
	 * this runs
	 * @param bulk whether the module may hold {@code memory.fill}
	 * @param speed whether a pass takes nine powers of ten, not one
	 * @return the function body
	 */
	static byte[] buildScaleBody(int window, boolean bulk, boolean speed) {
		int c = 0, p = 1, k = 2, from = 3, at = 4, carry = 5, factor = 6;
		Asm a = new Asm();
		a.locals(new int[] { 2, Type.I32.code() }, new int[] { speed ? 2 : 1, Type.I64.code() });
		if (bulk) {
			a.i32(window).i32(0).i32(WINDOW_BYTES).op(Instruction.MISC_PREFIX);
			a.w.writeUnsignedLeb128(Instruction.MEMORY_FILL);
			a.w.write(0);
		}
		else {
			a.i32(WINDOW_BYTES).set(at);
			a.loopVoid();
			a.get(at).i32(Long.BYTES).op(Instruction.I32_SUB).tee(at).i64(0).store64(window);
			a.get(at).brIf(0);
			a.end();
		}
		a.get(p).i32(3).op(Instruction.I32_SHR_U).i32(window).op(Instruction.I32_ADD).tee(from);
		a.get(c).get(p).i32(7).op(Instruction.I32_AND).op(Instruction.I64_EXTEND_U_I32).op(Instruction.I64_SHL);
		a.store64(0);
		a.loopVoid();
		a.get(k).ifVoid();
		a.get(k).i32(0).op(Instruction.I32_LT_S);
		if (speed) {
			// the factor, ten to the power k loses, over the direction k had
			a.i64(1).set(factor);
			a.loopVoid();
			a.get(factor).i64(10).op(Instruction.I64_MUL).set(factor);
			a.get(k).get(k).i32(31).op(Instruction.I32_SHR_S).i32(1).op(Instruction.I32_OR);
			a.op(Instruction.I32_SUB).tee(k).i32(0);
			a.get(factor).i64(1_000_000_000).op(Instruction.I64_LT_U).op(Instruction.SELECT).brIf(0);
			a.end();
		}
		Runnable ten = () -> {
			if (speed) {
				a.get(factor);
			}
			else {
				a.i64(10);
			}
		};
		a.ifVoid();
		a.get(from).set(at);
		a.loopVoid();
		a.get(at).get(at).load32();
		ten.run();
		a.op(Instruction.I64_MUL).get(carry).op(Instruction.I64_ADD).tee(carry).store32();
		a.get(carry).i64(32).op(Instruction.I64_SHR_U).set(carry);
		a.get(at).i32(Integer.BYTES).op(Instruction.I32_ADD).tee(at);
		a.i32(window + UNIT + Long.BYTES).op(Instruction.I32_LT_U).brIf(0);
		a.end();
		if (!speed) {
			a.get(k).i32(1).op(Instruction.I32_ADD).set(k);
		}
		a.elseOp();
		a.i64(0).set(carry);
		a.get(from).i32(Long.BYTES).op(Instruction.I32_ADD).set(at);
		a.loopVoid();
		a.get(at).i32(Integer.BYTES).op(Instruction.I32_SUB).tee(at);
		a.get(at).load32().get(carry).i64(32).op(Instruction.I64_SHL).op(Instruction.I64_OR).tee(carry);
		ten.run();
		a.op(Instruction.I64_DIV_U).store32();
		a.get(carry);
		ten.run();
		a.op(Instruction.I64_REM_U).set(carry);
		a.get(at).i32(window + UNIT - 2 * Long.BYTES).op(Instruction.I32_GT_U).brIf(0);
		a.end();
		if (!speed) {
			a.get(k).i32(1).op(Instruction.I32_SUB).set(k);
		}
		a.end();
		a.br(1);
		a.end();
		a.end();
		a.i32(window + UNIT).load64();
		a.i32(window + UNIT - Long.BYTES).load64().op(Instruction.I64_EQZ).op(Instruction.I32_EQZ);
		a.op(Instruction.I64_EXTEND_U_I32).op(Instruction.I64_OR);
		a.end();
		return a.finish();
	}

	/**
	 * {@code _dec (b i64, bits i64, bias i32) -> (i64 digits, i32 k)}: the shortest
	 * decimal {@code digits * 10^k} of the finite value whose magnitude's representation
	 * is b, trailing zeros not taken off; zero is {@code (0, 0)}, and what is no number
	 * has the digits of the next power of two.
	 * @param scaleIdx the {@code _dec_scale} function index
	 * @return the function body
	 */
	static byte[] buildDecBody(int scaleIdx) {
		int b = 0, bits = 1, bias = 2, e = 3, p = 4, k = 5, c = 6, odd = 7, four = 8, value = 9, low = 10, high = 11,
				step = 12, nearest = 13;
		Asm a = new Asm();
		a.locals(new int[] { 3, Type.I32.code() }, new int[] { 8, Type.I64.code() });
		a.get(b).op(Instruction.I64_EQZ).ifVoid();
		a.i64(0).i32(0).op(Instruction.RETURN);
		a.end();
		// e = the exponent's field, a subnormal's that of the smallest normal; p = the
		// window's bit of the last place; c = the significand
		a.get(b).get(bits).op(Instruction.I64_SHR_U).op(Instruction.I32_WRAP_I64).tee(e);
		a.get(e).i32(0).op(Instruction.I32_NE).op(Instruction.I32_SUB).tee(e);
		a.get(bias).op(Instruction.I32_ADD).set(p);
		a.get(b)
			.get(e)
			.op(Instruction.I64_EXTEND_U_I32)
			.get(bits)
			.op(Instruction.I64_SHL)
			.op(Instruction.I64_SUB)
			.tee(c);
		a.i64(2).op(Instruction.I64_SHL).set(four);
		// k = floor(log10(the last place)) - 1
		a.get(p).i32(LOG10_2).op(Instruction.I32_MUL);
		a.i32(-8 * UNIT * LOG10_2 - (1 << 20)).op(Instruction.I32_ADD);
		a.i32(20).op(Instruction.I32_SHR_S).set(k);
		a.get(four).get(p).get(k).call(scaleIdx).set(value);
		// The interval's ends, a half of the last place away -- below a power of two a
		// quarter -- and inside it where c is even.
		a.get(four).i64(2).op(Instruction.I64_SUB);
		a.get(c).i64(1).get(bits).op(Instruction.I64_SHL).op(Instruction.I64_EQ);
		a.op(Instruction.I64_EXTEND_U_I32).op(Instruction.I64_ADD);
		a.get(p).get(k).call(scaleIdx);
		a.get(c).i64(1).op(Instruction.I64_AND).tee(odd).op(Instruction.I64_OR).set(low);
		a.get(four).i64(2).op(Instruction.I64_ADD).get(p).get(k).call(scaleIdx);
		a.get(odd).op(Instruction.I64_SUB).set(high);
		// The multiple of a hundred units nearest to the value, a tie's the even one, or
		// the one above where that is below the interval; of ten and of one where that is
		// not in it or has a single digit.
		a.i64(4000).set(step);
		a.loopVoid();
		a.get(value).get(step).i64(10).op(Instruction.I64_DIV_U).tee(step);
		a.i64(1).op(Instruction.I64_SHR_U).op(Instruction.I64_ADD);
		a.get(value).get(step).op(Instruction.I64_DIV_U).i64(1).op(Instruction.I64_AND).op(Instruction.I64_ADD);
		a.i64(1).op(Instruction.I64_SUB).get(step).op(Instruction.I64_DIV_U).tee(nearest);
		a.get(nearest).get(step).op(Instruction.I64_MUL).get(low).op(Instruction.I64_LT_U);
		a.op(Instruction.I64_EXTEND_U_I32).op(Instruction.I64_ADD).get(step).op(Instruction.I64_MUL).tee(nearest);
		a.get(high).op(Instruction.I64_GT_U);
		a.get(value).get(step).i64(10).op(Instruction.I64_MUL).op(Instruction.I64_LT_U);
		a.op(Instruction.I32_OR).brIf(0);
		a.end();
		a.get(nearest).i64(2).op(Instruction.I64_SHR_U).get(k);
		a.end();
		return a.finish();
	}

	/**
	 * {@code _f64_dec (v f64) -> (i64 digits, i32 k)}: {@code _dec} of a double's
	 * magnitude.
	 * @param decIdx the {@code _dec} function index
	 * @return the function body
	 */
	static byte[] buildF64DecBody(int decIdx) {
		Asm a = new Asm();
		a.locals();
		a.get(0);
		emitF64Dec(a, decIdx);
		a.end();
		return a.finish();
	}

	/** The digits and exponent of the double pushed. */
	private static void emitF64Dec(Asm a, int decIdx) {
		a.op(Instruction.F64_ABS).op(Instruction.I64_REINTERPRET_F64).i64(DOUBLE_BITS).i32(DOUBLE_BIAS).call(decIdx);
	}

	/**
	 * {@code _f32_dec (v f32) -> (i64 digits, i32 k)}: {@code _dec} of a float's
	 * magnitude.
	 * @param decIdx the {@code _dec} function index
	 * @return the function body
	 */
	static byte[] buildF32DecBody(int decIdx) {
		Asm a = new Asm();
		a.locals();
		a.get(0).op(Instruction.F32_ABS).op(Instruction.I32_REINTERPRET_F32).op(Instruction.I64_EXTEND_U_I32);
		a.i64(SINGLE_BITS).i32(SINGLE_BIAS).call(decIdx);
		a.end();
		return a.finish();
	}

	/**
	 * {@code _dec_fmt (v f64, digits i64, k i32, letter i32[, end i32]) -> i32}: the text
	 * {@code Double.toString} gives v, whose digits are {@code digits * 10^k}, written
	 * from its last character to its first, the letter in front of an exponent. Returns
	 * the address of the first; at most 24 bytes in front of the end are written.
	 * @param end the address behind the text, or null where the caller passes it
	 * @return the function body
	 */
	static byte[] buildDecFmtBody(@Nullable Integer end) {
		int v = 0, digits = 1, k = 2, letter = 3;
		int pos = 4, e = 5, sign = 6, n = 7, kept = 8, rest = 9;
		Asm a = new Asm();
		// the end the caller passes is the first of the i32 locals here
		a.locals(new int[] { end == null ? 4 : 5, Type.I32.code() }, new int[] { 1, Type.I64.code() });
		a.get(v).get(v).op(Instruction.F64_NE).ifVoid();
		emitEnd(a, end, pos, 4);
		a.i32((int) characters(" NaN")).store32i();
		emitEnd(a, end, pos, 3);
		a.op(Instruction.RETURN);
		a.end();
		a.get(v).get(v).op(Instruction.F64_SUB).get(v).get(v).op(Instruction.F64_SUB).op(Instruction.F64_NE).ifVoid();
		emitEnd(a, end, pos, 8);
		a.tee(pos).i64(characters("Infinity")).store64(0);
		a.elseOp();
		if (end != null) {
			a.i32(end).set(pos);
		}
		// e = the exponent of the first digit
		a.get(k).i32(1).op(Instruction.I32_SUB).set(e);
		a.get(digits).set(rest);
		a.loopVoid();
		a.get(e).i32(1).op(Instruction.I32_ADD).set(e);
		a.get(rest).i64(10).op(Instruction.I64_DIV_U).tee(rest).op(Instruction.I64_EQZ).op(Instruction.I32_EQZ).brIf(0);
		a.end();
		// outside 10^-3 .. 10^7 the exponent is written, and the point is behind the
		// first digit
		a.get(e).i32(3).op(Instruction.I32_ADD).i32(9).op(Instruction.I32_GT_U).ifVoid();
		a.get(e).get(e).i32(31).op(Instruction.I32_SHR_S).tee(sign).op(Instruction.I32_XOR);
		a.get(sign).op(Instruction.I32_SUB).set(n);
		a.loopVoid();
		put(a, pos, () -> a.get(n).i32(10).op(Instruction.I32_REM_U).i32('0').op(Instruction.I32_ADD));
		a.get(n).i32(10).op(Instruction.I32_DIV_U).tee(n).brIf(0);
		a.end();
		a.get(sign).ifVoid();
		put(a, pos, () -> a.i32('-'));
		a.end();
		put(a, pos, () -> a.get(letter));
		a.get(k).get(e).op(Instruction.I32_SUB).set(k);
		a.end();
		// one digit behind the point at least
		a.loopVoid();
		a.get(k).i32(0).op(Instruction.I32_GE_S).ifVoid();
		a.get(digits).i64(10).op(Instruction.I64_MUL).set(digits);
		a.get(k).i32(1).op(Instruction.I32_SUB).set(k);
		a.br(1);
		a.end();
		a.end();
		// the digits, without the zeros at the end past that one
		a.loopVoid();
		a.get(digits).i64(10).op(Instruction.I64_REM_U).op(Instruction.I32_WRAP_I64).tee(n);
		a.get(kept).op(Instruction.I32_OR).get(k).i32(-1).op(Instruction.I32_GE_S).op(Instruction.I32_OR).tee(kept);
		a.ifVoid();
		put(a, pos, () -> a.get(n).i32('0').op(Instruction.I32_ADD));
		a.end();
		a.get(digits).i64(10).op(Instruction.I64_DIV_U).set(digits);
		a.get(k).i32(1).op(Instruction.I32_ADD).tee(k).op(Instruction.I32_EQZ).ifVoid();
		put(a, pos, () -> a.i32('.'));
		a.end();
		a.get(k).i32(1).op(Instruction.I32_LT_S);
		a.get(digits).op(Instruction.I64_EQZ).op(Instruction.I32_EQZ).op(Instruction.I32_OR).brIf(0);
		a.end();
		a.end();
		// the sign bit's, so a zero below zero has one
		a.get(v).op(Instruction.I64_REINTERPRET_F64).i64(0).op(Instruction.I64_LT_S).ifVoid();
		put(a, pos, () -> a.i32('-'));
		a.end();
		a.get(pos);
		a.end();
		return a.finish();
	}

	// Pushes the address a count of bytes in front of the end.
	private static void emitEnd(Asm a, @Nullable Integer end, int param, int before) {
		if (end != null) {
			a.i32(end - before);
		}
		else {
			a.get(param).i32(before).op(Instruction.I32_SUB);
		}
	}

	// mem[--pos] = the character pushed
	private static void put(Asm a, int pos, Runnable character) {
		a.get(pos).i32(1).op(Instruction.I32_SUB).tee(pos);
		character.run();
		a.store8();
	}

	/**
	 * Up to eight characters as the integer a store writes them with.
	 * @param text the characters, ASCII
	 * @return the integer
	 */
	static long characters(String text) {
		long bytes = 0;
		for (int i = text.length() - 1; i >= 0; i--) {
			bytes = bytes << Byte.SIZE | text.charAt(i);
		}
		return bytes;
	}

	/**
	 * The GC backend's writer of a double or a float ({@code (f64) -> ()} or
	 * {@code (f32) -> ()}): its text with a small {@code e}, through {@code _write_str},
	 * so the capture of a string works.
	 * @param single whether the parameter is a float
	 * @param decIdx the {@code _f64_dec} or {@code _f32_dec} function index
	 * @param decFmtIdx the {@code _dec_fmt} function index
	 * @param writeStrIdx the {@code _write_str} function index
	 * @param end the address behind the text
	 * @return the function body
	 */
	static byte[] buildPrintBody(boolean single, int decIdx, int decFmtIdx, int writeStrIdx, int end) {
		Asm a = new Asm();
		a.locals(new int[] { 1, Type.I32.code() });
		emitText(a, single, decIdx, decFmtIdx, 'e');
		a.tee(1).i32(end).get(1).op(Instruction.I32_SUB).call(writeStrIdx);
		a.end();
		return a.finish();
	}

	/**
	 * The GC backend's string of a double or a float ({@code (f64) -> eqref} or
	 * {@code (f32) -> eqref}), as Java spells it.
	 * @param single whether the parameter is a float
	 * @param decIdx the {@code _f64_dec} or {@code _f32_dec} function index
	 * @param decFmtIdx the {@code _dec_fmt} function index
	 * @param strFreshIdx the {@code _str_fresh} function index
	 * @param end the address behind the text
	 * @return the function body
	 */
	static byte[] buildTextBody(boolean single, int decIdx, int decFmtIdx, int strFreshIdx, int end) {
		Asm a = new Asm();
		a.locals(new int[] { 1, Type.I32.code() });
		// between the two quotes a compiled string has
		a.i32(end).i32('"').store8();
		emitText(a, single, decIdx, decFmtIdx, 'E');
		a.i32(1).op(Instruction.I32_SUB).tee(1).i32('"').store8();
		a.get(1).i32(end + 1).get(1).op(Instruction.I32_SUB).call(strFreshIdx);
		a.end();
		return a.finish();
	}

	// Pushes the address of the text of the parameter.
	private static void emitText(Asm a, boolean single, int decIdx, int decFmtIdx, char letter) {
		a.get(0);
		if (single) {
			a.op(Instruction.F64_PROMOTE_F32);
		}
		a.get(0).call(decIdx).i32(letter).call(decFmtIdx);
	}

	/**
	 * {@code --no-gc}'s {@code __ftoa (v f64, letter i32) -> i32}: the text of a double
	 * as a fresh {@code [length][bytes]} block.
	 * @param decIdx the {@code _dec} function index
	 * @param decFmtIdx the {@code _dec_fmt} function index, which takes the end
	 * @param allocIdx the allocator's function index
	 * @return the function body
	 */
	static byte[] buildFtoaBody(int decIdx, int decFmtIdx, int allocIdx) {
		Asm a = new Asm();
		int end = 2, start = 3;
		a.locals(new int[] { 2, Type.I32.code() });
		a.get(0).get(0);
		emitF64Dec(a, decIdx);
		// the length, the longest text's 24 bytes and some to spare
		a.get(1).i32(32).call(allocIdx).i32(32).op(Instruction.I32_ADD).tee(end).call(decFmtIdx);
		a.i32(4).op(Instruction.I32_SUB).tee(start);
		a.get(end).get(start).op(Instruction.I32_SUB).i32(4).op(Instruction.I32_SUB).store32i();
		a.get(start);
		a.end();
		return a.finish();
	}

	/**
	 * {@code --no-gc}'s {@code __ftoa (v f64, letter i32) -> i32} over the table
	 * printer's {@code _f64_dec (v f64) -> (i64 digits, i32 k)}.
	 * @param decIdx the {@code _f64_dec} function index
	 * @param decFmtIdx the {@code _dec_fmt} function index, which takes the end
	 * @param allocIdx the allocator's function index
	 * @return the function body
	 */
	static byte[] buildTableFtoaBody(int decIdx, int decFmtIdx, int allocIdx) {
		Asm a = new Asm();
		int end = 2, start = 3;
		a.locals(new int[] { 2, Type.I32.code() });
		a.get(0);
		a.get(0).call(decIdx);
		// the length, the longest text's 24 bytes and some to spare
		a.get(1).i32(32).call(allocIdx).i32(32).op(Instruction.I32_ADD).tee(end).call(decFmtIdx);
		a.i32(4).op(Instruction.I32_SUB).tee(start);
		a.get(end).get(start).op(Instruction.I32_SUB).i32(4).op(Instruction.I32_SUB).store32i();
		a.get(start);
		a.end();
		return a.finish();
	}

	private static final long MASK_32 = 0xFFFFFFFFL;

	private static final long MASK_63 = (1L << 63) - 1;

	/**
	 * {@code _schub_umulhi (a i64, b i64) -> i64}: the high 64 bits of the unsigned
	 * 128-bit product, via 32-bit halves.
	 * @return the function body
	 */
	static byte[] buildSchubUmulhiBody() {
		Asm a = new Asm();
		a.locals(new int[] { 6, Type.I64.code() });
		// 2=aL 3=aH 4=bL 5=bH 6=t/w2 7=w1/t2/k
		a.get(0).i64(MASK_32).op(Instruction.I64_AND).set(2);
		a.get(0).i64(32).op(Instruction.I64_SHR_U).set(3);
		a.get(1).i64(MASK_32).op(Instruction.I64_AND).set(4);
		a.get(1).i64(32).op(Instruction.I64_SHR_U).set(5);
		// t = (aL*bL) >>> 32
		a.get(2).get(4).op(Instruction.I64_MUL).i64(32).op(Instruction.I64_SHR_U).set(6);
		// t1 = aH*bL + t
		a.get(3).get(4).op(Instruction.I64_MUL).get(6).op(Instruction.I64_ADD).set(6);
		// w1 = t1 & M32 ; w2 = t1 >>> 32
		a.get(6).i64(MASK_32).op(Instruction.I64_AND).set(7);
		a.get(6).i64(32).op(Instruction.I64_SHR_U).set(6);
		// t2 = aL*bH + w1 ; k = t2 >>> 32
		a.get(2).get(5).op(Instruction.I64_MUL).get(7).op(Instruction.I64_ADD).set(7);
		a.get(7).i64(32).op(Instruction.I64_SHR_U).set(7);
		// aH*bH + w2 + k
		a.get(3).get(5).op(Instruction.I64_MUL).get(6).op(Instruction.I64_ADD).get(7).op(Instruction.I64_ADD);
		a.end();
		return a.finish();
	}

	/**
	 * {@code _schub_rop (g1 i64, g0 i64, cp i64) -> i64}: the rounded odd product of the
	 * 126-bit g and cp (the r_o' of the Schubfach paper).
	 * @param umulhiIdx the {@code _schub_umulhi} function index
	 * @return the function body
	 */
	static byte[] buildSchubRopBody(int umulhiIdx) {
		Asm a = new Asm();
		a.locals(new int[] { 2, Type.I64.code() });
		// 3=z 4=y1
		a.get(1).get(2).call(umulhiIdx).set(3); // x1
		a.get(0).get(2).call(umulhiIdx).set(4); // y1
		// z = ((g1*cp) >>> 1) + x1
		a.get(0).get(2).op(Instruction.I64_MUL).i64(1).op(Instruction.I64_SHR_U).get(3).op(Instruction.I64_ADD).set(3);
		// (y1 + (z >>> 63)) | (((z & M63) + M63) >>> 63)
		a.get(4).get(3).i64(63).op(Instruction.I64_SHR_U).op(Instruction.I64_ADD);
		a.get(3)
			.i64(MASK_63)
			.op(Instruction.I64_AND)
			.i64(MASK_63)
			.op(Instruction.I64_ADD)
			.i64(63)
			.op(Instruction.I64_SHR_U);
		a.op(Instruction.I64_OR);
		a.end();
		return a.finish();
	}

	/**
	 * {@code _schub_g (k i32) -> (i64 g1, i64 g0)}: the 126-bit power-of-ten
	 * approximation, recomposed from the sparse table (see {@link SchubfachTables}).
	 * @param umulhiIdx the {@code _schub_umulhi} function index
	 * @param blobBase the linear-memory address of the {@link SchubfachTables#blob()}
	 * @return the function body
	 */
	static byte[] buildSchubGBody(int umulhiIdx, int blobBase) {
		int sparseBase = blobBase + SchubfachTables.SPARSE_OFF;
		int corrBase = blobBase + SchubfachTables.CORR_OFF;
		Asm a = new Asm();
		a.locals(new int[] { 3, Type.I32.code() }, new int[] { 10, Type.I64.code() });
		// i32: 1=idx 2=m/j 3=addr ; i64: 4=gsLo 5=gsHi 6=p5 7=lo 8=mid 9=hi 10=t/shift
		// 11=gLo 12=gHi 13=d
		// a constant of a body that no string's address can be: subtracted, below zero
		a.get(0).i32(SchubfachTables.K_MIN).op(Instruction.I32_SUB).set(1);
		a.get(1)
			.i32(SchubfachTables.PERIOD - 1)
			.op(Instruction.I32_ADD)
			.i32(SchubfachTables.PERIOD)
			.op(Instruction.I32_DIV_U)
			.set(2); // m
		a.get(2).i32(16).op(Instruction.I32_MUL).i32(sparseBase).op(Instruction.I32_ADD).set(3);
		a.get(3).load64(0).set(4);
		a.get(3).load64(8).set(5);
		// j = m*PERIOD - idx
		a.get(2).i32(SchubfachTables.PERIOD).op(Instruction.I32_MUL).get(1).op(Instruction.I32_SUB).set(2);
		// p5 = 5^j, multiplied up: a table of the 28 is 224 bytes
		a.i64(1).set(6);
		a.blockVoid();
		a.loopVoid();
		a.get(2).op(Instruction.I32_EQZ).brIf(1);
		a.get(6).i64(5).op(Instruction.I64_MUL).set(6);
		a.get(2).i32(1).op(Instruction.I32_SUB).set(2);
		a.br(0);
		a.end();
		a.end();
		// lo = gsLo * p5 ; mid0 = umulhi(gsLo, p5) ; t = gsHi * p5 ; hi = umulhi(gsHi,
		// p5)
		a.get(4).get(6).op(Instruction.I64_MUL).set(7);
		a.get(4).get(6).call(umulhiIdx).set(8);
		a.get(5).get(6).op(Instruction.I64_MUL).set(10);
		a.get(5).get(6).call(umulhiIdx).set(9);
		// mid = mid0 + t, carry into hi
		a.get(8).get(10).op(Instruction.I64_ADD).set(11); // newMid in 11
		a.get(11).get(8).op(Instruction.I64_LT_U).ifVoid();
		a.get(9).i64(1).op(Instruction.I64_ADD).set(9);
		a.end();
		a.get(11).set(8);
		// shift = (hi == 0 ? 2 - clz(mid) : 66 - clz(hi))
		a.get(9).op(Instruction.I64_EQZ).ifI64();
		a.i64(2).get(8).op(Instruction.I64_CLZ).op(Instruction.I64_SUB);
		a.elseOp();
		a.i64(66).get(9).op(Instruction.I64_CLZ).op(Instruction.I64_SUB);
		a.end();
		a.set(10);
		a.get(10).op(Instruction.I64_EQZ).ifVoid();
		a.get(7).set(11);
		a.get(8).set(12);
		a.elseOp();
		// gLo = (lo >>> shift) | (mid << (64 - shift))
		a.get(7).get(10).op(Instruction.I64_SHR_U);
		a.get(8).i64(64).get(10).op(Instruction.I64_SUB).op(Instruction.I64_SHL);
		a.op(Instruction.I64_OR).set(11);
		// gHi = (mid >>> shift) | (hi << (64 - shift))
		a.get(8).get(10).op(Instruction.I64_SHR_U);
		a.get(9).i64(64).get(10).op(Instruction.I64_SUB).op(Instruction.I64_SHL);
		a.op(Instruction.I64_OR).set(12);
		a.end();
		// d = ((corr byte >> ((idx & 3) * 2)) & 3) - 1, sign-extended to i64
		a.get(1).i32(2).op(Instruction.I32_SHR_U).i32(corrBase).op(Instruction.I32_ADD).load8u();
		a.get(1).i32(3).op(Instruction.I32_AND).i32(1).op(Instruction.I32_SHL).op(Instruction.I32_SHR_U);
		a.i32(3).op(Instruction.I32_AND).i32(1).op(Instruction.I32_SUB).op(Instruction.I64_EXTEND_S_I32).set(13);
		// newLo = gLo + d (in 10)
		a.get(11).get(13).op(Instruction.I64_ADD).set(10);
		// if d == 1 && newLo == 0: gHi++
		a.get(13).i64(1).op(Instruction.I64_EQ).get(10).op(Instruction.I64_EQZ).op(Instruction.I32_AND).ifVoid();
		a.get(12).i64(1).op(Instruction.I64_ADD).set(12);
		a.end();
		// if d == -1 && gLo == 0: gHi--
		a.get(13).i64(-1).op(Instruction.I64_EQ).get(11).op(Instruction.I64_EQZ).op(Instruction.I32_AND).ifVoid();
		a.get(12).i64(1).op(Instruction.I64_SUB).set(12);
		a.end();
		a.get(10).set(11);
		// g1 = (gHi << 1) | (gLo >>> 63) ; g0 = gLo & MASK63
		a.get(12).i64(1).op(Instruction.I64_SHL).get(11).i64(63).op(Instruction.I64_SHR_U).op(Instruction.I64_OR);
		a.get(11).i64(MASK_63).op(Instruction.I64_AND);
		a.end();
		return a.finish();
	}

	/**
	 * {@code _f64_dec (v f64) -> (i64 digits, i32 k)}: the shortest decimal of a double's
	 * magnitude, trailing zeros stripped; zero, NaN and the infinities are
	 * {@code (0, 0)}.
	 * @param schubGIdx the {@code _schub_g} function index
	 * @param ropIdx the {@code _schub_rop} function index
	 * @return the function body
	 */
	static byte[] buildTableF64DecBody(int schubGIdx, int ropIdx) {
		Asm a = new Asm();
		a.locals(new int[] { 13, Type.I64.code() }, new int[] { 7, Type.I32.code() });
		// i64: 1=t 2=c 3=f 4=cb 5=cbl 6=g1 7=g0 8=vb 9=vbl 10=vbr 11=s 12=tt 13=tmp
		// i32: 14=bq 15=q 16=kk 17=h 18=out 19=dk 20=mq/scratch
		a.blockVoid(); // $strip
		a.get(0).op(Instruction.F64_ABS).op(Instruction.I64_REINTERPRET_F64).set(13);
		// zero, NaN and the infinities carry no digits of their own
		a.get(13).op(Instruction.I64_EQZ).ifVoid();
		a.i64(0).i32(0).op(Instruction.RETURN);
		a.end();
		a.get(13).i64(0x7FF0000000000000L).op(Instruction.I64_GE_U).ifVoid();
		a.i64(0).i32(0).op(Instruction.RETURN);
		a.end();
		a.get(13).i64((1L << 52) - 1).op(Instruction.I64_AND).set(1);
		a.get(13).i64(52).op(Instruction.I64_SHR_U).op(Instruction.I32_WRAP_I64).set(14);
		a.get(14).ifVoid();
		{
			// normal: q = bq - 1075, mq = -q, c = 2^52 | t
			a.get(14).i32(-1075).op(Instruction.I32_ADD).set(15);
			a.i32(0).get(15).op(Instruction.I32_SUB).set(20);
			a.i64(1L << 52).get(1).op(Instruction.I64_OR).set(2);
			a.get(20)
				.i32(0)
				.op(Instruction.I32_GT_S)
				.get(20)
				.i32(53)
				.op(Instruction.I32_LT_S)
				.op(Instruction.I32_AND)
				.ifVoid();
			{
				a.get(2).get(20).op(Instruction.I64_EXTEND_U_I32).op(Instruction.I64_SHR_U).set(3);
				a.get(3)
					.get(20)
					.op(Instruction.I64_EXTEND_U_I32)
					.op(Instruction.I64_SHL)
					.get(2)
					.op(Instruction.I64_EQ)
					.ifVoid();
				// small integer: f = c >> mq, kk = 0 (locals are zero-initialized)
				a.br(3); // -> $strip
				a.end();
			}
			a.end();
		}
		a.elseOp();
		{
			// subnormal: q = -1074; c = t (or 10t when t < C_TINY)
			a.i32(-1074).set(15);
			a.get(1).i64(3).op(Instruction.I64_LT_U).ifVoid();
			a.get(1).i64(10).op(Instruction.I64_MUL).set(2);
			a.i32(-1).set(19);
			a.elseOp();
			a.get(1).set(2);
			a.end();
		}
		a.end();
		emitToDecimalTail(a, schubGIdx, ropIdx, 1L << 52, -1074, 2, false);
		a.end(); // $strip
		emitStripAndReturn(a);
		return a.finish();
	}

	/**
	 * {@code _f32_dec (v f32) -> (i64 digits, i32 k)}: the single-float width; the same g
	 * table with {@code g = g1(k) + 1} and a 64-bit rounded odd product; zero, NaN and
	 * the infinities are {@code (0, 0)}.
	 * @param schubGIdx the {@code _schub_g} function index
	 * @param umulhiIdx the {@code _schub_umulhi} function index
	 * @return the function body
	 */
	static byte[] buildTableF32DecBody(int schubGIdx, int umulhiIdx) {
		Asm a = new Asm();
		a.locals(new int[] { 13, Type.I64.code() }, new int[] { 7, Type.I32.code() });
		// same slot roles as _f64_dec
		a.blockVoid(); // $strip
		a.get(0).op(Instruction.F32_ABS).op(Instruction.I32_REINTERPRET_F32).set(20); // bits
																						// (i32)
																						// in
																						// 20
		// zero, NaN and the infinities carry no digits of their own
		a.get(20).op(Instruction.I32_EQZ).ifVoid();
		a.i64(0).i32(0).op(Instruction.RETURN);
		a.end();
		a.get(20).i32(0x7F800000).op(Instruction.I32_GE_U).ifVoid();
		a.i64(0).i32(0).op(Instruction.RETURN);
		a.end();
		a.get(20).i32((1 << 23) - 1).op(Instruction.I32_AND).op(Instruction.I64_EXTEND_U_I32).set(1);
		a.get(20).i32(23).op(Instruction.I32_SHR_U).set(14);
		a.get(14).ifVoid();
		{
			a.get(14).i32(-150).op(Instruction.I32_ADD).set(15);
			a.i32(0).get(15).op(Instruction.I32_SUB).set(20);
			a.i64(1 << 23).get(1).op(Instruction.I64_OR).set(2);
			a.get(20)
				.i32(0)
				.op(Instruction.I32_GT_S)
				.get(20)
				.i32(24)
				.op(Instruction.I32_LT_S)
				.op(Instruction.I32_AND)
				.ifVoid();
			{
				a.get(2).get(20).op(Instruction.I64_EXTEND_U_I32).op(Instruction.I64_SHR_U).set(3);
				a.get(3)
					.get(20)
					.op(Instruction.I64_EXTEND_U_I32)
					.op(Instruction.I64_SHL)
					.get(2)
					.op(Instruction.I64_EQ)
					.ifVoid();
				a.br(3);
				a.end();
			}
			a.end();
		}
		a.elseOp();
		{
			a.i32(-149).set(15);
			a.get(1).i64(8).op(Instruction.I64_LT_U).ifVoid();
			a.get(1).i64(10).op(Instruction.I64_MUL).set(2);
			a.i32(-1).set(19);
			a.elseOp();
			a.get(1).set(2);
			a.end();
		}
		a.end();
		emitToDecimalTail(a, schubGIdx, umulhiIdx, 1 << 23, -149, 33, true);
		a.end(); // $strip
		emitStripAndReturn(a);
		return a.finish();
	}

	// The shared toDecimal tail: from locals c(2), q(15), dk(19) computes f(3), kk(16).
	// Falls through to the caller's $strip end after setting f and kk; the sp10 and
	// uin/win exits br out of the enclosing $strip block (depth accounting below
	// assumes this code is emitted directly inside that block).
	private static void emitToDecimalTail(Asm a, int schubGIdx, int mulIdx, long cMin, int qMin, int hOffset,
			boolean single) {
		// out = c & 1
		a.get(2).i64(1).op(Instruction.I64_AND).op(Instruction.I32_WRAP_I64).set(18);
		// cb = c << 2
		a.get(2).i64(2).op(Instruction.I64_SHL).set(4);
		// regular spacing?
		a.get(2)
			.i64(cMin)
			.op(Instruction.I64_NE)
			.get(15)
			.i32(qMin)
			.op(Instruction.I32_EQ)
			.op(Instruction.I32_OR)
			.ifVoid();
		a.get(4).i64(2).op(Instruction.I64_SUB).set(5);
		// kk = flog10pow2(q)
		a.get(15)
			.op(Instruction.I64_EXTEND_S_I32)
			.i64(661_971_961_083L)
			.op(Instruction.I64_MUL)
			.i64(41)
			.op(Instruction.I64_SHR_S)
			.op(Instruction.I32_WRAP_I64)
			.set(16);
		a.elseOp();
		a.get(4).i64(1).op(Instruction.I64_SUB).set(5);
		// kk = flog10threeQuartersPow2(q)
		a.get(15)
			.op(Instruction.I64_EXTEND_S_I32)
			.i64(661_971_961_083L)
			.op(Instruction.I64_MUL)
			.i64(-274_743_187_321L)
			.op(Instruction.I64_ADD)
			.i64(41)
			.op(Instruction.I64_SHR_S)
			.op(Instruction.I32_WRAP_I64)
			.set(16);
		a.end();
		// h = q + flog2pow10(-kk) + hOffset
		a.i32(0)
			.get(16)
			.op(Instruction.I32_SUB)
			.op(Instruction.I64_EXTEND_S_I32)
			.i64(913_124_641_741L)
			.op(Instruction.I64_MUL)
			.i64(38)
			.op(Instruction.I64_SHR_S)
			.op(Instruction.I32_WRAP_I64)
			.get(15)
			.op(Instruction.I32_ADD)
			.i32(hOffset)
			.op(Instruction.I32_ADD)
			.set(17);
		// g
		a.get(16).call(schubGIdx);
		if (single) {
			// g = g1 + 1; g0 unused
			a.op(Instruction.DROP);
			a.i64(1).op(Instruction.I64_ADD).set(6);
		}
		else {
			a.set(7).set(6);
		}
		// vb / vbl / vbr
		emitRop(a, mulIdx, single, w -> w.get(4));
		a.set(8);
		emitRop(a, mulIdx, single, w -> w.get(5));
		a.set(9);
		emitRop(a, mulIdx, single, w -> w.get(4).i64(2).op(Instruction.I64_ADD));
		a.set(10);
		// s = vb >> 2
		a.get(8).i64(2).op(Instruction.I64_SHR_U).set(11);
		a.get(11).i64(100).op(Instruction.I64_GE_U).ifVoid();
		{
			// sp10 = (s / 10) * 10 (in 12)
			a.get(11).i64(10).op(Instruction.I64_DIV_U).i64(10).op(Instruction.I64_MUL).set(12);
			// upin = vbl + out <= sp10 << 2 (in 20)
			a.get(9)
				.get(18)
				.op(Instruction.I64_EXTEND_U_I32)
				.op(Instruction.I64_ADD)
				.get(12)
				.i64(2)
				.op(Instruction.I64_SHL)
				.op(Instruction.I64_LE_U)
				.set(20);
			// wpin = (tp10 << 2) + out <= vbr
			a.get(12)
				.i64(10)
				.op(Instruction.I64_ADD)
				.i64(2)
				.op(Instruction.I64_SHL)
				.get(18)
				.op(Instruction.I64_EXTEND_U_I32)
				.op(Instruction.I64_ADD)
				.get(10)
				.op(Instruction.I64_LE_U);
			a.get(20).op(Instruction.I32_NE).ifVoid();
			// f = upin ? sp10 : sp10 + 10 -- and k is WITHOUT dk on this exit
			a.get(12).get(12).i64(10).op(Instruction.I64_ADD).get(20).op(Instruction.SELECT).set(3);
			a.br(2); // -> $strip
			a.end();
		}
		a.end();
		// tt = s + 1
		a.get(11).i64(1).op(Instruction.I64_ADD).set(12);
		// uin (in 20)
		a.get(9)
			.get(18)
			.op(Instruction.I64_EXTEND_U_I32)
			.op(Instruction.I64_ADD)
			.get(11)
			.i64(2)
			.op(Instruction.I64_SHL)
			.op(Instruction.I64_LE_U)
			.set(20);
		// win
		a.get(12)
			.i64(2)
			.op(Instruction.I64_SHL)
			.get(18)
			.op(Instruction.I64_EXTEND_U_I32)
			.op(Instruction.I64_ADD)
			.get(10)
			.op(Instruction.I64_LE_U);
		a.get(20).op(Instruction.I32_NE).ifVoid();
		a.get(11).get(12).get(20).op(Instruction.SELECT).set(3);
		a.get(16).get(19).op(Instruction.I32_ADD).set(16);
		a.br(1); // -> $strip
		a.end();
		// cmp = vb - ((s + tt) << 1)
		a.get(8).get(11).get(12).op(Instruction.I64_ADD).i64(1).op(Instruction.I64_SHL).op(Instruction.I64_SUB).set(13);
		// f = (cmp < 0 | (cmp == 0 & s even)) ? s : tt
		a.get(11).get(12);
		a.get(13).i64(0).op(Instruction.I64_LT_S);
		a.get(13)
			.op(Instruction.I64_EQZ)
			.get(11)
			.i64(1)
			.op(Instruction.I64_AND)
			.op(Instruction.I64_EQZ)
			.op(Instruction.I32_AND);
		a.op(Instruction.I32_OR).op(Instruction.SELECT).set(3);
		a.get(16).get(19).op(Instruction.I32_ADD).set(16);
	}

	// vb-family rounded odd product: double calls _schub_rop(g1, g0, cp); single
	// inlines the 64-bit variant using _schub_umulhi(g, cp).
	private static void emitRop(Asm a, int mulIdx, boolean single, java.util.function.Consumer<Asm> pushCbVariant) {
		if (!single) {
			a.get(6).get(7);
			pushCbVariant.accept(a);
			a.get(17).op(Instruction.I64_EXTEND_S_I32).op(Instruction.I64_SHL);
			a.call(mulIdx);
			return;
		}
		// x1 = umulhi(g, cp) (in 13)
		a.get(6);
		pushCbVariant.accept(a);
		a.get(17).op(Instruction.I64_EXTEND_S_I32).op(Instruction.I64_SHL);
		a.call(mulIdx).set(13);
		// (x1 >>> 31) | (((x1 & M32) + M32) >>> 32)
		a.get(13).i64(31).op(Instruction.I64_SHR_U);
		a.get(13)
			.i64(MASK_32)
			.op(Instruction.I64_AND)
			.i64(MASK_32)
			.op(Instruction.I64_ADD)
			.i64(32)
			.op(Instruction.I64_SHR_U);
		a.op(Instruction.I64_OR);
	}

	// strip trailing zeros of f(3) into kk(16), then push (f, kk) as the results.
	private static void emitStripAndReturn(Asm a) {
		a.blockVoid();
		a.loopVoid();
		a.get(3).i64(10).op(Instruction.I64_REM_U).i64(0).op(Instruction.I64_NE).brIf(1);
		a.get(3).i64(10).op(Instruction.I64_DIV_U).set(3);
		a.get(16).i32(1).op(Instruction.I32_ADD).set(16);
		a.br(0);
		a.end();
		a.end();
		a.get(3).get(16);
		a.end();
	}

	/** The tiny fluent wasm body assembler used by this builder. */
	static final class Asm {

		private final ByteArrayOutputStream out = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();

		final WasmWriter w = new WasmWriter(this.out);

		/**
		 * Declares the local groups (after the params).
		 * @param groups each {@code {count, typeCode}}
		 */
		void locals(int[]... groups) {
			this.w.writeUnsignedLeb128(groups.length);
			for (int[] g : groups) {
				this.w.writeUnsignedLeb128(g[0]);
				this.w.write(g[1]);
			}
		}

		Asm get(int local) {
			this.w.write(Instruction.GET_LOCAL);
			this.w.writeUnsignedLeb128(local);
			return this;
		}

		Asm set(int local) {
			this.w.write(Instruction.SET_LOCAL);
			this.w.writeUnsignedLeb128(local);
			return this;
		}

		Asm tee(int local) {
			this.w.write(Instruction.TEE_LOCAL);
			this.w.writeUnsignedLeb128(local);
			return this;
		}

		Asm i32(int v) {
			this.w.write(Instruction.I32_CONST);
			this.w.writeSignedLeb128(v);
			return this;
		}

		Asm i64(long v) {
			this.w.write(Instruction.I64_CONST);
			this.w.writeSignedLeb128(v);
			return this;
		}

		Asm op(int opcode) {
			this.w.write(opcode);
			return this;
		}

		Asm call(int funcIdx) {
			this.w.write(Instruction.CALL);
			this.w.writeUnsignedLeb128(funcIdx);
			return this;
		}

		Asm load64() {
			return memory(Instruction.I64_LOAD, 0);
		}

		Asm load64(int offset) {
			return memory(Instruction.I64_LOAD, offset);
		}

		Asm load8u() {
			return memory(Instruction.I32_LOAD8_U, 0);
		}

		Asm load32() {
			return memory(Instruction.I64_LOAD32_U, 0);
		}

		Asm store64(int offset) {
			return memory(Instruction.I64_STORE, offset);
		}

		Asm store32() {
			return memory(Instruction.I64_STORE32, 0);
		}

		Asm store32i() {
			return memory(Instruction.I32_STORE, 0);
		}

		Asm store8() {
			return memory(Instruction.I32_STORE8, 0);
		}

		private Asm memory(int opcode, int offset) {
			this.w.write(opcode);
			this.w.writeUnsignedLeb128(0);
			this.w.writeUnsignedLeb128(offset);
			return this;
		}

		Asm ifVoid() {
			this.w.write(Instruction.IF, 0x40);
			return this;
		}

		Asm ifI64() {
			this.w.write(Instruction.IF, Type.I64.code());
			return this;
		}

		Asm elseOp() {
			this.w.write(Instruction.ELSE);
			return this;
		}

		Asm blockVoid() {
			this.w.write(Instruction.BLOCK, 0x40);
			return this;
		}

		Asm loopVoid() {
			this.w.write(Instruction.LOOP, 0x40);
			return this;
		}

		Asm br(int depth) {
			this.w.write(Instruction.BR);
			this.w.writeUnsignedLeb128(depth);
			return this;
		}

		Asm brIf(int depth) {
			this.w.write(Instruction.BR_IF);
			this.w.writeUnsignedLeb128(depth);
			return this;
		}

		Asm end() {
			this.w.write(Instruction.END);
			return this;
		}

		byte[] finish() {
			return this.out.toByteArray();
		}

	}

}
