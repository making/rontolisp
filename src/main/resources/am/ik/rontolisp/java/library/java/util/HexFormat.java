// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

import java.io.IOException;
import java.io.UncheckedIOException;
import rontolisp.internal.Cold;

// As the API specification states it; where it leaves the words open, a JDK 25's (probed):
// the refusals' messages, toString, hashCode (that of Objects.hash of the delimiter, the
// prefix, the suffix and the case), a text of values with affixes refused for its length
// before any value is read, then where it first departs from an affix ("found", "expected",
// the index and the first character that differs).
public final class HexFormat {

    private static final String LOWER = "0123456789abcdef";

    private static final String UPPER = "0123456789ABCDEF";

    private final String delimiter;

    private final String prefix;

    private final String suffix;

    private final boolean uppercase;

    private HexFormat(String delimiter, String prefix, String suffix, boolean uppercase) {
        this.delimiter = Objects.requireNonNull(delimiter, "delimiter");
        this.prefix = Objects.requireNonNull(prefix, "prefix");
        this.suffix = Objects.requireNonNull(suffix, "suffix");
        this.uppercase = uppercase;
    }

    public static HexFormat of() {
        return new HexFormat("", "", "", false);
    }

    public static HexFormat ofDelimiter(String delimiter) {
        return new HexFormat(delimiter, "", "", false);
    }

    public HexFormat withDelimiter(String delimiter) {
        return new HexFormat(delimiter, this.prefix, this.suffix, this.uppercase);
    }

    public HexFormat withPrefix(String prefix) {
        return new HexFormat(this.delimiter, prefix, this.suffix, this.uppercase);
    }

    public HexFormat withSuffix(String suffix) {
        return new HexFormat(this.delimiter, this.prefix, suffix, this.uppercase);
    }

    public HexFormat withUpperCase() {
        return new HexFormat(this.delimiter, this.prefix, this.suffix, true);
    }

    public HexFormat withLowerCase() {
        return new HexFormat(this.delimiter, this.prefix, this.suffix, false);
    }

    public String delimiter() {
        return delimiter;
    }

    public String prefix() {
        return prefix;
    }

    public String suffix() {
        return suffix;
    }

    public boolean isUpperCase() {
        return uppercase;
    }

    public String formatHex(byte[] bytes) {
        return formatHex(bytes, 0, bytes.length);
    }

    public String formatHex(byte[] bytes, int fromIndex, int toIndex) {
        return formatHex(new StringBuilder(), bytes, fromIndex, toIndex).toString();
    }

    public <A extends Appendable> A formatHex(A out, byte[] bytes) {
        return formatHex(out, bytes, 0, bytes.length);
    }

    public <A extends Appendable> A formatHex(A out, byte[] bytes, int fromIndex, int toIndex) {
        Objects.requireNonNull(out, "out");
        Objects.checkFromToIndex(fromIndex, toIndex, bytes.length);
        try {
            for (int i = fromIndex; i < toIndex; i++) {
                if (i > fromIndex) {
                    out.append(delimiter);
                }
                out.append(prefix);
                out.append(toHighHexDigit(bytes[i]));
                out.append(toLowHexDigit(bytes[i]));
                out.append(suffix);
            }
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex.getMessage(), ex);
        }
        return out;
    }

    public byte[] parseHex(CharSequence string) {
        return parseHex(string, 0, string.length());
    }

    public byte[] parseHex(CharSequence string, int fromIndex, int toIndex) {
        Objects.checkFromToIndex(fromIndex, toIndex, string.length());
        return parsed(string.subSequence(fromIndex, toIndex).toString());
    }

    public byte[] parseHex(char[] chars, int fromIndex, int toIndex) {
        Objects.checkFromToIndex(fromIndex, toIndex, chars.length);
        return parsed(new String(chars, fromIndex, toIndex - fromIndex));
    }

    private byte[] parsed(String text) {
        int length = text.length();
        if (delimiter.isEmpty() && prefix.isEmpty() && suffix.isEmpty()) {
            if (length % 2 != 0) {
                throw new IllegalArgumentException("string length not even: " + length);
            }
            byte[] bytes = new byte[length / 2];
            for (int i = 0; i < bytes.length; i++) {
                bytes[i] = (byte) (fromHexDigit(text.charAt(2 * i)) << 4 | fromHexDigit(text.charAt(2 * i + 1)));
            }
            return bytes;
        }
        if (length == 0) {
            return new byte[0];
        }
        int value = prefix.length() + 2 + suffix.length();
        int stride = value + delimiter.length();
        if (length < value || (length - value) % stride != 0) {
            throw new IllegalArgumentException(
                    "extra or missing delimiters or values consisting of prefix, two hexadecimal digits, and suffix");
        }
        byte[] bytes = new byte[(length - value) / stride + 1];
        String between = suffix + delimiter + prefix;
        expect(text, 0, prefix);
        int at = prefix.length();
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) (fromHexDigit(text.charAt(at)) << 4 | fromHexDigit(text.charAt(at + 1)));
            at += 2;
            String next = i + 1 < bytes.length ? between : suffix;
            expect(text, at, next);
            at += next.length();
        }
        return bytes;
    }

    private static void expect(String text, int at, String expected) {
        for (int i = 0; i < expected.length(); i++) {
            char found = text.charAt(at + i);
            if (found != expected.charAt(i)) {
                throw new IllegalArgumentException("found: \"" + text.substring(at, at + expected.length())
                        + "\", expected: \"" + expected + "\", index: " + at + " ch: " + (int) found);
            }
        }
    }

    public char toLowHexDigit(int value) {
        return (uppercase ? UPPER : LOWER).charAt(value & 0xf);
    }

    public char toHighHexDigit(int value) {
        return (uppercase ? UPPER : LOWER).charAt(value >> 4 & 0xf);
    }

    public <A extends Appendable> A toHexDigits(A out, byte value) {
        Objects.requireNonNull(out, "out");
        try {
            out.append(toHighHexDigit(value));
            out.append(toLowHexDigit(value));
        }
        catch (IOException ex) {
            throw new UncheckedIOException(ex.getMessage(), ex);
        }
        return out;
    }

    public String toHexDigits(byte value) {
        return toHexDigits(value, 2);
    }

    public String toHexDigits(char value) {
        return toHexDigits(value, 4);
    }

    public String toHexDigits(short value) {
        return toHexDigits(value, 4);
    }

    public String toHexDigits(int value) {
        return toHexDigits(value, 8);
    }

    public String toHexDigits(long value) {
        return toHexDigits(value, 16);
    }

    public String toHexDigits(long value, int digits) {
        if (digits < 0 || digits > 16) {
            throw new IllegalArgumentException("number of digits: " + digits);
        }
        char[] chars = new char[digits];
        for (int i = digits - 1; i >= 0; i--) {
            chars[i] = toLowHexDigit((int) value);
            value >>>= 4;
        }
        return new String(chars);
    }

    public static boolean isHexDigit(int ch) {
        return ch >= '0' && ch <= '9' || ch >= 'a' && ch <= 'f' || ch >= 'A' && ch <= 'F';
    }

    public static int fromHexDigit(int ch) {
        if (ch >= '0' && ch <= '9') {
            return ch - '0';
        }
        if (ch >= 'a' && ch <= 'f') {
            return ch - 'a' + 10;
        }
        if (ch >= 'A' && ch <= 'F') {
            return ch - 'A' + 10;
        }
        throw new NumberFormatException("not a hexadecimal digit: \"" + (char) ch + "\" = " + ch);
    }

    public static int fromHexDigits(CharSequence string) {
        return fromHexDigits(string, 0, string.length());
    }

    public static int fromHexDigits(CharSequence string, int fromIndex, int toIndex) {
        Objects.checkFromToIndex(fromIndex, toIndex, string.length());
        if (toIndex - fromIndex > 8) {
            throw new IllegalArgumentException("string length greater than 8: " + (toIndex - fromIndex));
        }
        int value = 0;
        for (int i = fromIndex; i < toIndex; i++) {
            value = value << 4 | fromHexDigit(string.charAt(i));
        }
        return value;
    }

    public static long fromHexDigitsToLong(CharSequence string) {
        return fromHexDigitsToLong(string, 0, string.length());
    }

    public static long fromHexDigitsToLong(CharSequence string, int fromIndex, int toIndex) {
        Objects.checkFromToIndex(fromIndex, toIndex, string.length());
        if (toIndex - fromIndex > 16) {
            throw new IllegalArgumentException("string length greater than 16: " + (toIndex - fromIndex));
        }
        long value = 0;
        for (int i = fromIndex; i < toIndex; i++) {
            value = value << 4 | fromHexDigit(string.charAt(i));
        }
        return value;
    }

    @Cold
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null || getClass() != o.getClass()) {
            return false;
        }
        HexFormat other = (HexFormat) o;
        return uppercase == other.uppercase && delimiter.equals(other.delimiter) && prefix.equals(other.prefix)
                && suffix.equals(other.suffix);
    }

    @Cold
    public int hashCode() {
        return Objects.hash(delimiter, prefix, suffix, uppercase);
    }

    @Cold
    public String toString() {
        return "uppercase: " + uppercase + ", delimiter: \"" + delimiter + "\", prefix: \"" + prefix
                + "\", suffix: \"" + suffix + "\"";
    }
}
