import java.text.*;
import java.util.*;
public class Regions {
    public static void main(String[] a) {
        for (String t : new String[] {"und-US", "xx-US", "xx-GB", "xx-CA", "xx-FR", "xx-JP", "xx-ZZ", "xx-001", "und-GB", "en-001", "xx", "und"}) {
            Locale l = Locale.forLanguageTag(t);
            DecimalFormatSymbols d = DecimalFormatSymbols.getInstance(l);
            NumberFormat c = NumberFormat.getCurrencyInstance(l);
            System.out.println(t + " " + d.getCurrencySymbol() + " " + d.getInternationalCurrencySymbol() + " " + ((DecimalFormat) c).toPattern() + " " + c.format(-1234.5) + " " + c.getMaximumFractionDigits());
        }
    }
}
