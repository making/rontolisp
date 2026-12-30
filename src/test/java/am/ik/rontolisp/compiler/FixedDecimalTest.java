package am.ik.rontolisp.compiler;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The {@code %fixed-decimal} contract. Every assertion here is a rendering the JVM
 * ({@code _fixdec}) and WASM ({@code _fixed_dec}) emissions have to reproduce exactly --
 * a change to any of them is a cross-backend change, not a local one.
 */
class FixedDecimalTest {

	@Test
	void rendersTheRequestedNumberOfFractionalDigits() {
		assertThat(FixedDecimal.render(3.141591653589774, 15, 1, false)).isEqualTo("3.141591653589774");
		assertThat(FixedDecimal.render(3.14159, 2, 1, false)).isEqualTo("3.14");
		assertThat(FixedDecimal.render(2.5, 0, 1, false)).isEqualTo("2.");
		assertThat(FixedDecimal.render(100.0, 2, 1, false)).isEqualTo("100.00");
	}

	@Test
	void padsTheIntegerPartToTheRequestedWidth() {
		assertThat(FixedDecimal.render(-0.5, 2, 3, false)).isEqualTo("-000.50");
		assertThat(FixedDecimal.render(7.0, 2, 4, false)).isEqualTo("0007.00");
		// intDigits 0 is an integer part only where the value has one.
		assertThat(FixedDecimal.render(0.5, 2, 0, false)).isEqualTo(".50");
		assertThat(FixedDecimal.render(-0.001, 1, 0, false)).isEqualTo("-.0");
		assertThat(FixedDecimal.render(0.0, 0, 0, true)).isEqualTo("+.");
		assertThat(FixedDecimal.render(99.99, 0, 0, false)).isEqualTo("100.");
	}

	@Test
	void roundsHalfToEvenLikeRound() {
		assertThat(FixedDecimal.render(0.25, 1, 1, false)).isEqualTo("0.2");
		assertThat(FixedDecimal.render(0.75, 1, 1, false)).isEqualTo("0.8");
		// 1.005 is below its decimal spelling in binary, so it rounds DOWN -- the same
		// answer the scale-and-round expansion gave.
		assertThat(FixedDecimal.render(1.005, 2, 1, false)).isEqualTo("1.00");
	}

	@Test
	void signsTheValueAndHonoursTheExplicitPlus() {
		assertThat(FixedDecimal.render(-1.005, 2, 1, false)).isEqualTo("-1.00");
		assertThat(FixedDecimal.render(3.14159, 2, 1, true)).isEqualTo("+3.14");
		assertThat(FixedDecimal.render(-3.14159, 2, 1, true)).isEqualTo("-3.14");
		// A negative that rounds to zero keeps its sign; -0.0 does not have one, since
		// the test is `value < 0.0`.
		assertThat(FixedDecimal.render(-0.4, 0, 1, false)).isEqualTo("-0.");
		assertThat(FixedDecimal.render(-0.0, 2, 1, false)).isEqualTo("0.00");
		assertThat(FixedDecimal.render(0.0, 2, 1, false)).isEqualTo("0.00");
	}

	@Test
	void printsTheShortestDigitsWhereTheScaledMagnitudeLeavesTheSignedSixtyFourBitRange() {
		// Past 2^53, where x * 10^d stops being exact to the unit (and past 2^63 a long
		// cannot hold it), the digits are the shortest that read back as the value (the
		// float printer's), padded with zeros -- SBCL 2.2.9's answers. None of them is
		// past the d fractional places there, so nothing rounds.
		assertThat(FixedDecimal.render(1e30, 2, 1, false)).isEqualTo("1000000000000000000000000000000.00");
		assertThat(FixedDecimal.render(-1e30, 0, 1, false)).isEqualTo("-1000000000000000000000000000000.");
		assertThat(FixedDecimal.render(3.14159, 25, 1, false)).isEqualTo("3.1415900000000000000000000");
		assertThat(FixedDecimal.render(1e15, 5, 1, false)).isEqualTo("1000000000000000.00000");
		assertThat(FixedDecimal.render(123456789012345.67, 3, 1, false)).isEqualTo("123456789012345.670");
		assertThat(FixedDecimal.render(123456789012345.67, 2, 1, false)).isEqualTo("123456789012345.67");
		assertThat(FixedDecimal.render(95000000000000.33, 2, 1, false)).isEqualTo("95000000000000.33");
		// x * 10^d overflowing to an infinity is still a finite value with digits.
		assertThat(FixedDecimal.render(1e300, 10, 1, false)).isEqualTo("1" + "0".repeat(300) + "." + "0".repeat(10));
		// An infinity has no digits and still saturates.
		assertThat(FixedDecimal.render(Double.POSITIVE_INFINITY, 0, 1, false)).isEqualTo("9223372036854775807.");
	}

	@Test
	void theOtherRuleRoundsTheShortestDigitsHalfUp() {
		// %shortest-decimal, _shortdec and _shortest_dec.
		assertThat(FixedDecimal.shortest(0.25, 1)).isEqualTo("0.3");
		assertThat(FixedDecimal.shortest(1.005, 2)).isEqualTo("1.01");
		assertThat(FixedDecimal.shortest(2.5, 0)).isEqualTo("3");
		assertThat(FixedDecimal.shortest(1e21, 2)).isEqualTo("1" + "0".repeat(21) + ".00");
		assertThat(FixedDecimal.shortest(-0.0, 1)).isEqualTo("-0.0");
		assertThat(FixedDecimal.shortest(-0.001, 2)).isEqualTo("-0.00");
		assertThat(FixedDecimal.shortest(-Double.NaN, 2)).isEqualTo("NaN");
		assertThat(FixedDecimal.shortest(Double.NEGATIVE_INFINITY, 2)).isEqualTo("-Infinity");
		// %shortest-scientific and %shortest-general: a carry moves the exponent, and
		// the form is the rounded number's
		assertThat(FixedDecimal.scientific(9.995, 2)).isEqualTo("1.00e+01");
		assertThat(FixedDecimal.scientific(-0.0, 0)).isEqualTo("-0e+00");
		assertThat(FixedDecimal.scientific(-1.5e-300, 1)).isEqualTo("-1.5e-300");
		assertThat(FixedDecimal.general(0.00009999995, 5)).isEqualTo("0.000100000");
		assertThat(FixedDecimal.general(0.00009999994, 5)).isEqualTo("9.99999e-05");
		assertThat(FixedDecimal.general(999999.5, 5)).isEqualTo("1.00000e+06");
		assertThat(FixedDecimal.general(Double.NaN, 5)).isEqualTo("NaN");
	}

	@Test
	void aNanRendersAsZeroBecauseTheTruncationYieldsZero() {
		assertThat(FixedDecimal.render(Double.NaN, 2, 1, false)).isEqualTo("0.00");
	}

	@Test
	void clampsTheDigitCountsSoNoBackendCanBeAskedForAnUnboundedBuffer() {
		assertThat(FixedDecimal.render(1.5, -3, 1, false)).isEqualTo("2.");
		assertThat(FixedDecimal.render(1.5, 1, -3, false)).isEqualTo("1.5");
		assertThat(FixedDecimal.render(0.5, 1, -3, false)).isEqualTo(".5");
		assertThat(FixedDecimal.render(1.5, FixedDecimal.MAX_DIGITS + 99, 1, false))
			.hasSize(FixedDecimal.MAX_DIGITS + 2);
	}

}
