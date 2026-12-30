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
 * notice is at the top of this file, {@code .kb/java-frontend-provenance.md}): the value
 * and the two ends of the interval that rounds to it, each as four times itself in units
 * of a power of ten just below the last binary place, with the inexact ones made odd; of
 * the multiples of a coarser power inside the interval the nearest, else those of the
 * next finer one, two digits at least. What is written here instead of the original's 617
 * powers of ten: the product is made exactly, in a window of linear memory a factor of
 * ten a pass, which is a tenth of the bytes the powers and their arithmetic were.
 * {@code ShortestDecimalTest} mirrors the arithmetic and holds it against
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

		Asm elseOp() {
			this.w.write(Instruction.ELSE);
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
