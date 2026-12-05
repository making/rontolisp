import java.util.*;

// An index on %n and %%, and how a refusal spells a date and time specifier.
public class Edge3 {
    static String t(String control, Object... arguments) {
        StringBuilder out = new StringBuilder();
        try (Formatter f = new Formatter(out, Locale.ROOT)) {
            f.format(control, arguments);
            return "[" + out.toString().replace("\n", "\\n") + "]";
        }
        catch (RuntimeException e) {
            return "[" + out + "] " + e.getClass().getName() + ": " + e.getMessage();
        }
    }

    public static void main(String[] args) {
        String[] controls = {"%1$n", "%1$%", "%0$n", "%0$%", "%2$n", "%9$%", "%-Th", "%-Tb", "%-tb", "%#TH",
            "%#Th", "%(Tb", "%<-tH", "%1$-tH", "%-<tH", "%-<1$tH", "%5$-tH", "%-.2tH", "%-tQ", "%-TQ", "%-Tc",
            "%-Tz", "%-tz", "%+Tz", "%-tZ", "%-TZ", "%,Tq", "%-.2Tq", "%--tH", "%0$-tH", "%t5", "%T5", "%tH5",
            "%1$t", "%-t", "%.2t", "%<t", "%tl", "%Tl", "%-Tl", "%-1$Tl", "%-<Tl", "%-#<1$9.3S", "%-<9.3S",
            "%-<1$9.3S", "%<1$-S", "%1$<-S", "%-1$<S", "%-1$5.2b", "%#-1$5.2b"};
        for (String control : controls) {
            System.out.println(control + " -> " + t(control, 1L, 2L));
        }
    }
}
