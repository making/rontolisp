import java.util.*;

// The order of a specifier's refusals where a number is too large for an int.
public class Edge2 {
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
        String[] controls = {"%99999999999q", "%.99999999999q", "%99999999999n", "%--99999999999s",
            "%99999999999.99999999999s", "%99999999999$q", "%99999999999$--s", "%99999999999$0$s", "%2147483648.5s",
            "%-99999999999s", "%,99999999999d", "%99999999999tq", "%.99999999999tq", "%99999999999%",
            "%.99999999999%", "%.99999999999n", "%4294967296s", "%.4294967296s", "%4294967296$s", "%-2147483649s",
            "%.2147483647d", "%99999999999.2d", "%9999999999999999999999s", "%.00s", "%.0s", "%00s",
            "%#99999999999s", "%099999999999d", "%,.99999999999d", "%.99999999999c", "%0.99999999999c",
            "%+.99999999999s", "%.99999999999tH", "%99999999999tH", "%99999999999TH"};
        for (String control : controls) {
            System.out.println(control + " -> " + t(control, 1, 2));
        }
    }
}
