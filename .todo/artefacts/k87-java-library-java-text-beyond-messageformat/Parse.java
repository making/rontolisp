import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.text.ParseException;
import java.text.ParsePosition;
import java.util.Locale;

// What a DecimalFormat reads of a text: the number and its class, where the reading
// stopped or failed, as a Double or a BigDecimal, integers only, without grouping; and
// parse(String)'s refusal. (Strict reading: Strict.java.)
public class Parse {
    static String s(String text) {
        StringBuilder out = new StringBuilder("\"");
        for (char ch : text.toCharArray()) {
            out.append(ch < 0x20 || ch > 0x7e ? String.format("\\u%04X", (int) ch) : String.valueOf(ch));
        }
        return out.append('"').toString();
    }

    static String read(NumberFormat f, String text) {
        ParsePosition pos = new ParsePosition(0);
        Number n = f.parse(text, pos);
        String value = n == null ? "null"
                : n.getClass().getSimpleName() + ":" + (n instanceof Double x && x == 0 && 1 / x < 0 ? "-0.0" : n.toString());
        return value + "@" + pos.getIndex() + "/" + pos.getErrorIndex();
    }

    public static void main(String[] args) {
        DecimalFormatSymbols us = DecimalFormatSymbols.getInstance(Locale.US);
        String[] patterns = {"#,##0.###", "0", "#,##0.00;(#,##0.00)", "0%", "¤#,##0.00", "0.###E0", "'pre'0'suf'",
            "0;0", "#,##0.###;-#,##0.###x", "+0;-0", "-0", "0 'units'"};
        String[] texts = {"", "0", "-0", "1", "-1", "1234", "1,234", "1,2,3,4", "12,34", ",123", "1,", "1,,2", "1.5",
            "-1.5", "1.50", "1.0", "-1.0", ".5", "5.", "-.5", "1.2.3", "1e3", "1E3", "1E-3", "1E+3", "1.5E2", "1E", "1Ex",
            "E3", "12345678901234567890", "9223372036854775807", "9223372036854775808", "-9223372036854775808",
            "-9223372036854775809", "1E400", "-1E400", "1E-400", "0.1", "000123", "0001.2300", "∞", "-∞",
            "NaN", "-NaN", "nan", "Infinity", "  1", "1  ", "1 2", "+1", "--1", "(1)", "(1", "1)", "(1.50)", "50%",
            "50", "-50%", "%50", "$1.00", "-$1.00", "$1", "1$", "USD1.00", "pre1suf", "pre1", "1suf", "-pre1suf",
            "pre-1suf", "1x", "-1x", "-1", "1 units", "1units", "1 unit", "abc", "١٢", "１２",
            "1 234", "1.234,5", "0.000000000000000000001", "123456789.123456789", "1e1000000000000"};
        for (String p : patterns) {
            System.out.println("pattern " + s(p));
            DecimalFormat d = new DecimalFormat(p, us);
            DecimalFormat big = new DecimalFormat(p, us);
            big.setParseBigDecimal(true);
            DecimalFormat integer = new DecimalFormat(p, us);
            integer.setParseIntegerOnly(true);
            DecimalFormat ungrouped = new DecimalFormat(p, us);
            ungrouped.setGroupingUsed(false);
            for (String t : texts) {
                System.out.println("  " + s(t) + " " + read(d, t) + " big " + read(big, t) + " int " + read(integer, t)
                        + " nogroup " + read(ungrouped, t));
            }
        }
        DecimalFormat d = new DecimalFormat("#,##0.###", us);
        for (String t : new String[] {"abc", "", "-", "1x"}) {
            try {
                System.out.println("parse(" + s(t) + ") = " + d.parse(t));
            } catch (ParseException e) {
                System.out.println("parse(" + s(t) + ") ! " + e.getMessage() + " at " + e.getErrorOffset());
            }
        }
        try {
            d.parse(null);
        } catch (NullPointerException e) {
            System.out.println("parse(null) ! NullPointerException");
        } catch (ParseException e) {
            System.out.println("parse(null) ! ParseException");
        }
        try {
            d.parse("1", null);
        } catch (NullPointerException e) {
            System.out.println("parse(1, null) ! NullPointerException");
        }
        ParsePosition pos = new ParsePosition(3);
        System.out.println("from 3: " + d.parse("abc12.5x", pos) + " " + pos);
        pos = new ParsePosition(9);
        System.out.println("from 9: " + d.parse("abc12.5x", pos) + " " + pos);
        try {
            pos = new ParsePosition(-1);
            System.out.println("from -1: " + d.parse("abc12.5x", pos) + " " + pos);
        } catch (Exception e) {
            System.out.println("from -1 ! " + e);
        }
        System.out.println("parseObject " + d.parseObject("12", new ParsePosition(0)).getClass().getSimpleName());
        DecimalFormat m = new DecimalFormat("0", us);
        m.setMultiplier(3);
        System.out.println("x3: " + read(m, "9") + " " + read(m, "10") + " " + read(m, "-0") + " " + read(m, "1.5"));
        m.setMultiplier(-2);
        System.out.println("x-2: " + read(m, "9") + " " + read(m, "10") + " " + read(m, "-4") + " " + read(m, "0"));
        m.setParseBigDecimal(true);
        System.out.println("x-2 big: " + read(m, "9") + " " + read(m, "10") + " " + read(m, "-4") + " " + read(m, "0"));
        DecimalFormat neg = new DecimalFormat("0;0-", us);
        System.out.println("0;0- " + read(neg, "5-") + " " + read(neg, "5") + " " + read(neg, "-5"));
        DecimalFormat same = new DecimalFormat("x0;x0y", us);
        System.out.println("x0;x0y " + read(same, "x5y") + " " + read(same, "x5") + " " + read(same, "x5z"));
        DecimalFormat longer = new DecimalFormat("a0;ab0", us);
        System.out.println("a0;ab0 " + read(longer, "ab5") + " " + read(longer, "a5") + " " + read(longer, "ab"));
        DecimalFormat exp = new DecimalFormat("0.0E0", us);
        System.out.println("bigdecimal " + read(big(exp), "1.5E3") + " " + read(big(exp), "-0") + " " + read(big(exp), "1.50E-3")
                + " " + read(big(exp), "∞"));
    }

    static DecimalFormat big(DecimalFormat d) {
        DecimalFormat c = (DecimalFormat) d.clone();
        c.setParseBigDecimal(true);
        return c;
    }
}
