// Third-party: the names and signatures of this class are those of the class of the same
// name in FastDoubleParser 2.0.1 (MIT), Copyright (c) 2024 Werner Randelshofer, Switzerland.
// Changed: the parsing methods of the API, their bodies written for rontolisp's experimental
// Java subset. Notice: THIRD-PARTY-NOTICES.txt, "FastDoubleParser".
package ch.randelshofer.fastdoubleparser;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;

// A BigInteger of [Sign] Digits, the syntax of new BigInteger(String, int) (the API
// documentation); new BigInteger answers its value. As FastDoubleParser answers (probed on
// JDK 25): the first character is read before anything is asked of the text (an empty one
// throws the index's exception); in radix 10 and 16 only ASCII digits, the rest "illegal
// syntax", and an empty part of a longer text is zero; another radix is new BigInteger's
// own, its refusals' words too.
public final class JavaBigIntegerParser {

    private JavaBigIntegerParser() {
    }

    public static BigInteger parseBigInteger(CharSequence str) {
        return parseBigInteger(str, 0, str.length(), 10);
    }

    public static BigInteger parseBigInteger(CharSequence str, int radix) {
        return parseBigInteger(str, 0, str.length(), radix);
    }

    public static BigInteger parseBigInteger(CharSequence str, int offset, int length) {
        return parseBigInteger(str, offset, length, 10);
    }

    public static BigInteger parseBigInteger(CharSequence str, int offset, int length, int radix) {
        checkBounds(str.length(), offset, length);
        str.charAt(offset);
        return parsed(str.subSequence(offset, offset + length).toString(), radix);
    }

    public static BigInteger parseBigInteger(byte[] str) {
        return parseBigInteger(str, 0, str.length, 10);
    }

    public static BigInteger parseBigInteger(byte[] str, int radix) {
        return parseBigInteger(str, 0, str.length, radix);
    }

    public static BigInteger parseBigInteger(byte[] str, int offset, int length) {
        return parseBigInteger(str, offset, length, 10);
    }

    public static BigInteger parseBigInteger(byte[] str, int offset, int length, int radix) {
        checkBounds(str.length, offset, length);
        byte first = str[offset];
        return parsed(new String(str, offset, length, StandardCharsets.ISO_8859_1), radix);
    }

    public static BigInteger parseBigInteger(char[] str) {
        return parseBigInteger(str, 0, str.length, 10);
    }

    public static BigInteger parseBigInteger(char[] str, int radix) {
        return parseBigInteger(str, 0, str.length, radix);
    }

    public static BigInteger parseBigInteger(char[] str, int offset, int length) {
        return parseBigInteger(str, offset, length, 10);
    }

    public static BigInteger parseBigInteger(char[] str, int offset, int length, int radix) {
        checkBounds(str.length, offset, length);
        char first = str[offset];
        return parsed(new String(str, offset, length), radix);
    }

    private static BigInteger parsed(String text, int radix) {
        if (radix != 10 && radix != 16) {
            return new BigInteger(text, radix);
        }
        int n = text.length();
        int i = n > 0 && (text.charAt(0) == '+' || text.charAt(0) == '-') ? 1 : 0;
        if (i == 1 && n == 1) {
            throw new NumberFormatException("illegal syntax");
        }
        for (int k = i; k < n; k++) {
            char c = text.charAt(k);
            boolean digit = c >= '0' && c <= '9'
                    || radix == 16 && (c >= 'a' && c <= 'f' || c >= 'A' && c <= 'F');
            if (!digit) {
                throw new NumberFormatException("illegal syntax");
            }
        }
        return n == 0 ? BigInteger.ZERO : new BigInteger(text, radix);
    }

    // a FastDoubleParser's words (probed)
    private static void checkBounds(int size, int offset, int length) {
        if (offset < 0 || length < 0 || length > size - offset) {
            throw new IllegalArgumentException("offset < 0 or length > str.length");
        }
    }
}
