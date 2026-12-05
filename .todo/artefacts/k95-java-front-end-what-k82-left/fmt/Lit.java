import java.util.*;

// Controls written as constants: a JDK refuses them before it writes anything, and
// refuses an argument as it reaches it.
public class Lit {
    static int calls;

    static int next() {
        calls++;
        return calls;
    }

    static class P { }

    public static void main(String[] args) {
        try {
            System.out.println(String.format("%.2d", next()));
        } catch (IllegalFormatPrecisionException e) {
            System.out.println(e + " " + e.getPrecision() + " " + calls);
        }
        StringBuilder out = new StringBuilder();
        Formatter f = new Formatter(out);
        try {
            f.format("a%sb%-dc", 1, 2);
        } catch (MissingFormatWidthException e) {
            System.out.println("[" + out + "] " + e.getFormatSpecifier());
        }
        try {
            f.format("x%sy%++dz", 1, 2);
        } catch (DuplicateFormatFlagsException e) {
            System.out.println("[" + out + "] " + e.getFlags() + " " + e.getMessage());
        }
        try {
            f.format("x%sy%2$#sz", 1, "two");
        } catch (FormatFlagsConversionMismatchException e) {
            System.out.println("[" + out + "] " + e.getFlags() + " " + e.getConversion());
        }
        try {
            System.out.printf("%s %(x%n", "a", 5);
        } catch (FormatFlagsConversionMismatchException e) {
            System.out.println(e.getMessage());
        }
        try {
            System.out.printf("%c%n", -1);
        } catch (IllegalFormatCodePointException e) {
            System.out.println(e.getMessage() + " " + e.getCodePoint());
        }
        System.out.printf("%c%c|%#08x|%#08X|%#8o|%(x%n", (byte) 65, (short) 66, 255, 255, 8, new java.math.BigInteger("-5"));
        try {
            System.out.printf("%d%n", new P());
        } catch (IllegalFormatConversionException e) {
            System.out.println(e.getMessage() + " " + e.getConversion());
        }
        try {
            String.format("%2$-9s", "a");
        } catch (MissingFormatArgumentException e) {
            System.out.println(e.getMessage() + " " + e.getFormatSpecifier());
        }
        try {
            String.format("%0$s", "a");
        } catch (IllegalFormatException e) {
            System.out.println(e.getClass().getName() + ": " + e.getMessage());
        }
        try {
            String.format("%5n");
        } catch (IllegalFormatWidthException e) {
            System.out.println(e.getWidth() + " " + e.getMessage());
        }
        try {
            String.format("%q");
        } catch (UnknownFormatConversionException e) {
            System.out.println(e.getConversion() + " " + e.getMessage());
        }
        try {
            String.format("%<n");
        } catch (IllegalFormatFlagsException e) {
            System.out.println(e.getFlags() + " " + e.getMessage());
        }
        UnknownFormatConversionException made = new UnknownFormatConversionException("w");
        System.out.println(made.getMessage() + " " + made.getConversion() + " " + new DuplicateFormatFlagsException("-+").getMessage()
            + " " + new IllegalFormatWidthException(3).getMessage() + " " + new IllegalFormatCodePointException(0x110000).getMessage());
    }
}
