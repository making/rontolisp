package am.ik.rontolisp.compiler;

import java.util.Locale;

/**
 * The one definition of what the internal {@code %fixed-decimal} built-in renders: a
 * fixed-point decimal string, sign included, built straight out of a {@code double}.
 *
 * <p>
 * It is the renderer behind {@code format}'s {@code ~F} and {@code ~$} on BOTH format
 * paths -- the compile-time expansion of a literal control string
 * ({@code LispMacroExpander}) and the runtime control-string renderer
 * ({@code macro/format-render.lisp}) -- so the two spellings of one directive cannot
 * drift. Before it existed the directive expanded INLINE into eight ordinary forms (scale
 * by {@code 10^d}, {@code round} to a bignum-capable integer, {@code princ-to-string} it,
 * then punch in a decimal point with {@code subseq} and {@code %string-concat}), each
 * carrying its own numeric type ladder at every call site.
 *
 * <p>
 * <b>The algorithm is the contract</b>, not an implementation detail: the interpreter
 * calls this method, and the JVM and WASM backends emit the same steps as bytecode
 * ({@code _fixdec}) and as a runtime function ({@code _fixed_dec}). Every step is chosen
 * so all four backends can reproduce it exactly:
 *
 * <ul>
 * <li>{@code 10^places} by repeated multiplication -- exact for {@code places <= 22} and
 * identical wherever it is computed (there is no {@code pow} instruction in WASM);</li>
 * <li>{@link Math#rint} -- round half to EVEN, which is WASM's {@code f64.nearest} and
 * the rounding {@code round} already has on every backend;</li>
 * <li>a scaled magnitude at or past {@code 2^53} -- where the product {@code x * 10^d} is
 * no longer exact to the unit, and past {@code 2^63} no {@code long} holds it -- takes
 * the shortest digits that read back as the value, the float printer's
 * ({@link Double#toString}, {@code _f64_dec} on WASM), followed by zeros. Nothing rounds
 * there: the numbers that read back as the value span at least one step of the last
 * fractional place, so none of the shortest digits is past it. An infinity has no digits
 * and still saturates, as the {@code (long)} conversion and {@code i64.trunc_sat_f64_s}
 * do.</li>
 * </ul>
 *
 * @see am.ik.rontolisp.LispNames#FIXED_DECIMAL
 * @see am.ik.rontolisp.LispNames#SHORTEST_DECIMAL
 * @see am.ik.rontolisp.LispNames#SHORTEST_SCIENTIFIC
 * @see am.ik.rontolisp.LispNames#SHORTEST_GENERAL
 */
public final class FixedDecimal {

	/**
	 * The upper bound on {@code places} and {@code intDigits}. A {@code double} carries
	 * about 17 significant digits, so nothing under this is a real request; the bound
	 * exists so a computed {@code ~v,vF} parameter cannot ask any backend for an
	 * unbounded digit buffer.
	 */
	public static final int MAX_DIGITS = 1024;

	private FixedDecimal() {
	}

	/**
	 * Renders {@code value} with exactly {@code places} fractional digits.
	 * @param value the number to render
	 * @param places fractional digits (clamped to {@code [0, MAX_DIGITS]}); 0 renders the
	 * point with no digits after it
	 * @param intDigits the minimum number of integer digits, zero-padded on the left
	 * (clamped the same way): 1 means a zero before the point and no other padding, 0
	 * leaves the integer part of a value below 1 empty
	 * @param plus whether a non-negative value carries an explicit {@code +}
	 * ({@code ~@F})
	 * @return the rendered text, without the storage quotes the compile backends frame a
	 * string with
	 */
	public static String render(double value, int places, int intDigits, boolean plus) {
		int d = clamp(places);
		int n = clamp(intDigits);
		boolean neg = value < 0.0;
		double scale = 1.0;
		for (int i = 0; i < d; i++) {
			scale *= 10.0;
		}
		// The magnitude as an integer: take the absolute value BEFORE the truncation, so
		// the saturating conversion of an infinity clamps symmetrically (Long.MIN_VALUE
		// has
		// no positive counterpart) and a NaN still lands on 0.
		double scaled = Math.abs(Math.rint(value * scale));
		// A zero has no digits of its own: what is printed for one is the padding below.
		String digits = scaled >= 0x1p53 && Double.isFinite(value)
				? new java.math.BigDecimal(Double.toString(Math.abs(value))).movePointRight(d).toBigInteger().toString()
				: (long) scaled == 0 ? "" : Long.toString((long) scaled);
		int minDigits = n + d;
		if (digits.length() < minDigits) {
			digits = "0".repeat(minDigits - digits.length()).concat(digits);
		}
		int split = digits.length() - d;
		StringBuilder out = new StringBuilder(digits.length() + 2);
		if (neg) {
			out.append('-');
		}
		else if (plus) {
			out.append('+');
		}
		out.append(digits, 0, split);
		out.append('.').append(digits, split, digits.length());
		return out.toString();
	}

	/**
	 * Renders {@code value} with exactly {@code places} fractional digits by the other
	 * rule there is: the shortest digits that read back as the value
	 * ({@link Double#toString}) rounded half up, zeros behind them where there are fewer.
	 * The {@code %shortest-decimal} built-in, whose steps are the JVM backend's
	 * ({@code _shortdec}) and the WASM backend's ({@code _shortest_dec}). The two rules
	 * part at a tie of the digits ({@code 0.25} to one place is {@code 0.3}) and where
	 * the double lies beside the tie its digits name ({@code 1.005} to two is
	 * {@code 1.01}). A negative value, {@code -0.0} too, carries its sign, no places
	 * leave no point, and what is no number of digits is its name.
	 * @param value the number to render
	 * @param places fractional digits, not negative
	 * @return the rendered text, without the storage quotes the compile backends frame a
	 * string with
	 */
	public static String shortest(double value, int places) {
		if (!Double.isFinite(value)) {
			return Double.toString(value);
		}
		String digits = new java.math.BigDecimal(Double.toString(Math.abs(value)))
			.setScale(places, java.math.RoundingMode.HALF_UP)
			.toPlainString();
		return Double.doubleToRawLongBits(value) < 0 ? "-".concat(digits) : digits;
	}

	/**
	 * Renders {@code value} as one digit, a point, {@code places} digits and an exponent
	 * of two digits at least, out of the digits {@link #shortest} rounds and by its rule:
	 * the {@code %shortest-scientific} built-in, a {@link java.util.Formatter}'s
	 * {@code %e}. No places leave no point, and what is no number of digits is its name.
	 * The JVM backend asks the same formatter; {@code _shortest_dec} on WASM rounds and
	 * writes it.
	 * @param value the number to render
	 * @param places the digits behind the point, not negative
	 * @return the rendered text, without the storage quotes the compile backends frame a
	 * string with
	 */
	public static String scientific(double value, int places) {
		return String.format((Locale) null, "%." + places + "e", value);
	}

	/**
	 * Renders {@code value} of {@code places} digits and one more: as {@link #shortest}
	 * does where the number so rounded is a zero or from {@code 10^-4} up to
	 * {@code 10^(places + 1)}, as {@link #scientific} does elsewhere. The
	 * {@code %shortest-general} built-in, a {@link java.util.Formatter}'s {@code %g}.
	 * @param value the number to render
	 * @param places one less than the digits, not negative
	 * @return the rendered text, without the storage quotes the compile backends frame a
	 * string with
	 */
	public static String general(double value, int places) {
		return String.format((Locale) null, "%." + (places + 1) + "g", value);
	}

	private static int clamp(int n) {
		return Math.max(0, Math.min(MAX_DIGITS, n));
	}

}
