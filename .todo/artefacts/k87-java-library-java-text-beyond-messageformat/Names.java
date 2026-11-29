import java.text.*;
import java.util.*;
public class Names {
    public static void main(String[] a) {
        for (Locale l : new Locale[] {Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA, Locale.of("xx"), Locale.of("xx", "US")}) {
            NumberFormat f = NumberFormat.getInstance(l);
            System.out.println(f.toString().replace("\n", "\\n").replace("\r", "\\r") + " | " + l.getDisplayName() + " | " + DecimalFormatSymbols.getInstance(l).getLocale());
        }
        DecimalFormat d = new DecimalFormat("0.0'x'", new DecimalFormatSymbols(Locale.UK));
        System.out.println(d.toString().replace("\n", "\\n"));
        d.setDecimalFormatSymbols(new DecimalFormatSymbols(Locale.ROOT));
        System.out.println(d.toString().replace("\n", "\\n"));
        System.out.println(NumberFormat.getPercentInstance(Locale.UK).toString().replace("\n", "\\n"));
        System.out.println(NumberFormat.getIntegerInstance(Locale.CANADA).toString().replace("\n", "\\n"));
    }
}
