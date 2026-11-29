import java.text.*;
import java.util.*;
import java.math.*;
public class ParseWhole {
    static String r(NumberFormat f, String t) {
        ParsePosition p = new ParsePosition(0);
        Number n = f.parse(t, p);
        return t + "=" + (n == null ? "null" : n.getClass().getSimpleName() + ":" + (n instanceof Double x && x == 0 && 1 / x < 0 ? "-0.0" : n)) + "@" + p.getIndex() + "/" + p.getErrorIndex();
    }
    public static void main(String[] a) {
        DecimalFormatSymbols us = DecimalFormatSymbols.getInstance(Locale.US);
        for (String pat : new String[] {"0%", "0;(0)", "0 'u'", "#,##0.###", "0‰"}) {
            DecimalFormat d = new DecimalFormat(pat, us);
            d.setParseIntegerOnly(true);
            DecimalFormat b = new DecimalFormat(pat, us);
            b.setParseIntegerOnly(true);
            b.setParseBigDecimal(true);
            StringBuilder line = new StringBuilder(pat + ":");
            StringBuilder big = new StringBuilder(pat + " big:");
            for (String t : new String[] {"150%", "-150%", "1E-3%", "1.5E3%", "50%", "250%", "1E3%", "5", "5 u", "5.5 u", "(1.50)", "(1.50", "(1.5x)", "1.5", "(5)", "5)", "1E-3", "-1E-3", "1E-3 u", "1.5E-3", "12.5‰", "1500‰", "1499‰", "-1500‰", "1,5.5"}) {
                line.append(' ').append(r(d, t));
                big.append(' ').append(r(b, t));
            }
            System.out.println(line);
            System.out.println(big);
        }
    }
}
