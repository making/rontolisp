import java.util.*;

// What a JDK's format refuses of a control before it formats anything, and what it
// refuses as it formats: the edges of a specifier's syntax.
public class Edge {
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
        String[] controls = {"%", "a%", "%.x", "%5.", "%5.s", "%-", "%1$", "%$", "%$s", "%0$s", "%00$s", "%-1$s",
            "%01$s", "%1$1$s", "%t", "%tq", "%T", "%TQ", "%t%", "%tH", "%-tH", "%5tH", "%.2tH", "%#tH", "%0tH",
            "%99999999999s", "%.99999999999s", "%99999999999$s", "%2147483648s", "%.2147483648s",
            "%2147483647$s", "%2147483648$s", "%<<s", "%--s", "%-5-s", "%5-s", "% %", "%,%", "%<%", "%<n", "%-n",
            "%5%", "%-5%", "%05%", "%#5%", "%.1%", "%5n", "%,n", "%<5%", "%q", "%Q", "%é", "%1", "%1.", "%.1",
            "%1$.1", "%<", "%+", "% ", "%#", "%(", "%,", "%0", "%0q", "%-q", "%--q", "%.2q", "%5q", "%5.2q",
            "%1$q", "%0$q", "%<q", "%++q", "%++d", "%0$d", "%0$++d", "%++0$d", "%tq%q", "%q%tq", "%s %q",
            "%d %q", "%s%5n", "%-tq", "%.2tq", "%#tq", "%5tq", "%-#tq", "%-.2tq", "%Tq", "%TH", "%-TH", "%tz",
            "%TZ", "%tN", "%TN", "%.2h", "%#h", "%-h", "%,h", "%0h", "%-0h", "%+ g", "%+ s", "%-0s", "%-0b",
            "%-0c", "%-0%", "%-0n", "%+ %", "%+ n", "%#x %q", "%#tH %q", "%q %#tH"};
        for (String control : controls) {
            System.out.println(control + " -> " + t(control, 1, 2));
        }
        // parse first, then format: what a refusal at the second specifier leaves appended
        System.out.println(t("a%sb%.2dc", 1, 2));
        System.out.println(t("a%sb%dc", 1, "x"));
        System.out.println(t("a%sb%dc%q", 1, "x"));
        System.out.println(t("a%sb%sc", 1));
        System.out.println(t("a%sb%sc%q", 1));
        System.out.println(t("a%sb%tqc", 1, 2));
        System.out.println(t("a%sb%tHc", 1, 2));
        System.out.println(t("a%sb%sc%.2d"));
        System.out.println(t("a%2$s"));
        System.out.println(t("%2$s %q", 1));
        System.out.println(t((String) "%s%<s%<.2d", 1));
    }
}
