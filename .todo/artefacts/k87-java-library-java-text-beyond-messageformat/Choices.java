import java.text.ChoiceFormat;
import java.text.FieldPosition;
import java.text.ParsePosition;
import java.util.Arrays;

// What a ChoiceFormat makes of a pattern (its limits and texts, the pattern written back,
// or the refusal), what it writes for numbers about its limits, what it reads back, its
// neighbours of a double, and its arrays, equality and hash code.
public class Choices {
    static String s(String text) {
        if (text == null) {
            return "null";
        }
        StringBuilder out = new StringBuilder("\"");
        for (char ch : text.toCharArray()) {
            out.append(ch < 0x20 || ch > 0x7e ? String.format("\\u%04X", (int) ch) : String.valueOf(ch));
        }
        return out.append('"').toString();
    }

    static String limits(double[] limits) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < limits.length; i++) {
            out.append(i == 0 ? "" : ",").append(Double.toString(limits[i]));
        }
        return out.append(']').toString();
    }

    static String formats(Object[] formats) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < formats.length; i++) {
            out.append(i == 0 ? "" : ",").append(s((String) formats[i]));
        }
        return out.append(']').toString();
    }

    public static void main(String[] args) {
        String[] patterns = {"0#none|1#one|1<many", "0#a|1#b|2#c", "-1#neg|0#zero|0<pos", "0#a", "", "a", "#a", "0#", "0#|1#",
            "1#a|0#b", "0#a|0#b", "0#a|0<b|0#c", "0#a|", "|0#a", "0#a||1#b", "0 # a | 1 # b", "0#a'|'b|1#c", "0#a''b|1#c",
            "0#'a|1#b", "∞#inf|-∞#ninf", "-∞#ninf|∞#inf", "0≤a|1#b", "1.5#x|2.5#y", "1e3#k", "1E3#k",
            "0x10#h", "NaN#n", "abc#x", "0#a#b", "0<a<b", "0#{0}|1#{1,number}", "1#∞", " 1#a", "1 #a", "1# a ",
            "+1#a", "01#a", "1.#a", ".5#a", "-0#a|0#b", "0#a|-0#b", "1#a|1.0#b", "4.9E-324#a", "1#a≤", "2#a|1<b|3#c"};
        for (String p : patterns) {
            try {
                ChoiceFormat f = new ChoiceFormat(p);
                StringBuilder line = new StringBuilder(s(p) + " -> " + s(f.toPattern()) + " " + limits(f.getLimits()) + " "
                        + formats(f.getFormats()) + " =");
                for (double x : new double[] {Double.NEGATIVE_INFINITY, -1, -0.0, 0, 0.5, 1, 1.5, 2, 3, Double.NaN,
                    Double.POSITIVE_INFINITY}) {
                    line.append(' ').append(s(f.format(x)));
                }
                System.out.println(line);
            } catch (Exception e) {
                System.out.println(s(p) + " ! " + e.getClass().getName() + ": " + s(e.getMessage()));
            }
        }
        ChoiceFormat f = new ChoiceFormat("0#none|1#one|1<many|10#lots");
        StringBuilder line = new StringBuilder("long:");
        for (long x : new long[] {Long.MIN_VALUE, -5, 0, 1, 2, 9, 10, 11, Long.MAX_VALUE}) {
            line.append(' ').append(f.format(x));
        }
        System.out.println(line);
        System.out.println("object: " + f.format(Integer.valueOf(1)) + " " + f.format(Double.valueOf(1.5)) + " "
                + f.format(new java.math.BigDecimal("12.5")));
        StringBuffer buf = new StringBuffer("ab");
        FieldPosition pos = new FieldPosition(0);
        f.format(1.5, buf, pos);
        System.out.println("appended " + buf + " " + pos.getBeginIndex() + "-" + pos.getEndIndex());
        for (String t : new String[] {"none", "one", "many", "lots", "manyx", "xnone", "", "on", "lot", "n"}) {
            ParsePosition pp = new ParsePosition(0);
            Number n = f.parse(t, pp);
            System.out.println("parse " + s(t) + " " + n + " " + (n == null ? "" : n.getClass().getSimpleName()) + " @"
                    + pp.getIndex() + "/" + pp.getErrorIndex());
        }
        ChoiceFormat g = new ChoiceFormat("0#a|1#ab|2#abc|3#b");
        for (String t : new String[] {"abc", "ab", "abx", "b", "xabc"}) {
            ParsePosition pp = new ParsePosition(0);
            Number n = g.parse(t, pp);
            System.out.println("longest " + s(t) + " " + n + " @" + pp.getIndex() + "/" + pp.getErrorIndex());
        }
        ParsePosition from = new ParsePosition(2);
        System.out.println("from 2: " + g.parse("xxab", from) + " @" + from.getIndex());
        try {
            System.out.println("parse(String) " + g.parse("ab") + " " + g.parse("zz"));
        } catch (java.text.ParseException e) {
            System.out.println("parse(String) ! " + e.getMessage() + " at " + e.getErrorOffset());
        }
        for (double d : new double[] {0, -0.0, 1, -1, 1.5, Double.MIN_VALUE, -Double.MIN_VALUE, Double.MAX_VALUE,
            Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN}) {
            System.out.println("next " + d + " " + ChoiceFormat.nextDouble(d) + " " + ChoiceFormat.previousDouble(d) + " "
                    + ChoiceFormat.nextDouble(d, true) + " " + ChoiceFormat.nextDouble(d, false));
        }
        ChoiceFormat a = new ChoiceFormat(new double[] {1, 2, 3}, new String[] {"x", "y", "z"});
        System.out.println("arrays " + a.toPattern() + " " + a.format(2.5) + " " + a.format(0) + " hash " + a.hashCode());
        double[] lim = a.getLimits();
        lim[0] = 99;
        System.out.println("getLimits copy? " + a.toPattern());
        Object[] fm = a.getFormats();
        fm[0] = "changed";
        System.out.println("getFormats copy? " + a.toPattern());
        for (Object[] bad : new Object[][] {{new double[] {1, 2}, new String[] {"x"}}, {new double[] {2, 1}, new String[] {"x", "y"}},
            {new double[] {}, new String[] {}}, {null, new String[] {"x"}}, {new double[] {1}, null},
            {new double[] {Double.NaN}, new String[] {"x"}}}) {
            try {
                ChoiceFormat b = new ChoiceFormat((double[]) bad[0], (String[]) bad[1]);
                System.out.println("bad -> " + s(b.toPattern()) + " " + s(b.format(1.5)));
            } catch (Exception e) {
                System.out.println("bad ! " + e.getClass().getName() + ": " + s(e.getMessage()));
            }
        }
        ChoiceFormat empty = new ChoiceFormat("");
        try {
            System.out.println("empty format " + s(empty.format(1)));
        } catch (Exception e) {
            System.out.println("empty format ! " + e.getClass().getName() + ": " + s(e.getMessage()));
        }
        ChoiceFormat c1 = new ChoiceFormat("0#a|1#b");
        ChoiceFormat c2 = new ChoiceFormat("0#a|1#b");
        ChoiceFormat c3 = (ChoiceFormat) c1.clone();
        System.out.println("equals " + c1.equals(c2) + " " + c1.equals(c3) + " " + (c1.hashCode() == c2.hashCode()) + " hash "
                + c1.hashCode() + " " + new ChoiceFormat("0#a").hashCode() + " " + new ChoiceFormat("5#zz|6#a").hashCode()
                + " " + new ChoiceFormat("").hashCode() + " " + new ChoiceFormat("1#a|2#b|3#c").hashCode());
        c3.setChoices(new double[] {5}, new String[] {"q"});
        System.out.println("clone independent " + c1.toPattern() + " " + c3.toPattern());
        try {
            System.out.println("strict " + c1.isStrict());
        } catch (UnsupportedOperationException e) {
            System.out.println("strict ! " + e.getMessage());
        }
        try {
            c1.setStrict(true);
            System.out.println("setStrict ok");
        } catch (UnsupportedOperationException e) {
            System.out.println("setStrict ! " + e.getMessage());
        }
        System.out.println("toString " + c1.toString() + " | " + new ChoiceFormat("1.5#a|2#{0}").toString());
        System.out.println("settings " + c1.getMaximumFractionDigits() + " " + c1.getMinimumIntegerDigits() + " "
                + c1.isGroupingUsed() + " " + c1.isParseIntegerOnly());
        // how a limit is written back: as itself with #, or as the double below it with <
        double[] probes = {0, 1, -1, 2, 3, 10, 100, 1e15, 1e16, 1e17, 1e22, 1e23, 1e300, 0.5, 1.5, 2.5, -0.5, -1.5, 0.25,
            0.75, 0.1, 0.2, 0.3, 0.9, 1.1, 1.25, 1.75, 2.4, 2.6, 0.01, 1e-5, 1e-300, 4.9E-324, 1e-320, 2.5e15, 4.5e15, 1.5e16,
            Double.MAX_VALUE, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN, -0.0, 4503599627370496.5,
            9007199254740991.0, 9007199254740993.0, 1e16 + 2, -2.5, 123.456, 1.0000000000000002, 0.9999999999999999,
            1.9999999999999998, 2.0000000000000004};
        StringBuilder written = new StringBuilder("written:");
        for (double d : probes) {
            written.append(' ').append(new ChoiceFormat(new double[] {d}, new String[] {"x"}).toPattern());
            written.append(' ').append(new ChoiceFormat(new double[] {ChoiceFormat.nextDouble(d)}, new String[] {"x"}).toPattern());
        }
        System.out.println(written);
        System.out.println("toPattern " + new ChoiceFormat("-0.0#d|1.0#a|2.50#b|1e2#c").toPattern() + " | "
                + new ChoiceFormat(new double[] {0.1, 1e10, 1e-10, 1234567.0}, new String[] {"#", "|", "<", "a'b"}).toPattern()
                + " | " + new ChoiceFormat(new double[] {Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, Double.NaN},
                    new String[] {"x", "y", "z"}).toPattern() + " | "
                + new ChoiceFormat(new double[] {1, ChoiceFormat.nextDouble(1), ChoiceFormat.nextDouble(2)},
                    new String[] {"a", "b", "c"}).toPattern() + " | "
                + new ChoiceFormat(new double[] {1}, new String[] {"≤<#|'"}).toPattern());
    }
}
