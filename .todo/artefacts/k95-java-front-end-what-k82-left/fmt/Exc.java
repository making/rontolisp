import java.util.*;

// The public members of the format exceptions a parse raises.
public class Exc {
    interface Made {
        Object make();
    }

    static void t(String what, Made made) {
        try {
            Object o = made.make();
            if (o instanceof Throwable e) {
                System.out.println(what + " -> " + e + " | " + e.getMessage() + " | " + e.getLocalizedMessage()
                    + " | " + (e instanceof IllegalFormatException) + " " + (e instanceof IllegalArgumentException));
            } else {
                System.out.println(what + " -> " + o);
            }
        } catch (RuntimeException e) {
            System.out.println(what + " -> threw " + e);
        }
    }

    public static void main(String[] args) {
        t("dup x", () -> new DuplicateFormatFlagsException("x"));
        t("dup flags", () -> new DuplicateFormatFlagsException("-+").getFlags());
        t("dup empty", () -> new DuplicateFormatFlagsException(""));
        t("dup null", () -> new DuplicateFormatFlagsException(null));
        t("width 5", () -> new IllegalFormatWidthException(5));
        t("width -5", () -> new IllegalFormatWidthException(-5));
        t("width get", () -> new IllegalFormatWidthException(7).getWidth());
        t("cp -1", () -> new IllegalFormatCodePointException(-1));
        t("cp 0x110000", () -> new IllegalFormatCodePointException(0x110000));
        t("cp 65", () -> new IllegalFormatCodePointException(65));
        t("cp get", () -> new IllegalFormatCodePointException(-2).getCodePoint());
        t("prec -1", () -> new IllegalFormatPrecisionException(-1));
        t("flags null", () -> new IllegalFormatFlagsException(null));
        t("mfw null", () -> new MissingFormatWidthException(null));
        t("ufc null", () -> new UnknownFormatConversionException(null));
        t("ufc q", () -> new UnknownFormatConversionException("q"));
        t("ufc get", () -> new UnknownFormatConversionException("q").getConversion());
        try {
            String.format("%0$s", 1);
        } catch (IllegalFormatException e) {
            System.out.println(e.getClass().getName() + " " + e.getClass().getSimpleName() + " " + e.getMessage()
                + " " + java.lang.reflect.Modifier.toString(e.getClass().getModifiers()));
        }
        try {
            String.format("%99999999999$s", 1);
        } catch (IllegalFormatException e) {
            System.out.println(e.getClass().getName() + " " + e.getMessage());
        }
        try {
            String.format("%++s", 1);
        } catch (DuplicateFormatFlagsException e) {
            System.out.println(e.getFlags() + " " + e.getMessage());
        }
        try {
            String.format("%99999999999s", 1);
        } catch (IllegalFormatWidthException e) {
            System.out.println(e.getWidth() + " " + e.getMessage());
        }
        try {
            String.format("%c", -5);
        } catch (IllegalFormatCodePointException e) {
            System.out.println(e.getCodePoint() + " " + e.getMessage());
        }
    }
}
