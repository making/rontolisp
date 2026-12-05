import java.math.BigInteger;
import java.util.*;

// The flags %o and %x refuse of an argument of a fixed width, which they take of a
// BigInteger, and where that refusal stands among the others.
public class IntFlags {
    static String t(String control, Object... arguments) {
        StringBuilder out = new StringBuilder();
        try (Formatter f = new Formatter(out, Locale.ROOT)) {
            f.format(control, arguments);
            return "[" + out + "]";
        }
        catch (RuntimeException e) {
            return "[" + out + "] " + e.getClass().getName() + ": " + e.getMessage();
        }
    }

    public static void main(String[] args) {
        String flags = "-#+ 0,(";
        Object[] values = {5, -5, 5L, (byte) 5, (short) -5, new BigInteger("-5"), "s", 1.5, null};
        // per conversion and argument: how many sets of flags each answer takes, and a
        // hash of the answers; then the lines of the sets of one or two signs
        for (String conversion : new String[] {"x", "X", "o", "d"}) {
            for (Object v : values) {
                Map<String, Integer> counts = new TreeMap<>();
                int hash = 0;
                for (int set = 0; set < 1 << flags.length(); set++) {
                    StringBuilder given = new StringBuilder();
                    for (int i = 0; i < flags.length(); i++) {
                        if ((set >> i & 1) != 0) {
                            given.append(flags.charAt(i));
                        }
                    }
                    String answer = t("a%" + given + "9" + conversion, v);
                    String kind = answer.contains("Exception") ? answer.substring(answer.indexOf(" java.util.") + 11, answer.indexOf(':', answer.indexOf(" java.util."))) : "written";
                    counts.merge(kind, 1, Integer::sum);
                    hash = 31 * hash + answer.hashCode();
                }
                System.out.println(conversion + " " + (v == null ? "null" : v.getClass().getSimpleName() + " " + v) + " " + counts + " " + Integer.toHexString(hash));
            }
        }
        for (String control : new String[] {"%+9x", "% 9x", "%(9x", "%+(9x", "%-+9x", "%#+9x", "%(9o", "%#09x", "%#09X", "%#09o"}) {
            StringBuilder line = new StringBuilder(control + ":");
            for (Object v : values) {
                line.append(' ').append(t("a" + control, v));
            }
            System.out.println(line);
        }
        System.out.println(t("%s %(x", 1, 2) + " " + t("%(x %s", 2) + " " + t("%(x %q", 2) + " " + t("%(x", "s"));
    }
}
