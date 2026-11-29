import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

// How a prefix and a suffix are written back: from a pattern (quoted, special, a
// symbol), from a setter, and in a localized pattern with symbols of other characters;
// what applyLocalizedPattern reads.
public class Affixes {
    static String s(String text) {
        StringBuilder out = new StringBuilder("\"");
        for (char ch : text.toCharArray()) {
            out.append(ch < 0x20 || ch > 0x7e ? String.format("\\u%04X", (int) ch) : String.valueOf(ch));
        }
        return out.append('"').toString();
    }

    public static void main(String[] args) {
        DecimalFormatSymbols us = DecimalFormatSymbols.getInstance(Locale.US);
        DecimalFormatSymbols odd = DecimalFormatSymbols.getInstance(Locale.US);
        odd.setZeroDigit('a');
        odd.setDigit('b');
        odd.setGroupingSeparator('c');
        odd.setDecimalSeparator('d');
        odd.setPercent('p');
        odd.setPerMill('m');
        odd.setMinusSign('~');
        odd.setPatternSeparator('|');
        odd.setExponentSeparator("XP");
        odd.setCurrencySymbol("CUR");
        odd.setInternationalCurrencySymbol("USD");
        odd.setMonetaryDecimalSeparator('/');
        String[] patterns = {"'#%'0", "'#''%'0", "'ab'0", "'a''b'0", "'#'x'#'0", "x'''y0", "0'#%'", "0'-'", "-0-",
            "'-'0", "%0'%'", "¤0'¤'", "'¤¤'0", "¤¤¤0", "¤¤¤¤0",
            "'E'0", "0'E'", "0E0'E'", "';'0", "0';'", "0;'-'0", "0;-0;", "'0;0'0", "'.'0", "','0", "0' '",
            "‰'‰'0", "0'x'", "a0b;c0d", "a0b;-a0b", "a0b;'-'a0b", "a0b;-'a'0b", "0;'x'0", "0;(0)", "0;0x",
            "#,##0.00;(#,##0.00)", "¤#,##0.00;(¤#,##0.00)", "0;-'x'0", "abc", "'abc'", "'a'b'c'", "0.0;0.0x",
            "\"0\"", "\\0", "0\u0000"};
        for (String p : patterns) {
            try {
                DecimalFormat d = new DecimalFormat(p, us);
                DecimalFormat o = new DecimalFormat(p, odd);
                System.out.println(s(p) + " -> " + s(d.toPattern()) + " localized " + s(d.toLocalizedPattern()) + " odd "
                        + s(o.toPattern()) + " / " + s(o.toLocalizedPattern()) + " = " + s(o.format(-1234.5)) + " "
                        + s(o.format(0.25)) + " [" + s(d.getPositivePrefix()) + s(d.getPositiveSuffix()) + s(d.getNegativePrefix())
                        + s(d.getNegativeSuffix()) + "]");
            } catch (IllegalArgumentException e) {
                System.out.println(s(p) + " ! " + e.getMessage());
            }
        }
        String[][] setters = {{"a", "b", "c", "d"}, {"#", "%", "-", "¤"}, {"'", "''", "a'b", "'a"},
            {"", "", "", ""}, {"-", "", "-", ""}, {"", "", "-", ""}, {"x", "", "-x", ""}, {"E", ";", ".", ","},
            {"0", "1", "‰", "¤¤"}, {"a b", " ", "\t", " "}, {"ab'cd", "#x#", "x-", "-x-"}};
        for (String[] a : setters) {
            DecimalFormat d = new DecimalFormat("0.0", us);
            d.setPositivePrefix(a[0]);
            d.setPositiveSuffix(a[1]);
            d.setNegativePrefix(a[2]);
            d.setNegativeSuffix(a[3]);
            DecimalFormat o = new DecimalFormat("0.0", odd);
            o.setPositivePrefix(a[0]);
            o.setPositiveSuffix(a[1]);
            o.setNegativePrefix(a[2]);
            o.setNegativeSuffix(a[3]);
            System.out.println("set " + s(a[0]) + " " + s(a[1]) + " " + s(a[2]) + " " + s(a[3]) + " -> " + s(d.toPattern())
                    + " localized " + s(d.toLocalizedPattern()) + " odd " + s(o.toPattern()) + " / "
                    + s(o.toLocalizedPattern()));
        }
        // setting the symbols after: a symbol of a pattern's affix follows, a setter's text does not
        DecimalFormat d = new DecimalFormat("¤%0;-¤%0", us);
        DecimalFormat e = new DecimalFormat("0", us);
        e.setPositivePrefix("$%");
        d.setDecimalFormatSymbols(odd);
        e.setDecimalFormatSymbols(odd);
        System.out.println("after symbols: " + s(d.format(-1.5)) + " " + s(d.format(1.5)) + " " + s(d.getPositivePrefix())
                + " " + s(d.toPattern()) + " / " + s(e.format(1.5)) + " " + s(e.toPattern()));
        // a localized pattern read with the odd symbols
        for (String p : new String[] {"bcbbad", "acaadab", "abc|~b", "pab", "aXPa", "a'd'b", "CURa", "¤a", "a/a",
            "b,bba.bb", "~a", "-a", "a;a", "a|(a)", "amq", "a%", "'p'a"}) {
            try {
                DecimalFormat l = new DecimalFormat("0", odd);
                l.applyLocalizedPattern(p);
                System.out.println("localized " + s(p) + " -> " + s(l.toPattern()) + " / " + s(l.toLocalizedPattern()) + " = "
                        + s(l.format(-1234.5)) + " x" + l.getMultiplier());
            } catch (IllegalArgumentException ex) {
                System.out.println("localized " + s(p) + " ! " + ex.getMessage());
            }
        }
    }
}
