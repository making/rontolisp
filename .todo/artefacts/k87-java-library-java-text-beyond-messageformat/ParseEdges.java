import java.text.*;
import java.util.*;
import java.math.*;
public class ParseEdges {
    static String r(NumberFormat f, String t) {
        ParsePosition p = new ParsePosition(0);
        Number n = f.parse(t, p);
        return t + "=" + (n == null ? "null" : n.getClass().getSimpleName() + ":" + (n instanceof Double x && x == 0 && 1 / x < 0 ? "-0.0" : n)) + "@" + p.getIndex() + "/" + p.getErrorIndex();
    }
    public static void main(String[] a) {
        DecimalFormatSymbols us = DecimalFormatSymbols.getInstance(Locale.US);
        DecimalFormat d = new DecimalFormat("#,##0.###", us);
        String[] texts = {"1E99999999999", "1E-99999999999", "1E2147483647", "1E2147483648", "1E-2147483648", "1E-2147483649", "0E99999999999", "1E0", "1E-0", "1E00", "1E--3", "1E-", "1E-x", "1,.5", "1,E3", "1.,5", "1.E3", ",", ".", ",.", ".,5", "1,000.", "1,000.,5", "1.5,", "E", "1EE3", "1.5E2.5", "1,5E3", "12E3,4", "0.0", "-0.0", "00", "-00.000", "0E5", "-0E5", "1.5e3", "1٫5", "١٫٥", "1.5", "9999999999999999999", "99999999999999999999.5", "4.9E-324", "2.5E-324", "1E-325", "1.7976931348623159E308", "123.456E-1", "0.5E1", "5E-1", "500E-2", "1.0E2", "1.000"};
        for (String t : texts) System.out.println(r(d, t));
        DecimalFormat b = new DecimalFormat("#,##0.###", us);
        b.setParseBigDecimal(true);
        for (String t : new String[] {"0E5", "-0E5", "0.000", "-0.000", "1.50E1", "12E3,4"}) System.out.println("big " + r(b, t));
        for (int m : new int[] {3, 7, -3, 100, 1000}) {
            DecimalFormat x = new DecimalFormat("0.###", us);
            x.setMultiplier(m);
            x.setParseBigDecimal(true);
            DecimalFormat y = new DecimalFormat("0.###", us);
            y.setMultiplier(m);
            System.out.println("x" + m + " big " + r(x, "10") + " " + r(x, "1") + " " + r(x, "2.5") + " " + r(x, "-0") + " " + r(x, "300") + " | " + r(y, "10") + " " + r(y, "300") + " " + r(y, "-300") + " " + r(y, "9223372036854775807") + " " + r(y, "-9223372036854775808"));
        }
        DecimalFormat z = new DecimalFormat("0", us);
        z.setMultiplier(0);
        System.out.println("x0 " + r(z, "5"));
        DecimalFormat i = new DecimalFormat("#,##0.###", us);
        i.setParseIntegerOnly(true);
        for (String t : new String[] {"-0", "-0.5", "1.9", "1E3", "1.5E3", "-1E-3", "1E-3"}) System.out.println("int " + r(i, t));
        DecimalFormat ex = new DecimalFormat("0.0E0", us);
        for (String t : new String[] {"1.5E3", "1.5", "15", "1E-3", "-1.5E3"}) System.out.println("exp " + r(ex, t));
        DecimalFormat cur = new DecimalFormat("¤#,##0.00", us);
        DecimalFormatSymbols odd = DecimalFormatSymbols.getInstance(Locale.US);
        odd.setMonetaryDecimalSeparator('/');
        odd.setMonetaryGroupingSeparator(':');
        odd.setDecimalSeparator('d');
        odd.setGroupingSeparator('g');
        cur.setDecimalFormatSymbols(odd);
        for (String t : new String[] {"$1:234/5", "$1g234d5", "$1,234.5", "$1:2:3/4"}) System.out.println("cur " + r(cur, t));
        DecimalFormat plain = new DecimalFormat("#,##0.###", odd);
        for (String t : new String[] {"1:234/5", "1g234d5", "1,234.5"}) System.out.println("plain " + r(plain, t));
        DecimalFormat neg = new DecimalFormat("0;(0)", us);
        for (String t : new String[] {"(5)", "(5", "5)", "((5))", "-5", "(∞)", "(NaN)", "∞", "NaN)"}) System.out.println("paren " + r(neg, t));
        DecimalFormat pre = new DecimalFormat("'+'0;'-'0", us);
        for (String t : new String[] {"+5", "-5", "5", "+∞", "∞"}) System.out.println("signs " + r(pre, t));
        DecimalFormat amb = new DecimalFormat("a0x;a0", us);
        for (String t : new String[] {"a5x", "a5", "a5y"}) System.out.println("amb " + r(amb, t));
        DecimalFormat amb2 = new DecimalFormat("ab0;a0x", us);
        for (String t : new String[] {"ab5", "a5x", "ab5x", "a5", "abx"}) System.out.println("amb2 " + r(amb2, t));
        DecimalFormat odd2 = new DecimalFormat("#,##0.###", us);
        DecimalFormatSymbols z2 = DecimalFormatSymbols.getInstance(Locale.US);
        z2.setZeroDigit('a');
        z2.setInfinity("inf");
        z2.setNaN("nan");
        z2.setMinusSign('~');
        z2.setExponentSeparator("x10^");
        odd2.setDecimalFormatSymbols(z2);
        for (String t : new String[] {"bc", "12", "~bc", "-12", "inf", "~inf", "nan", "NaN", "bx10^c", "bx10^~c", "1x10^2", "b.c", "١"}) System.out.println("zeroa " + r(odd2, t));
    }
}
