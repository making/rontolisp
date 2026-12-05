import java.util.*;

// Every conversion under every set of flags, with and without an index, a width and a
// precision, through a control computed where the program runs: how many specifiers each
// refusal takes, and a hash of their words.
public class Grid {
    static String format(String control, Object... arguments) {
        try {
            return String.format(control, arguments);
        }
        catch (IllegalFormatException e) {
            return e.getClass().getSimpleName() + "(" + e.getMessage() + ")";
        }
    }

    public static void main(String[] args) {
        String flags = "-#+ 0,(<";
        for (String conversion : new String[] {"b", "B", "h", "H", "s", "S", "c", "C", "d", "o", "x", "X", "e", "E",
                "f", "g", "G", "a", "A", "%", "n", "tH", "TH", "Th", "tq", "Tq", "Tc", "t", "q"}) {
            Map<String, Integer> counts = new TreeMap<>();
            int hash = 0;
            for (int set = 0; set < 1 << flags.length(); set++) {
                StringBuilder given = new StringBuilder();
                for (int i = 0; i < flags.length(); i++) {
                    if ((set >> i & 1) != 0) {
                        given.append(flags.charAt(i));
                    }
                }
                for (String index : new String[] {"", "1$", "0$"}) {
                    for (String width : new String[] {"", "5"}) {
                        for (String precision : new String[] {"", ".2"}) {
                            for (int reversed = 0; reversed < 2; reversed++) {
                                String written = format("%" + index + given + width + precision + conversion,
                                        conversion.toLowerCase().startsWith("t") ? (Object) 0L
                                                : "doxX".contains(conversion) ? (Object) 5
                                                : "cC".contains(conversion) ? (Object) 'c'
                                                : "eEfgGaA".contains(conversion) ? (Object) 1.5 : "v");
                                String kind = written.endsWith(")") && written.contains("Exception(")
                                        ? written.substring(0, written.indexOf('(')) : "written";
                                counts.merge(kind, 1, Integer::sum);
                                hash = 31 * hash + (kind.equals("written") || kind.equals("MissingFormatArgumentException") ? 0 : written.hashCode());
                                given.reverse();
                            }
                        }
                    }
                }
            }
            System.out.println(conversion + " " + counts + " " + Integer.toHexString(hash));
        }
    }
}
