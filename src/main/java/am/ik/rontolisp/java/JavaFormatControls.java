package am.ik.rontolisp.java;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * A format's control as a JDK reads it before it writes anything: each specifier
 * {@code %[index$][flags][width][.precision]conversion}, a date and time one a {@code t}
 * or {@code T} and its letter, and the first refusal of the control in a JDK's class and
 * words. The lowering asks it of every constant control: a program whose controls are all
 * constant and none is refused formats with no check where it runs, any other with the
 * run time's ({@code %java-format-walk} in {@code java.lisp}), which refuses what this
 * does.
 *
 * <p>
 * Written from the {@code Formatter} documentation -- the syntax, the flags each
 * conversion takes, the exceptions it names -- and, for what it leaves open (which
 * refusal comes first, its words, a number past an int, the text after a {@code %} that
 * is no specifier), a JDK 25's answers to probes; {@code JavaLoweringTest} asks a JDK
 * again.
 */
final class JavaFormatControls {

	/**
	 * A refusal of a control.
	 *
	 * @param exception the qualified name of the exception's class
	 * @param message its message
	 */
	record Refusal(String exception, String message) {
	}

	/**
	 * A specifier of a control nothing refuses.
	 *
	 * @param index the number of its argument, counted from one, or {@code null}
	 * @param flags the flags in the order of {@link #FLAGS}, {@code <} among them
	 * @param width the width, or {@code null}
	 * @param precision the precision, or {@code null}
	 * @param conversion the conversion: {@code t} or {@code T} of a date and time one
	 * @param suffix the letter of a date and time conversion, zero of any other
	 * @param end where the text behind the specifier starts
	 */
	record Specifier(@Nullable Integer index, String flags, @Nullable Integer width, @Nullable Integer precision,
			char conversion, char suffix, int end) {
	}

	/** The flags in the order a JDK names them in. */
	private static final String FLAGS = "-#+ 0,(<";

	/** The conversions but a date and time one. */
	private static final String CONVERSIONS = "bBhHsScCdoxXeEfgGaA%n";

	/** The letters a date and time conversion takes after its {@code t} or {@code T}. */
	private static final String TIMES = "HIklMSLNpzZsQBbhAaCYyjmdeRTrDFc";

	/** A number past an int, of an index, a width or a precision. */
	private static final int PAST = -1;

	private static final BigInteger MOST = BigInteger.valueOf(Integer.MAX_VALUE);

	private JavaFormatControls() {
	}

	/**
	 * The first refusal a JDK makes of a control before it formats anything, or
	 * {@code null} where it makes none: what is refused where an argument is read (one
	 * missing, one of a class the conversion does not take) is not.
	 * @param control the control
	 * @return the refusal, or {@code null}
	 */
	static @Nullable Refusal refusal(String control) {
		int at = control.indexOf('%');
		while (at >= 0) {
			Object specifier = specifier(control, at);
			if (specifier instanceof Refusal refusal) {
				return refusal;
			}
			at = control.indexOf('%', ((Specifier) specifier).end());
		}
		return null;
	}

	/**
	 * What a control is made of, in order: each text of it, a {@code String}, and each
	 * {@link Specifier}; {@code null} for a control that is refused.
	 * @param control the control
	 * @return the parts, or {@code null}
	 */
	static @Nullable List<Object> parts(String control) {
		List<Object> parts = new ArrayList<>();
		int from = 0;
		for (int at = control.indexOf('%'); at >= 0; at = control.indexOf('%', from)) {
			if (!(specifier(control, at) instanceof Specifier specifier)) {
				return null;
			}
			if (at > from) {
				parts.add(control.substring(from, at));
			}
			parts.add(specifier);
			from = specifier.end();
		}
		if (from < control.length()) {
			parts.add(control.substring(from));
		}
		return parts;
	}

	/** The refusal of a specifier whose argument is missing, made where it is reached. */
	static Refusal missing(Specifier specifier) {
		return new Refusal(MISSING, "Format specifier '" + spelled(specifier) + "'");
	}

	/** The exception refusing a specifier whose argument is missing. */
	static final String MISSING = "java.util.MissingFormatArgumentException";

	/** A specifier as its refusal spells it. */
	static String spelled(Specifier specifier) {
		return spelled(specifier.flags(), specifier.index(), specifier.width(), specifier.precision(),
				specifier.conversion(), specifier.suffix());
	}

	/** The specifier at a {@code %}, or its refusal. */
	private static Object specifier(String control, int at) {
		int n = control.length();
		int j = at + 1;
		if (j >= n) {
			return unknown("%");
		}
		Integer index = null;
		int digits = digits(control, j);
		if (digits > j && digits < n && control.charAt(digits) == '$') {
			index = number(control, j, digits);
			j = digits + 1;
		}
		int from = j;
		while (j < n && FLAGS.indexOf(control.charAt(j)) >= 0) {
			j++;
		}
		String written = control.substring(from, j);
		Integer width = null;
		digits = digits(control, j);
		if (digits > j) {
			width = number(control, j, digits);
			j = digits;
		}
		Integer precision = null;
		if (j + 1 < n && control.charAt(j) == '.' && digit(control.charAt(j + 1))) {
			digits = digits(control, j + 1);
			precision = number(control, j + 1, digits);
			j = digits;
		}
		char suffix = 0;
		if (j + 1 < n && (control.charAt(j) == 't' || control.charAt(j) == 'T') && letter(control.charAt(j + 1))) {
			suffix = control.charAt(j + 1);
			j++;
		}
		if (j >= n || !letter(control.charAt(j))) {
			// the text after the % is no specifier
			return unknown(String.valueOf(control.charAt(at + 1)));
		}
		char conversion = control.charAt(suffix != 0 ? j - 1 : j);
		if (index != null && index == PAST) {
			return new Refusal("java.util.IllegalFormatArgumentIndexException",
					"Format argument index: (not representable as int)");
		}
		if (index != null && index == 0) {
			return new Refusal("java.util.IllegalFormatArgumentIndexException", "Illegal format argument index = 0");
		}
		for (int i = 0; i < written.length(); i++) {
			if (written.indexOf(written.charAt(i)) < i) {
				return new Refusal("java.util.DuplicateFormatFlagsException", "Flags = '" + written.charAt(i) + "'");
			}
		}
		if (width != null && width == PAST) {
			return new Refusal("java.util.IllegalFormatWidthException", Integer.toString(Integer.MIN_VALUE));
		}
		if (precision != null && precision == PAST) {
			return new Refusal("java.util.IllegalFormatPrecisionException", Integer.toString(Integer.MIN_VALUE));
		}
		String flags = among(written, FLAGS);
		Refusal refusal = steps(flags, index, width, precision, conversion, suffix);
		return refusal != null ? refusal : new Specifier(index, flags, width, precision, conversion, suffix, j + 1);
	}

	/**
	 * What a conversion refuses of its flags, width and precision, in the order a JDK
	 * makes the refusals. What is refused is the documentation's: a flag outside the
	 * conversion's row of the table of flags, a precision where none applies (a
	 * character, an integer, {@code %%}, {@code %n}, a date), a width on {@code %n},
	 * {@code -} or {@code 0} with no width, {@code +} with a space and {@code -} with
	 * {@code 0}.
	 * @param flags the flags in a JDK's order, {@code <} among them
	 */
	private static @Nullable Refusal steps(String flags, @Nullable Integer index, @Nullable Integer width,
			@Nullable Integer precision, char conversion, char suffix) {
		String own = among(flags, "-#+ 0,(");
		String spelled = spelled(flags, index, width, precision, conversion, suffix);
		if (suffix != 0) {
			if (precision != null) {
				return precision(precision);
			}
			if (TIMES.indexOf(suffix) < 0) {
				return unknown("t" + suffix);
			}
			Refusal refusal = mismatch(suffix, among(own, "#+ 0,("));
			return refusal != null ? refusal : noWidth(own, "-", width, spelled);
		}
		if (CONVERSIONS.indexOf(conversion) < 0) {
			return unknown(String.valueOf(conversion));
		}
		char kind = lower(conversion);
		Refusal refusal;
		switch (kind) {
			case 'b', 'h' -> {
				refusal = first(mismatch(kind, among(own, "#")), noWidth(own, "-", width, spelled));
				return refusal != null ? refusal : mismatch(kind, among(own, "+ 0,("));
			}
			case 's' -> {
				refusal = noWidth(own, "-", width, spelled);
				return refusal != null ? refusal : mismatch(kind, among(own, "+ 0,("));
			}
			case 'c' -> {
				refusal = first(precision != null ? precision(precision) : null, mismatch(kind, among(own, "#+ 0,(")));
				return refusal != null ? refusal : noWidth(own, "-", width, spelled);
			}
			case '%' -> {
				refusal = first(precision != null ? precision(precision) : null,
						among(flags, "-").length() != flags.length() ? illegal(flags, conversion) : null);
				return refusal != null ? refusal : noWidth(own, "-", width, spelled);
			}
			case 'n' -> {
				refusal = first(precision != null ? precision(precision) : null,
						width != null ? new Refusal("java.util.IllegalFormatWidthException", width.toString()) : null);
				return refusal != null ? refusal : !flags.isEmpty() ? illegal(flags, conversion) : null;
			}
			default -> {
				// a number: d, o, x, e, f, g, a
				refusal = noWidth(own, "-0", width, spelled);
				if (refusal == null && ((has(own, '+') && has(own, ' ')) || (has(own, '-') && has(own, '0')))) {
					refusal = illegal(flags, conversion);
				}
				if (refusal == null && precision != null && "dox".indexOf(kind) >= 0) {
					refusal = precision(precision);
				}
				String refused = switch (kind) {
					case 'd', 'g' -> "#";
					case 'a' -> ",(";
					case 'f' -> "";
					default -> ",";
				};
				return refusal != null ? refusal : mismatch(kind, among(own, refused));
			}
		}
	}

	/**
	 * A specifier as a refusal names it: the flags in a JDK's order, an index written
	 * with no {@code <} of a conversion taking an argument, the width, the precision, the
	 * conversion and a date's letter, in capitals after a {@code T}.
	 */
	private static String spelled(String flags, @Nullable Integer index, @Nullable Integer width,
			@Nullable Integer precision, char conversion, char suffix) {
		StringBuilder text = new StringBuilder("%").append(flags);
		if (index != null && !has(flags, '<') && conversion != '%') {
			text.append(index).append('$');
		}
		if (width != null) {
			text.append(width);
		}
		if (precision != null) {
			text.append('.').append(precision);
		}
		text.append(conversion);
		if (suffix != 0) {
			text.append(conversion == 'T' && suffix >= 'a' && suffix <= 'z' ? (char) (suffix - ('a' - 'A')) : suffix);
		}
		return text.toString();
	}

	private static @Nullable Refusal first(@Nullable Refusal one, @Nullable Refusal other) {
		return one != null ? one : other;
	}

	private static Refusal unknown(String conversion) {
		return new Refusal("java.util.UnknownFormatConversionException", "Conversion = '" + conversion + "'");
	}

	private static Refusal precision(int precision) {
		return new Refusal("java.util.IllegalFormatPrecisionException", Integer.toString(precision));
	}

	private static @Nullable Refusal mismatch(char conversion, String refused) {
		return refused.isEmpty() ? null : new Refusal("java.util.FormatFlagsConversionMismatchException",
				"Conversion = " + conversion + ", Flags = " + refused);
	}

	private static @Nullable Refusal noWidth(String flags, String needing, @Nullable Integer width, String spelled) {
		return width == null && !among(flags, needing).isEmpty()
				? new Refusal("java.util.MissingFormatWidthException", spelled) : null;
	}

	/**
	 * The refusal of the flags together, all of them named: an uppercase conversion among
	 * them as {@code ^}, after {@code -}.
	 */
	private static Refusal illegal(String flags, char conversion) {
		String named = flags;
		if (conversion != lower(conversion)) {
			int at = flags.startsWith("-") ? 1 : 0;
			named = flags.substring(0, at) + "^" + flags.substring(at);
		}
		return new Refusal("java.util.IllegalFormatFlagsException", "Flags = '" + named + "'");
	}

	/** Those of the flags in a set, in the order of {@link #FLAGS}. */
	private static String among(String flags, String set) {
		StringBuilder given = new StringBuilder();
		for (char flag : FLAGS.toCharArray()) {
			if (has(flags, flag) && has(set, flag)) {
				given.append(flag);
			}
		}
		return given.toString();
	}

	private static boolean has(String text, char c) {
		return text.indexOf(c) >= 0;
	}

	private static int digits(String control, int from) {
		int i = from;
		while (i < control.length() && digit(control.charAt(i))) {
			i++;
		}
		return i;
	}

	/** The number of digits, or {@link #PAST} for one past an int. */
	private static int number(String control, int from, int to) {
		BigInteger value = new BigInteger(control.substring(from, to));
		return value.compareTo(MOST) > 0 ? PAST : value.intValue();
	}

	private static boolean digit(char c) {
		return c >= '0' && c <= '9';
	}

	/** A conversion's character: an ASCII letter or {@code %}. */
	private static boolean letter(char c) {
		return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '%';
	}

	private static char lower(char c) {
		return c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c;
	}

}
