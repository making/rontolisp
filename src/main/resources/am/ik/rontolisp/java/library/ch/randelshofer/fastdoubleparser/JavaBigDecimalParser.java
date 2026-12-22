// Third-party: the names and signatures of this class are those of the class of the same
// name in FastDoubleParser 2.0.1 (MIT), Copyright (c) 2024 Werner Randelshofer, Switzerland.
// Changed: the parsing methods of the API, their bodies written for rontolisp's experimental
// Java subset. Notice: THIRD-PARTY-NOTICES.txt, "FastDoubleParser".
package ch.randelshofer.fastdoubleparser;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

// A BigDecimal of the grammar the API documentation gives: [Sign] Significand [Exponent] of
// ASCII digits, no white space. new BigDecimal answers its value. What the grammar refuses
// is "illegal syntax"; an exponent past an int either way, or a scale past one, "value
// exceeds limits" (probed on JDK 25: 1e2147483648 and 0.1e-2147483647 are refused,
// 10e2147483647 is not).
public final class JavaBigDecimalParser {

    private JavaBigDecimalParser() {
    }

    public static BigDecimal parseBigDecimal(CharSequence str) throws NumberFormatException {
        return parseBigDecimal(str, 0, str.length());
    }

    public static BigDecimal parseBigDecimal(CharSequence str, int offset, int length) throws NumberFormatException {
        checkBounds(str.length(), offset, length);
        return parsed(str.subSequence(offset, offset + length).toString());
    }

    public static BigDecimal parseBigDecimal(byte[] str) throws NumberFormatException {
        return parseBigDecimal(str, 0, str.length);
    }

    public static BigDecimal parseBigDecimal(byte[] str, int offset, int length) throws NumberFormatException {
        checkBounds(str.length, offset, length);
        return parsed(new String(str, offset, length, StandardCharsets.ISO_8859_1));
    }

    public static BigDecimal parseBigDecimal(char[] str) throws NumberFormatException {
        return parseBigDecimal(str, 0, str.length);
    }

    public static BigDecimal parseBigDecimal(char[] str, int offset, int length) throws NumberFormatException {
        checkBounds(str.length, offset, length);
        return parsed(new String(str, offset, length));
    }

    private static BigDecimal parsed(String text) {
        int n = text.length();
        int i = sign(text, 0);
        int start = i;
        i = digits(text, i);
        int integerDigits = i - start;
        int fractionDigits = 0;
        if (i < n && text.charAt(i) == '.') {
            start = ++i;
            i = digits(text, i);
            fractionDigits = i - start;
        }
        if (integerDigits + fractionDigits == 0) {
            throw new NumberFormatException("illegal syntax");
        }
        long exponent = 0;
        if (i < n && (text.charAt(i) == 'e' || text.charAt(i) == 'E')) {
            boolean negative = i + 1 < n && text.charAt(i + 1) == '-';
            start = sign(text, i + 1);
            i = digits(text, start);
            if (i == start) {
                throw new NumberFormatException("illegal syntax");
            }
            for (int k = start; k < i; k++) {
                // past an int's range it stays past it
                exponent = Math.min(exponent * 10 + (text.charAt(k) - '0'), 1L << 32);
            }
            if (negative) {
                exponent = -exponent;
            }
        }
        if (i != n) {
            throw new NumberFormatException("illegal syntax");
        }
        long scale = fractionDigits - exponent;
        if (Math.abs(exponent) > Integer.MAX_VALUE || scale > Integer.MAX_VALUE || scale < Integer.MIN_VALUE) {
            throw new NumberFormatException("value exceeds limits");
        }
        return new BigDecimal(text);
    }

    private static int sign(String text, int i) {
        return i < text.length() && (text.charAt(i) == '+' || text.charAt(i) == '-') ? i + 1 : i;
    }

    private static int digits(String text, int i) {
        while (i < text.length() && text.charAt(i) >= '0' && text.charAt(i) <= '9') {
            i++;
        }
        return i;
    }

    // a FastDoubleParser's words (probed)
    private static void checkBounds(int size, int offset, int length) {
        if (offset < 0 || length < 0 || length > size - offset) {
            throw new IllegalArgumentException("offset < 0 or length > str.length");
        }
    }
}
