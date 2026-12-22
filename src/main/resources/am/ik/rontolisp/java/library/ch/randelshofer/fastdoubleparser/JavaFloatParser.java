// Third-party: the names and signatures of this class are those of the class of the same
// name in FastDoubleParser 2.0.1 (MIT), Copyright (c) 2024 Werner Randelshofer, Switzerland.
// Changed: the parsing methods of the API, their bodies written for rontolisp's experimental
// Java subset. Notice: THIRD-PARTY-NOTICES.txt, "FastDoubleParser".
package ch.randelshofer.fastdoubleparser;

import java.nio.charset.StandardCharsets;

// A float of a FloatingPointLiteral, the syntax of Float.valueOf (the API documentation):
// the JDK's parser answers its value, a refusal as JavaDoubleParser's.
public final class JavaFloatParser {

    private JavaFloatParser() {
    }

    public static float parseFloat(CharSequence str) throws NumberFormatException {
        return parseFloat(str, 0, str.length());
    }

    public static float parseFloat(CharSequence str, int offset, int length) throws NumberFormatException {
        checkBounds(str.length(), offset, length);
        return parsed(str.subSequence(offset, offset + length).toString());
    }

    public static float parseFloat(byte[] str) throws NumberFormatException {
        return parseFloat(str, 0, str.length);
    }

    public static float parseFloat(byte[] str, int offset, int length) throws NumberFormatException {
        checkBounds(str.length, offset, length);
        return parsed(new String(str, offset, length, StandardCharsets.ISO_8859_1));
    }

    public static float parseFloat(char[] str) throws NumberFormatException {
        return parseFloat(str, 0, str.length);
    }

    public static float parseFloat(char[] str, int offset, int length) throws NumberFormatException {
        checkBounds(str.length, offset, length);
        return parsed(new String(str, offset, length));
    }

    private static float parsed(String text) {
        try {
            return Float.parseFloat(text);
        }
        catch (NumberFormatException e) {
            throw new NumberFormatException("illegal syntax");
        }
    }

    // a FastDoubleParser's words (probed)
    private static void checkBounds(int size, int offset, int length) {
        if (offset < 0 || length < 0 || length > size - offset) {
            throw new IllegalArgumentException("offset < 0 or length > str.length");
        }
    }
}
