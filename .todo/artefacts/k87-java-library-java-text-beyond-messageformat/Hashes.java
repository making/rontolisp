import java.text.*;
import java.util.*;
public class Hashes {
    static NumberFormat custom() {
        return new NumberFormat() {
            public StringBuffer format(double n, StringBuffer b, FieldPosition p) { return b; }
            public StringBuffer format(long n, StringBuffer b, FieldPosition p) { return b; }
            public Number parse(String s, ParsePosition p) { return null; }
        };
    }
    public static void main(String[] a) {
        NumberFormat c = custom();
        System.out.println("base " + c.hashCode());
        c.setMinimumFractionDigits(2); System.out.println("minFrac2 " + c.hashCode() + " " + c.getMaximumFractionDigits());
        c = custom(); c.setMinimumIntegerDigits(5); System.out.println("minInt5 " + c.hashCode());
        c = custom(); c.setGroupingUsed(false); System.out.println("grouping " + c.hashCode());
        c = custom(); c.setParseIntegerOnly(true); System.out.println("intonly " + c.hashCode());
        c = custom(); c.setMaximumFractionDigits(0); System.out.println("maxFrac0 " + c.hashCode());
        c = custom(); c.setMaximumIntegerDigits(500); System.out.println("maxInt500 " + c.hashCode());
        c = custom(); c.setMaximumIntegerDigits(Integer.MAX_VALUE); System.out.println("maxIntMAX " + c.hashCode());
        for (int i = 0; i < 3; i++) {
            DecimalFormatSymbols s = DecimalFormatSymbols.getInstance(Locale.ROOT);
            System.out.println("symbols root " + s.hashCode());
        }
        DecimalFormat d = new DecimalFormat("0.###", DecimalFormatSymbols.getInstance(Locale.US));
        d.setMaximumFractionDigits(0); System.out.println("df maxFrac0 " + d.hashCode());
        d.setMaximumIntegerDigits(500); System.out.println("df maxInt500 " + d.hashCode() + " " + d.getMaximumIntegerDigits());
        d = new DecimalFormat("0.###E0", DecimalFormatSymbols.getInstance(Locale.US));
        System.out.println("df exp " + d.hashCode());
        d = new DecimalFormat("##0.###E0", DecimalFormatSymbols.getInstance(Locale.US));
        System.out.println("df exp3 " + d.hashCode());
        System.out.println("pct " + NumberFormat.getPercentInstance(Locale.US).hashCode() + " cur " + NumberFormat.getCurrencyInstance(Locale.US).hashCode());
        ChoiceFormat ch = new ChoiceFormat("0#a|1#b");
        System.out.println("choice " + ch.hashCode());
    }
}
