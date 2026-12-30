package am.ik.rontolisp.codegen.wasm;

import java.io.ByteArrayOutputStream;

import am.ik.rontolisp.compiler.FixedDecimal;
import am.ik.wasm.Instruction;
import am.ik.wasm.Type;
import am.ik.wasm.WasmWriter;

/**
 * Builds {@code _fixed_dec} (FUNC_FIXED_DEC), the {@code %fixed-decimal} primitive:
 * {@code (value, places, int-digits, plus) -> string}, a fixed-point decimal rendered
 * straight out of an unboxed {@code f64}.
 *
 * <p>
 * It is what {@code format}'s {@code ~F} and {@code ~$} lower to. The directive used to
 * expand INLINE into eight ordinary Lisp forms -- scale by {@code 10^places},
 * {@code round} to an integer, {@code princ-to-string} it, then punch in a decimal point
 * with {@code subseq} and {@code %string-concat} -- and every generic operation in that
 * chain was emitted with its full i31 / bignum / bigint / ratio / float ladder at every
 * site. One {@code ~,15F} was 7,616 bytes of caller body plus 22 runtime functions
 * nothing else in the program reached; this whole function is a fraction of that, is
 * shared by every site, and (crucially) the digits never travel through the integer
 * tower, so a program whose only number is a float no longer drags the bignum runtime in.
 *
 * <p>
 * The steps are {@link FixedDecimal}'s, instruction for instruction, because the four
 * backends have to print the same digits: {@code f64.nearest} IS round-half-to-even
 * ({@code Math.rint}), {@code i64.trunc_sat_f64_s} IS the saturating {@code (long)} cast
 * (left only for an infinity), {@code _f64_dec} gives the shortest digits
 * {@link Double#toString} gives for a scaled magnitude past {@code 2^53}, and
 * {@code 10^places} is the same repeated multiplication rather than a {@code pow} (which
 * WASM has no instruction for).
 *
 * <p>
 * The digits are laid down right to left into the transient heap scratch and handed to
 * {@code _str_fresh}, framed by the two storage quotes a compiled string carries
 * ({@code .kb/core-representation.md}). Dividing by ten as it goes means a magnitude
 * shorter than the requested field simply keeps yielding zeros, which is the left
 * zero-padding for free.
 */
final class WasmFixedDecimalRuntimeBuilder {

	// Params.
	private static final int P_VALUE = 0, P_PLACES = 1, P_INT_DIGITS = 2, P_PLUS = 3;

	// Locals, in declaration order: one eqref (the coercion ladder's scratch), two f64,
	// two i64, nine i32.
	private static final int L_TMP = 4;

	private static final int L_X = 5, L_SCALE = 6;

	private static final int L_M = 7, L_T = 8;

	private static final int L_D = 9, L_N = 10, L_K = 11, L_NEG = 12, L_START = 13, L_TOTAL = 14, L_POS = 15,
			L_SIGN = 16, L_Z = 17;

	private WasmFixedDecimalRuntimeBuilder() {
	}

	/**
	 * Builds the {@code _fixed_dec} body.
	 * @return the function body (signature {@code (eqref, eqref, eqref, eqref) -> eqref},
	 * {@code TYPE_CALLABLE_BASE + 3})
	 */
	static byte[] build() {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		w.write(4); // four local groups
		w.write(1);
		w.writeRefType(true, Type.EQ);
		w.write(2);
		w.write(Type.F64);
		w.write(2);
		w.write(Type.I64);
		w.write(9);
		w.write(Type.I32);

		// x = <value as f64>
		get(w, P_VALUE);
		WasmEmitHelper.castFloatGetF64(w);
		set(w, L_X);
		// d = clamp(places), n = clamp(int-digits) -- the bound is what keeps the digit
		// buffer below finite for a computed ~v,vF parameter.
		unboxClamped(w, P_PLACES, L_D);
		unboxClamped(w, P_INT_DIGITS, L_N);
		// neg = x < 0.0 (strictly, so -0.0 prints unsigned)
		get(w, L_X);
		w.write(Instruction.F64_CONST);
		w.writeF64(0.0);
		w.write(Instruction.F64_LT);
		set(w, L_NEG);
		// scale = 1.0; k = 0; while (k < d) { scale *= 10.0; k++ }
		w.write(Instruction.F64_CONST);
		w.writeF64(1.0);
		set(w, L_SCALE);
		i32(w, 0);
		set(w, L_K);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, L_K);
		get(w, L_D);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		get(w, L_SCALE);
		w.write(Instruction.F64_CONST);
		w.writeF64(10.0);
		w.write(Instruction.F64_MUL);
		set(w, L_SCALE);
		bump(w, L_K, 1);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		// m = |nearest(x * scale)| as a saturating i64
		get(w, L_X);
		get(w, L_SCALE);
		w.write(Instruction.F64_MUL);
		w.write(Instruction.F64_NEAREST);
		w.write(Instruction.F64_ABS);
		w.write(Instruction.MISC_PREFIX);
		w.writeUnsignedLeb128(Instruction.I64_TRUNC_SAT_F64_S);
		set(w, L_M);
		// z = 0, the zeros below m's digits. A finite x whose scaled magnitude is past
		// 2^53 (no longer exact to the unit) takes its shortest digits instead,
		// (m, z) = _f64_dec(x), and z += d.
		i32(w, 0);
		set(w, L_Z);
		get(w, L_X);
		get(w, L_SCALE);
		w.write(Instruction.F64_MUL);
		w.write(Instruction.F64_NEAREST);
		w.write(Instruction.F64_ABS);
		w.write(Instruction.F64_CONST);
		w.writeF64(0x1p53);
		w.write(Instruction.F64_GE);
		get(w, L_X);
		get(w, L_X);
		w.write(Instruction.F64_SUB);
		w.write(Instruction.F64_CONST);
		w.writeF64(0.0);
		w.write(Instruction.F64_EQ);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		get(w, L_X);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_F64_DEC);
		get(w, L_D);
		w.write(Instruction.I32_ADD);
		set(w, L_Z);
		set(w, L_M);
		// The digits past the places, zeros, go: while (z < 0) { m /= 10; z++ }
		w.write(Instruction.LOOP, 0x40);
		get(w, L_Z);
		i32(w, 0);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.IF, 0x40);
		get(w, L_M);
		i64(w, 10);
		w.write(Instruction.I64_DIV_U);
		set(w, L_M);
		bump(w, L_Z, 1);
		w.write(Instruction.BR, 1);
		w.write(Instruction.END);
		w.write(Instruction.END);
		w.write(Instruction.END);
		// total = z + the number of digits in m, none for a zero
		get(w, L_Z);
		set(w, L_TOTAL);
		get(w, L_M);
		set(w, L_T);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, L_T);
		w.write(Instruction.I64_EQZ);
		w.write(Instruction.BR_IF, 1);
		bump(w, L_TOTAL, 1);
		get(w, L_T);
		w.write(Instruction.I64_CONST);
		w.writeSignedLeb128(10L);
		w.write(Instruction.I64_DIV_U);
		set(w, L_T);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		// k = n + d, the minimum field width; then total = max(total, k).
		get(w, L_N);
		get(w, L_D);
		w.write(Instruction.I32_ADD);
		set(w, L_K);
		get(w, L_K);
		get(w, L_TOTAL);
		get(w, L_TOTAL);
		get(w, L_K);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.SELECT);
		set(w, L_TOTAL);
		// sign = neg ? '-' : (plus ? '+' : 0 for none)
		i32(w, '-');
		i32(w, 0);
		i32(w, '+');
		get(w, P_PLUS);
		w.write(Instruction.REF_IS_NULL);
		w.write(Instruction.SELECT);
		get(w, L_NEG);
		w.write(Instruction.SELECT);
		set(w, L_SIGN);
		// start = heap scratch base, grown to hold the whole string: total digits, the
		// storage quotes, the decimal point and a sign
		i32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		set(w, L_START);
		WasmEmitHelper.emitGrowHeapTo(w, () -> {
			get(w, L_START);
			get(w, L_TOTAL);
			w.write(Instruction.I32_ADD);
			i32(w, 4);
			w.write(Instruction.I32_ADD);
		});
		// mem[start] = '"'; pos = start, one below where the next byte goes: the stores
		// at pos carry the offset 1
		get(w, L_START);
		i32(w, '"');
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		get(w, L_START);
		set(w, L_POS);
		// if (sign) { mem[pos + 1] = sign; pos++ }
		get(w, L_SIGN);
		w.write(Instruction.IF, 0x40);
		get(w, L_POS);
		get(w, L_SIGN);
		w.write(Instruction.I32_STORE8, 0x00, 0x01);
		bump(w, L_POS, 1);
		w.write(Instruction.END);
		// pos + 1 = the LAST byte of the numeric field, the closing quote behind it; the
		// digits are written backwards from there, so the decimal point lands after
		// exactly d of them.
		get(w, L_POS);
		get(w, L_TOTAL);
		w.write(Instruction.I32_ADD);
		set(w, L_POS);
		get(w, L_POS);
		i32(w, '"');
		w.write(Instruction.I32_STORE8, 0x00, 0x02);
		// The operands of the _str_fresh call below: start and the length up to the
		// closing quote.
		get(w, L_START);
		get(w, L_POS);
		get(w, L_START);
		w.write(Instruction.I32_SUB);
		i32(w, 3);
		w.write(Instruction.I32_ADD);
		// for (k = 0;; k++) { if (k == d) mem[1 + pos--] = '.'; if (k >= total) break;
		// mem[1 + pos--] = '0' + (k < z ? 0 : m % 10); if (k >= z) m /= 10; }
		i32(w, 0);
		set(w, L_K);
		w.write(Instruction.BLOCK, 0x40);
		w.write(Instruction.LOOP, 0x40);
		get(w, L_K);
		get(w, L_D);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		get(w, L_POS);
		i32(w, '.');
		w.write(Instruction.I32_STORE8, 0x00, 0x01);
		bump(w, L_POS, -1);
		w.write(Instruction.END);
		get(w, L_K);
		get(w, L_TOTAL);
		w.write(Instruction.I32_GE_S);
		w.write(Instruction.BR_IF, 1);
		get(w, L_POS);
		get(w, L_M);
		w.write(Instruction.I64_CONST);
		w.writeSignedLeb128(10L);
		w.write(Instruction.I64_REM_U);
		w.write(Instruction.I32_WRAP_I64);
		i32(w, 0);
		pastZeros(w);
		w.write(Instruction.SELECT);
		i32(w, '0');
		w.write(Instruction.I32_ADD);
		w.write(Instruction.I32_STORE8, 0x00, 0x01);
		get(w, L_M);
		w.write(Instruction.I64_CONST);
		w.writeSignedLeb128(10L);
		w.write(Instruction.I64_DIV_U);
		get(w, L_M);
		pastZeros(w);
		w.write(Instruction.SELECT);
		set(w, L_M);
		bump(w, L_POS, -1);
		bump(w, L_K, 1);
		w.write(Instruction.BR, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		// return _str_fresh(start, length)
		WasmEmitHelper.emitStrFreshCall(w);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// The parameter and the first locals of _shortest_dec: one f64, one i64.
	private static final int S_X = 0, S_Y = 2, S_M = 3;

	/** More characters than the integer digits, the sign and the point of any double. */
	private static final int SHORTEST_ROOM = 400;

	/**
	 * Builds the {@code _shortest_dec} body: the {@code %shortest-decimal},
	 * {@code %shortest-scientific} and {@code %shortest-general} primitives, those of
	 * them a program names. The steps are {@link FixedDecimal#shortest}'s over the digits
	 * {@code _f64_dec} gives, written from the last character to the first; an exponent's
	 * form counts the digits to find where they are rounded, once more where the rounding
	 * carries. The names of what has no digits are constants of the body, so no other
	 * module's data moves by them.
	 * @param fixed whether the body writes {@code %shortest-decimal}, whose second
	 * argument is the places
	 * @param scientific whether it writes {@code %shortest-scientific}, whose second
	 * argument is {@code ~(places * 2)}
	 * @param general whether it writes {@code %shortest-general}, whose second argument
	 * is {@code ~(places * 2 + 1)}
	 * @return the function body (signature {@code (f64, i32) -> eqref})
	 */
	static byte[] buildShortest(boolean fixed, boolean scientific, boolean general) {
		ByteArrayOutputStream body = new am.ik.wasm.UnsynchronizedByteArrayOutputStream();
		WasmWriter w = new WasmWriter(body);
		boolean exponents = scientific || general;
		// the digits left while they are counted, then the i32: the zeros behind the
		// digits, a count of characters, the closing quote's place and the next one's
		int slot = S_M + 1;
		int rest = exponents ? slot++ : -1;
		int z = slot++, k = slot++, end = slot++, pos = slot++;
		// the exponent of the last digit and of the first, its sign, -1 where the form is
		// not the fixed one, 1 where the exponent is written whatever it is
		int unit = exponents ? slot++ : -1, e = exponents ? slot++ : -1, sign = exponents ? slot++ : -1;
		int moved = exponents && fixed ? slot++ : -1, always = scientific && general ? slot++ : -1;
		w.write(3); // three local groups
		w.write(1);
		w.write(Type.F64);
		w.write(z - S_M);
		w.write(Type.I64);
		w.write(slot - z);
		w.write(Type.I32);

		if (exponents) {
			if (fixed) {
				get(w, P_PLACES);
				i32(w, 31);
				w.write(Instruction.I32_SHR_S);
				set(w, moved);
			}
			if (always >= 0) {
				get(w, P_PLACES);
				if (fixed) {
					get(w, moved);
					w.write(Instruction.I32_AND);
				}
				i32(w, 1);
				w.write(Instruction.I32_AND);
				set(w, always);
			}
			// places = the form's bit taken off
			get(w, P_PLACES);
			if (fixed) {
				get(w, moved);
				w.write(Instruction.I32_XOR);
				i32(w, 0);
				get(w, moved);
				w.write(Instruction.I32_SUB);
			}
			else {
				i32(w, -1);
				w.write(Instruction.I32_XOR);
				i32(w, 1);
			}
			w.write(Instruction.I32_SHR_U);
			set(w, P_PLACES);
		}
		// y = x - x: a zero, or a NaN where x has no digits
		get(w, S_X);
		get(w, S_X);
		w.write(Instruction.F64_SUB);
		set(w, S_Y);
		// pos = end = the closing quote's place, in the heap scratch
		i32(w, WasmLispCompiler.HEAP_PTR_ADDR);
		w.write(Instruction.I32_LOAD, 0x02, 0x00);
		get(w, P_PLACES);
		w.write(Instruction.I32_ADD);
		// subtracted below zero: a constant no string's address can be
		i32(w, -SHORTEST_ROOM);
		w.write(Instruction.I32_SUB);
		set(w, end);
		get(w, end);
		set(w, pos);
		WasmEmitHelper.emitGrowHeapTo(w, () -> {
			get(w, end);
			i32(w, Long.BYTES);
			w.write(Instruction.I32_ADD);
		});
		get(w, end);
		i32(w, '"');
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
		get(w, S_Y);
		get(w, S_Y);
		w.write(Instruction.F64_NE);
		w.write(Instruction.IF, 0x40);
		// "NaN" and the quote behind it, or "Infinity" in front of the one there is
		get(w, pos);
		i32(w, "NaN".length());
		i32(w, "Infinity".length());
		notANumber(w);
		w.write(Instruction.SELECT);
		w.write(Instruction.I32_SUB);
		set(w, pos);
		get(w, pos);
		i64(w, WasmSchubfachRuntimeBuilder.characters("NaN\""));
		i64(w, WasmSchubfachRuntimeBuilder.characters("Infinity"));
		notANumber(w);
		w.write(Instruction.SELECT);
		w.write(Instruction.I64_STORE, 0x00, 0x00);
		w.write(Instruction.ELSE);
		get(w, S_X);
		w.write(Instruction.CALL);
		w.writeUnsignedLeb128(WasmLispCompiler.FUNC_F64_DEC);
		if (exponents) {
			// (m, unit) = _f64_dec(x)
			set(w, unit);
			set(w, S_M);
			w.write(Instruction.LOOP, 0x40);
			// e = the exponent of the first digit
			get(w, unit);
			i32(w, 1);
			w.write(Instruction.I32_SUB);
			set(w, e);
			get(w, S_M);
			set(w, rest);
			w.write(Instruction.LOOP, 0x40);
			bump(w, e, 1);
			get(w, rest);
			i64(w, 10);
			w.write(Instruction.I64_DIV_U);
			set(w, rest);
			get(w, rest);
			i64(w, 0);
			w.write(Instruction.I64_NE);
			w.write(Instruction.BR_IF, 0);
			w.write(Instruction.END);
			if (fixed) {
				get(w, e);
				get(w, moved);
				w.write(Instruction.I32_AND);
				set(w, e);
			}
			// z = unit + places - e; where digits are left past the places, one goes, a
			// half added in front of the last, and the rest are counted again
			get(w, unit);
			get(w, P_PLACES);
			w.write(Instruction.I32_ADD);
			get(w, e);
			w.write(Instruction.I32_SUB);
			set(w, z);
			get(w, z);
			i32(w, 0);
			w.write(Instruction.I32_LT_S);
			w.write(Instruction.IF, 0x40);
			dropDigit(w, z);
			bump(w, unit, 1);
			w.write(Instruction.BR, 1);
			w.write(Instruction.END);
			w.write(Instruction.END);
			// the exponent is written under %e, and under %g where it is below -4 or past
			// the places; else the point moves there
			if (always >= 0) {
				get(w, always);
			}
			if (general) {
				get(w, e);
				i32(w, 4);
				w.write(Instruction.I32_ADD);
				get(w, P_PLACES);
				i32(w, 4);
				w.write(Instruction.I32_ADD);
				w.write(Instruction.I32_GT_U);
			}
			if (always >= 0) {
				w.write(Instruction.I32_OR);
			}
			if (scientific && fixed && !general) {
				get(w, moved);
			}
			if (general || fixed) {
				w.write(Instruction.IF, 0x40);
			}
			// sign = e >> 31; e = |e|
			get(w, e);
			i32(w, 31);
			w.write(Instruction.I32_SHR_S);
			set(w, sign);
			get(w, e);
			get(w, sign);
			w.write(Instruction.I32_XOR);
			get(w, sign);
			w.write(Instruction.I32_SUB);
			set(w, e);
			// do { put('0' + e % 10) } while ((e /= 10) != 0 || fewer than two are there)
			w.write(Instruction.LOOP, 0x40);
			put(w, pos, () -> {
				get(w, e);
				i32(w, 10);
				w.write(Instruction.I32_REM_U);
				i32(w, '0');
				w.write(Instruction.I32_ADD);
			});
			get(w, e);
			i32(w, 10);
			w.write(Instruction.I32_DIV_U);
			set(w, e);
			get(w, e);
			get(w, end);
			get(w, pos);
			w.write(Instruction.I32_SUB);
			i32(w, 2);
			w.write(Instruction.I32_LT_S);
			w.write(Instruction.I32_OR);
			w.write(Instruction.BR_IF, 0);
			w.write(Instruction.END);
			// '-' is two past '+'
			put(w, pos, () -> {
				i32(w, '+');
				get(w, sign);
				w.write(Instruction.I32_SUB);
				get(w, sign);
				w.write(Instruction.I32_SUB);
			});
			put(w, pos, () -> i32(w, 'e'));
			if (general) {
				w.write(Instruction.ELSE);
				get(w, P_PLACES);
				get(w, e);
				w.write(Instruction.I32_SUB);
				set(w, P_PLACES);
			}
			if (general || fixed) {
				w.write(Instruction.END);
			}
		}
		else {
			// (m, z) = _f64_dec(x); z += places
			get(w, P_PLACES);
			w.write(Instruction.I32_ADD);
			set(w, z);
			set(w, S_M);
			// The digits past the places go one by one, a half added in front of the
			// last: while (z < 0) { m = (m + (z == -1 ? 5 : 0)) / 10; z++ }
			w.write(Instruction.BLOCK, 0x40);
			w.write(Instruction.LOOP, 0x40);
			get(w, z);
			i32(w, 0);
			w.write(Instruction.I32_GE_S);
			w.write(Instruction.BR_IF, 1);
			dropDigit(w, z);
			bump(w, z, 1);
			w.write(Instruction.BR, 0);
			w.write(Instruction.END);
			w.write(Instruction.END);
		}
		// do { put('0' + (k < z ? 0 : (m, m /= 10) % 10)); if (++k == places) put('.') }
		// while (m != 0 || k <= places)
		w.write(Instruction.LOOP, 0x40);
		put(w, pos, () -> {
			get(w, k);
			get(w, z);
			w.write(Instruction.I32_LT_S);
			w.write(Instruction.IF, Type.I32.code());
			i32(w, '0');
			w.write(Instruction.ELSE);
			get(w, S_M);
			i64(w, 10);
			w.write(Instruction.I64_REM_U);
			w.write(Instruction.I32_WRAP_I64);
			i32(w, '0');
			w.write(Instruction.I32_ADD);
			get(w, S_M);
			i64(w, 10);
			w.write(Instruction.I64_DIV_U);
			set(w, S_M);
			w.write(Instruction.END);
		});
		bump(w, k, 1);
		get(w, k);
		get(w, P_PLACES);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.IF, 0x40);
		put(w, pos, () -> i32(w, '.'));
		w.write(Instruction.END);
		get(w, k);
		get(w, P_PLACES);
		w.write(Instruction.I32_LE_S);
		get(w, S_M);
		i64(w, 0);
		w.write(Instruction.I64_NE);
		w.write(Instruction.I32_OR);
		w.write(Instruction.BR_IF, 0);
		w.write(Instruction.END);
		w.write(Instruction.END);
		// the sign of whatever is a number, a zero's too
		get(w, S_X);
		w.write(Instruction.I64_REINTERPRET_F64);
		i64(w, 0);
		w.write(Instruction.I64_LT_S);
		get(w, S_X);
		get(w, S_X);
		w.write(Instruction.F64_EQ);
		w.write(Instruction.I32_AND);
		w.write(Instruction.IF, 0x40);
		put(w, pos, () -> i32(w, '-'));
		w.write(Instruction.END);
		put(w, pos, () -> i32(w, '"'));
		get(w, pos);
		get(w, end);
		get(w, pos);
		w.write(Instruction.I32_SUB);
		i32(w, 1);
		w.write(Instruction.I32_ADD);
		WasmEmitHelper.emitStrFreshCall(w);
		w.write(Instruction.END);
		return body.toByteArray();
	}

	// m = (m + (z == -1 ? 5 : 0)) / 10
	private static void dropDigit(WasmWriter w, int z) {
		get(w, S_M);
		i64(w, 5);
		i64(w, 0);
		get(w, z);
		i32(w, -1);
		w.write(Instruction.I32_EQ);
		w.write(Instruction.SELECT);
		w.write(Instruction.I64_ADD);
		i64(w, 10);
		w.write(Instruction.I64_DIV_U);
		set(w, S_M);
	}

	// mem[--pos] = the character pushed
	private static void put(WasmWriter w, int pos, Runnable character) {
		bump(w, pos, -1);
		get(w, pos);
		character.run();
		w.write(Instruction.I32_STORE8, 0x00, 0x00);
	}

	// Pushes 1 where x is a NaN, else 0.
	private static void notANumber(WasmWriter w) {
		get(w, S_X);
		get(w, S_X);
		w.write(Instruction.F64_NE);
	}

	private static void i64(WasmWriter w, long value) {
		w.write(Instruction.I64_CONST);
		w.writeSignedLeb128(value);
	}

	// Pushes 1 once the digit loop is past the z trailing zeros (k >= z), else 0.
	private static void pastZeros(WasmWriter w) {
		get(w, L_K);
		get(w, L_Z);
		w.write(Instruction.I32_GE_S);
	}

	// slot = min(max(i31_value(param), 0), MAX_DIGITS)
	private static void unboxClamped(WasmWriter w, int param, int slot) {
		get(w, param);
		WasmEmitHelper.castI31GetS(w);
		set(w, slot);
		get(w, slot);
		i32(w, 0);
		get(w, slot);
		i32(w, 0);
		w.write(Instruction.I32_GT_S);
		w.write(Instruction.SELECT);
		set(w, slot);
		get(w, slot);
		i32(w, FixedDecimal.MAX_DIGITS);
		get(w, slot);
		i32(w, FixedDecimal.MAX_DIGITS);
		w.write(Instruction.I32_LT_S);
		w.write(Instruction.SELECT);
		set(w, slot);
	}

	private static void bump(WasmWriter w, int slot, int delta) {
		get(w, slot);
		i32(w, Math.abs(delta));
		w.write(delta < 0 ? Instruction.I32_SUB : Instruction.I32_ADD);
		set(w, slot);
	}

	private static void get(WasmWriter w, int slot) {
		w.write(Instruction.GET_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

	private static void set(WasmWriter w, int slot) {
		w.write(Instruction.SET_LOCAL);
		w.writeUnsignedLeb128(slot);
	}

	private static void i32(WasmWriter w, int value) {
		w.write(Instruction.I32_CONST);
		w.writeSignedLeb128(value);
	}

}
