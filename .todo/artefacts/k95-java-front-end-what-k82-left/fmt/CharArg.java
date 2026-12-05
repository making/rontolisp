import java.util.*;

// What %c writes of each kind of argument it takes, and what it refuses.
public class CharArg {
    static String t(String control, Object... arguments) {
        try {
            String s = String.format(Locale.ROOT, control, arguments);
            StringBuilder codes = new StringBuilder();
            s.codePoints().forEach(c -> codes.append(Integer.toHexString(c)).append(' '));
            return "[" + codes.toString().trim() + "]";
        }
        catch (RuntimeException e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    public static void main(String[] args) {
        Object[] values = {(byte) -1, (byte) 0, (byte) 65, (byte) 127, (byte) -128, (short) -1, (short) 65,
            (short) 0x7fff, (short) -32768, (short) 0xD800, 0x1F600, -1, 0x110000, 0xD800, 65, 'x', '\uD800',
            1L, 1.5, true, null};
        for (Object v : values) {
            System.out.println((v == null ? "null" : v.getClass().getSimpleName() + " " + v) + " -> " + t("%c", v)
                + " " + t("%C", v) + " " + t("%3c", v) + " " + t("%-3C|", v));
        }
    }
}
