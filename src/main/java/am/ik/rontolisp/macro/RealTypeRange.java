package am.ik.rontolisp.macro;

import java.math.BigInteger;
import java.util.List;
import java.util.Objects;

import am.ik.rontolisp.Binary32;
import am.ik.rontolisp.LispBigInteger;
import am.ik.rontolisp.LispCons;
import am.ik.rontolisp.LispDouble;
import am.ik.rontolisp.LispInteger;
import am.ik.rontolisp.LispNil;
import am.ik.rontolisp.LispRatio;
import am.ik.rontolisp.LispSymbol;
import am.ik.rontolisp.LispVal;
import org.jspecify.annotations.Nullable;

/**
 * The reals a type specifier denotes: {@code integer}, {@code bignum}, {@code ratio},
 * {@code rational}, {@code real}, the float types, the byte types, {@code bit},
 * {@code fixnum}, {@code mod}, their compounds and an {@code (and ...)} of those. What
 * {@code subtypep} compares for two of them, the twin of {@code %subtypep-interval} over
 * a run-time specifier.
 *
 * @param kinds the kinds of number, a bit each; 0 of no value
 * @param lower the lower bound, or null
 * @param upper the lower bound of the values' negations, or null
 */
record RealTypeRange(int kinds, @Nullable Bound lower, @Nullable Bound upper) {

	private static final int BIGNUM = 1;

	private static final int INTEGER = BIGNUM | 2;

	private static final int RATIO = 4;

	private static final int RATIONAL = INTEGER | RATIO;

	/** The floats a binary32 holds. */
	private static final int SINGLE = 8;

	private static final int FLOAT = SINGLE | 16;

	private static final int REAL = RATIONAL | FLOAT;

	private static final RealTypeRange EMPTY = new RealTypeRange(0, null, null);

	/**
	 * The range a specifier denotes, or null when it is none of the specifiers above.
	 * @param spec the unquoted type specifier
	 * @return the range, or null
	 */
	static @Nullable RealTypeRange of(LispVal spec) {
		if (spec instanceof LispNil) {
			return EMPTY;
		}
		LispCons compound = spec instanceof LispCons cons && cons.isProperList() ? cons : null;
		if (!((compound != null ? compound.car() : spec) instanceof LispSymbol head)) {
			return null;
		}
		List<LispVal> arguments = compound == null ? List.of() : compound.toList().subList(1, compound.toList().size());
		LispVal first = arguments.isEmpty() ? LispNil.INSTANCE : arguments.get(0);
		LispVal second = arguments.size() < 2 ? LispNil.INSTANCE : arguments.get(1);
		return switch (head.standardTypeName()) {
			case "AND" -> {
				RealTypeRange meet = null;
				for (LispVal conjunct : arguments) {
					RealTypeRange range = of(conjunct);
					// Ranges of one kind alone: a bound of another kind would close on
					// its own values.
					if (range == null || meet != null && meet.kinds != range.kinds) {
						yield null;
					}
					meet = meet == null ? range : meet.meet(range);
				}
				yield meet;
			}
			case "BIT" -> integers(BigInteger.ZERO, BigInteger.ONE);
			// SBCL's, on every backend (IntegerTypeRange).
			case "FIXNUM" -> signedByte(63);
			case "BIGNUM" -> new RealTypeRange(BIGNUM, null, null);
			case "UNSIGNED-BYTE" -> integers(BigInteger.ZERO,
					first instanceof LispInteger bits ? powerOfTwo(bits.value()).subtract(BigInteger.ONE) : null);
			case "MOD" -> {
				BigInteger limit = integerOf(first);
				yield integers(BigInteger.ZERO, limit == null ? null : limit.subtract(BigInteger.ONE));
			}
			case "SIGNED-BYTE" ->
				first instanceof LispInteger bits ? signedByte(bits.value()) : new RealTypeRange(INTEGER, null, null);
			case "INTEGER" -> between(INTEGER, first, second);
			case "RATIONAL" -> between(RATIONAL, first, second);
			case "RATIO" -> new RealTypeRange(RATIO, null, null);
			case "SINGLE-FLOAT", "SHORT-FLOAT" -> between(SINGLE, first, second);
			case "FLOAT", "DOUBLE-FLOAT", "LONG-FLOAT" -> between(FLOAT, first, second);
			case "REAL" -> between(REAL, first, second);
			default -> null;
		};
	}

	/**
	 * Whether every value of this range is one of another.
	 * @param other the other range
	 * @return the answer, {@link Subtyping#UNKNOWN} only of a range of one number, which
	 * not every kind has, and of large integers under {@code bignum}
	 */
	Subtyping within(RealTypeRange other) {
		Bound low = this.kinds == INTEGER ? closed(this.lower) : this.lower;
		Bound high = this.kinds == INTEGER ? closed(this.upper) : this.upper;
		// Below 0 of no value, 0 of one.
		int width = 1;
		if (low != null && high != null) {
			width = high.negated().order(low);
			if (width == 0 && (low.open() || high.open())) {
				width = -1;
			}
		}
		if (this.kinds == 0 || width < 0) {
			return Subtyping.YES;
		}
		if ((this.kinds & ~other.kinds) == 0) {
			return Subtyping.of(keepsTo(low, other.lower) && keepsTo(high, other.upper));
		}
		if (this.kinds == INTEGER && other.kinds == BIGNUM) {
			// A wasm program's most-positive-fixnum is smaller than the type's.
			BigInteger beyond = powerOfTwo(30);
			return keepsTo(low, Bound.of(beyond)) || keepsTo(high, Bound.of(beyond.add(BigInteger.ONE)))
					? Subtyping.UNKNOWN : Subtyping.NO;
		}
		return this.kinds == INTEGER || width > 0 || other.kinds == 0 ? Subtyping.NO : Subtyping.UNKNOWN;
	}

	/**
	 * Whether every value of this range is one an enumeration lists.
	 * @param values the values it lists
	 * @return the answer, {@link Subtyping#UNKNOWN} only of a range between two bounds
	 * that holds more than integers
	 */
	Subtyping among(List<LispVal> values) {
		if (within(EMPTY) == Subtyping.YES) {
			return Subtyping.YES;
		}
		if (this.lower == null || this.upper == null) {
			return Subtyping.NO;
		}
		Bound low = closed(this.lower);
		Bound high = closed(this.upper);
		if (this.kinds != INTEGER || low == null || high == null) {
			return Subtyping.UNKNOWN;
		}
		List<BigInteger> integers = values.stream().map(RealTypeRange::integerOf).filter(Objects::nonNull).toList();
		BigInteger last = high.numerator().negate();
		for (BigInteger value = low.numerator(); value.compareTo(last) <= 0; value = value.add(BigInteger.ONE)) {
			if (!integers.contains(value)) {
				return Subtyping.NO;
			}
		}
		return Subtyping.YES;
	}

	/**
	 * Whether a ratio or a float is one of this range.
	 * @param value the number
	 * @return whether it is
	 */
	boolean holds(LispVal value) {
		double real = value instanceof LispDouble number ? number.value() : 0;
		int kind = !(value instanceof LispDouble) ? RATIO : Binary32.holds(real) ? SINGLE : FLOAT & ~SINGLE;
		if ((kind & this.kinds) == 0) {
			return false;
		}
		Bound exact = Bound.read(value);
		if (exact == null) {
			return (this.lower == null || real == Double.POSITIVE_INFINITY)
					&& (this.upper == null || real == Double.NEGATIVE_INFINITY);
		}
		return keepsTo(exact, this.lower) && keepsTo(exact.negated(), this.upper);
	}

	private RealTypeRange meet(RealTypeRange other) {
		return new RealTypeRange(this.kinds & other.kinds, keepsTo(this.lower, other.lower) ? this.lower : other.lower,
				keepsTo(this.upper, other.upper) ? this.upper : other.upper);
	}

	private static RealTypeRange integers(BigInteger least, @Nullable BigInteger greatest) {
		return new RealTypeRange(INTEGER, Bound.of(least), greatest == null ? null : Bound.of(greatest.negate()));
	}

	private static RealTypeRange signedByte(long bits) {
		BigInteger half = powerOfTwo(bits - 1);
		return integers(half.negate(), half.subtract(BigInteger.ONE));
	}

	// (ash 1 bits)
	private static BigInteger powerOfTwo(long bits) {
		return BigInteger.ONE.shiftLeft(Math.toIntExact(bits));
	}

	private static RealTypeRange between(int kinds, LispVal lower, LispVal upper) {
		Bound high = Bound.read(upper);
		return new RealTypeRange(kinds, Bound.read(lower), high == null ? null : high.negated());
	}

	/** Whether what keeps to a lower bound keeps to another. */
	private static boolean keepsTo(@Nullable Bound bound, @Nullable Bound other) {
		if (other == null) {
			return true;
		}
		if (bound == null) {
			return false;
		}
		int order = bound.order(other);
		return order > 0 || order == 0 && (bound.open() || !other.open());
	}

	/** The least integer that keeps to a lower bound, as a closed one. */
	private static @Nullable Bound closed(@Nullable Bound bound) {
		if (bound == null) {
			return null;
		}
		BigInteger[] floor = bound.numerator().divideAndRemainder(bound.denominator());
		BigInteger least = floor[1].signum() < 0 ? floor[0].subtract(BigInteger.ONE) : floor[0];
		return Bound.of(bound.open() || floor[1].signum() != 0 ? least.add(BigInteger.ONE) : least);
	}

	private static @Nullable BigInteger integerOf(LispVal value) {
		return value instanceof LispInteger small ? BigInteger.valueOf(small.value())
				: value instanceof LispBigInteger big ? big.value() : null;
	}

	/**
	 * A lower bound, the exact value of the number that states it: {@code -0.0} is 0.
	 *
	 * @param numerator its numerator
	 * @param denominator its denominator, positive
	 * @param open whether it is no value of the type itself
	 */
	record Bound(BigInteger numerator, BigInteger denominator, boolean open) {

		static Bound of(BigInteger value) {
			return new Bound(value, BigInteger.ONE, false);
		}

		/** A bound as a specifier states it, null for {@code *} and what is no bound. */
		static @Nullable Bound read(LispVal spec) {
			LispVal stated = spec instanceof LispCons list ? list.car() : spec;
			if (stated instanceof LispDouble real) {
				if (!Double.isFinite(real.value())) {
					return null;
				}
				stated = LispRatio.ofDouble(real.value());
			}
			BigInteger integer = integerOf(stated);
			boolean open = spec instanceof LispCons;
			if (integer != null) {
				return new Bound(integer, BigInteger.ONE, open);
			}
			return stated instanceof LispRatio ratio ? new Bound(ratio.numerator(), ratio.denominator(), open) : null;
		}

		Bound negated() {
			return new Bound(this.numerator.negate(), this.denominator, this.open);
		}

		/** The order of the numbers that state them. */
		int order(Bound other) {
			return this.numerator.multiply(other.denominator).compareTo(other.numerator.multiply(this.denominator));
		}

	}

}
