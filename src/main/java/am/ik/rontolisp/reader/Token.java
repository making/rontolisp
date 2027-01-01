package am.ik.rontolisp.reader;

import am.ik.rontolisp.FloatWidth;
import am.ik.rontolisp.LispVal;

/**
 * Token types produced by the lexer.
 */
public sealed interface Token {

	/** Left parenthesis token. */
	record LeftParen() implements Token {
	}

	/** Right parenthesis token. */
	record RightParen() implements Token {
	}

	/** Quote ({@code '}) token. */
	record Quote() implements Token {
	}

	/** Function quote ({@code #'}) token. */
	record FunctionQuote() implements Token {
	}

	/** Backquote ({@code `}) token. */
	record Backquote() implements Token {
	}

	/** Unquote ({@code ,}) token; only valid inside a backquote template. */
	record Unquote() implements Token {
	}

	/** Unquote-splicing ({@code ,@}) token; only valid inside a backquote template. */
	record UnquoteSplicing() implements Token {
	}

	/**
	 * Vector literal open ({@code #(} / {@code #n(}) token; closed by a
	 * {@link RightParen}.
	 *
	 * @param length the length {@code #n(} gives, which fewer elements fill by repeating
	 * the last one (CLHS 2.4.8.3), or -1 for {@code #(}
	 */
	record VectorOpen(int length) implements Token {

		/** A vector as long as its elements. */
		VectorOpen() {
			this(-1);
		}

	}

	/**
	 * Sharp-L ({@code #L} / {@code #nL}) token: iterate's numbered-argument lambda
	 * abbreviation, which the reader lowers over the datum that follows.
	 *
	 * @param nArgs the explicit argument count of {@code #nL}, or -1 for a bare
	 * {@code #L} (the count is then the highest {@code !n} the body mentions)
	 */
	record SharpL(int nArgs) implements Token {
	}

	/**
	 * Structure literal open ({@code #S(} / {@code #s(}) token; closed by the matching
	 * {@link RightParen}. The contents are the type name followed by alternating slot
	 * names and values, read as data.
	 */
	record StructOpen() implements Token {
	}

	/**
	 * Complex literal open ({@code #C(} / {@code #c(}) token; closed by the matching
	 * {@link RightParen}. The contents are exactly two real numbers, read as data and
	 * folded into the canonical complex (or demoted real) value.
	 */
	record SharpC() implements Token {
	}

	/**
	 * Pathname literal open ({@code #P"} / {@code #p"}) token: the {@link StringToken}
	 * that follows is the namestring, and the reader builds the pathname value (a
	 * {@code LispInstance} over the fixed {@code LispLayout.PATHNAME}) from it. Only
	 * {@code #P} directly followed by a string is the dispatch; {@code #PFOO} stays a
	 * symbol.
	 */
	record PathnameOpen() implements Token {
	}

	/**
	 * Rank-n array literal open ({@code #nA(}) token; closed by the {@link RightParen}
	 * matching the opening parenthesis.
	 *
	 * @param rank the array rank (the digits between {@code #} and {@code A})
	 */
	record ArrayOpen(int rank) implements Token {
	}

	/**
	 * A {@code #nA} or a {@code #P} whose object is not spelled as the list or the string
	 * it mostly is: the next datum is the contents of the array, or the namestring.
	 *
	 * @param rank the array rank, or -1 for a pathname
	 */
	record BuiltFrom(int rank) implements Token {
	}

	/**
	 * Reader-label definition ({@code #n=}) token: the next datum is recorded under the
	 * label, and a {@code #n#} INSIDE that datum refers to it, which is what makes a
	 * circular structure readable.
	 *
	 * @param label the label, as the decimal digits were written with leading zeros
	 * dropped -- a STRING and not an {@code int} because CLHS 2.4.8.3 puts no bound on
	 * the digit count ({@code #123456789123456789=} is a valid label)
	 */
	record LabelDef(String label) implements Token {
	}

	/**
	 * Reader-label reference ({@code #n#}) token: stands for the datum recorded by the
	 * matching {@link LabelDef}.
	 *
	 * @param label the label, spelled as in {@link LabelDef}
	 */
	record LabelRef(String label) implements Token {
	}

	/**
	 * Bit-vector literal token ({@code #*1010}): the bits follow {@code #*} directly,
	 * {@code #*} alone is the empty bit vector. Read into the general vector holding the
	 * integers 0/1 (rontolisp has no packed bit representation).
	 *
	 * @param bits the literal's 0/1 digits, in order
	 */
	record BitVectorToken(String bits) implements Token {
	}

	/**
	 * Packed float-array literal open token: {@code #f(} for the single-float width
	 * ({@code single}) and {@code #d(} for the double-float width; closed by the
	 * {@link RightParen} matching the opening parenthesis. The rank is inferred from the
	 * nesting depth of the contents at read time.
	 *
	 * @param width which packed float width the literal opens -- an
	 * {@link am.ik.rontolisp.FloatWidth} rather than a boolean, so reading a width off a
	 * literal is an exhaustive {@code switch} and a fourth width has to be answered
	 * rather than falling into the double-float arm
	 */
	record FloatArrayOpen(FloatWidth width) implements Token {
	}

	/**
	 * Packed integer-vector literal open token ({@code #8@(} / {@code #16@(} /
	 * {@code #32@(} -- ironclad's array-reader dispatch syntax); closed by the
	 * {@link RightParen} matching the opening parenthesis. Read into a rank-1
	 * {@code LispIntVector} of the given element width; any other width reads as a plain
	 * {@code #(...)} vector.
	 *
	 * @param width the element width in bits (8, 16 or 32)
	 */
	record IntVectorOpen(int width) implements Token {
	}

	/**
	 * Integer number token.
	 *
	 * @param value the integer value
	 */
	record NumberToken(long value) implements Token {
	}

	/**
	 * Arbitrary-precision integer token, produced when an integer literal does not fit in
	 * a {@code long}.
	 *
	 * @param value the big integer value
	 */
	record BigIntegerToken(java.math.BigInteger value) implements Token {
	}

	/**
	 * Ratio literal token (e.g., {@code 1/3}).
	 *
	 * @param numerator the numerator
	 * @param denominator the denominator
	 */
	record RatioToken(java.math.BigInteger numerator, java.math.BigInteger denominator) implements Token {
	}

	/**
	 * Floating-point number token.
	 *
	 * @param value the double value
	 * @param doubleSpelled whether its exponent marker spells a double
	 * ({@link am.ik.rontolisp.LispDouble#doubleSpelled})
	 */
	record DoubleToken(double value, boolean doubleSpelled) implements Token {

		/**
		 * A float token no marker spells as a double.
		 * @param value the double value
		 */
		DoubleToken(double value) {
			this(value, false);
		}

	}

	/**
	 * Symbol token.
	 *
	 * @param name the symbol name
	 */
	record SymbolToken(String name) implements Token {
	}

	/**
	 * String literal token.
	 *
	 * @param value the string content
	 */
	record StringToken(String value) implements Token {
	}

	/**
	 * Character literal token (e.g., {@code #\a}, {@code #\Space}).
	 *
	 * @param codePoint the Unicode code point of the character
	 */
	record CharToken(int codePoint) implements Token {
	}

	/** Dot ({@code .}) token. */
	record Dot() implements Token {
	}

	/** End-of-file token. */
	record Eof() implements Token {
	}

	/**
	 * The datum a reader macro function answered ({@link ReadSyntax}): it reads as
	 * itself.
	 *
	 * @param value the datum
	 */
	record Datum(LispVal value) implements Token {
	}

}
