import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.util.Locale;

// What each setter of a DecimalFormat and of NumberFormat does to the other settings, to
// the pattern written back and to a few numbers written; what each refuses; equals,
// hashCode, clone and toString.
public class Setters {
    static DecimalFormatSymbols us = DecimalFormatSymbols.getInstance(Locale.US);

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

    static String state(DecimalFormat d) {
        String p = d.toPattern();
        if (p.length() > 60) {
            p = p.substring(0, 30) + "..(" + p.length() + ").." + p.substring(p.length() - 20);
        }
        return s(p) + " i" + d.getMinimumIntegerDigits() + ".." + d.getMaximumIntegerDigits() + " f"
                + d.getMinimumFractionDigits() + ".." + d.getMaximumFractionDigits() + " g"
                + (d.isGroupingUsed() ? "" : "!") + d.getGroupingSize() + " x" + d.getMultiplier()
                + (d.isDecimalSeparatorAlwaysShown() ? " point" : "") + " | " + d.format(1234567.891) + " | "
                + d.format(-0.0125) + " | " + d.format(1234567890123L) + " | "
                + d.format(new BigDecimal("1234567.8912345678901234567890")) + " | " + d.format(new BigInteger("98765432109876543210"));
    }

    interface Step {
        void apply(DecimalFormat d);
    }

    static void step(String base, String what, Step step) {
        DecimalFormat d = new DecimalFormat(base, us);
        try {
            step.apply(d);
            System.out.println(s(base) + " " + what + ": " + state(d));
        } catch (Exception e) {
            System.out.println(s(base) + " " + what + ": ! " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        for (String base : new String[] {"#,##0.###", "0.00", "00.###E0", "##0.##E0", "#", ""}) {
            step(base, "nothing", d -> {});
            for (int n : new int[] {-1, 0, 1, 2, 5, 20, 309, 310, 340, 341, 400}) {
                step(base, "minInt " + n, d -> d.setMinimumIntegerDigits(n));
                step(base, "minFrac " + n, d -> d.setMinimumFractionDigits(n));
                step(base, "maxInt " + n, d -> d.setMaximumIntegerDigits(n));
                step(base, "maxFrac " + n, d -> d.setMaximumFractionDigits(n));
            }
            // a maximum this large makes a pattern longer than a JDK can hold: the settings
            // and a number only
            DecimalFormat wide = new DecimalFormat(base, us);
            wide.setMaximumIntegerDigits(Integer.MAX_VALUE);
            wide.setMaximumFractionDigits(Integer.MAX_VALUE);
            System.out.println(s(base) + " max MAX_VALUE: i" + wide.getMinimumIntegerDigits() + ".."
                    + wide.getMaximumIntegerDigits() + " f" + wide.getMinimumFractionDigits() + ".."
                    + wide.getMaximumFractionDigits() + " | " + wide.format(1234567.891) + " | "
                    + wide.format(new BigDecimal("1.2345678901234567890123456789")));
            for (int n : new int[] {-1, 0, 1, 2, 4, 127, 128, 1000}) {
                step(base, "groupingSize " + n, d -> d.setGroupingSize(n));
            }
            step(base, "grouping off", d -> d.setGroupingUsed(false));
            step(base, "grouping on", d -> d.setGroupingUsed(true));
            step(base, "grouping on size 0", d -> {
                d.setGroupingSize(0);
                d.setGroupingUsed(true);
            });
            for (int n : new int[] {-1000, -100, -1, 0, 1, 3, 100, 1000, Integer.MAX_VALUE}) {
                step(base, "multiplier " + n, d -> d.setMultiplier(n));
            }
            step(base, "point", d -> d.setDecimalSeparatorAlwaysShown(true));
            step(base, "affixes", d -> {
                d.setPositivePrefix("<");
                d.setPositiveSuffix(">");
                d.setNegativePrefix("[-");
                d.setNegativeSuffix("]");
            });
            step(base, "affixes quoted", d -> {
                d.setPositivePrefix("'#%");
                d.setNegativeSuffix("¤;");
            });
            step(base, "negative prefix = positive", d -> d.setNegativePrefix(""));
            step(base, "null prefix", d -> d.setPositivePrefix(null));
            step(base, "minInt 3 maxInt 2", d -> {
                d.setMinimumIntegerDigits(3);
                d.setMaximumIntegerDigits(2);
            });
            step(base, "maxInt 2 minInt 3", d -> {
                d.setMaximumIntegerDigits(2);
                d.setMinimumIntegerDigits(3);
            });
            step(base, "minFrac 4 maxFrac 2", d -> {
                d.setMinimumFractionDigits(4);
                d.setMaximumFractionDigits(2);
            });
            step(base, "maxFrac 2 minFrac 4", d -> {
                d.setMaximumFractionDigits(2);
                d.setMinimumFractionDigits(4);
            });
            step(base, "symbols de", d -> {
                DecimalFormatSymbols de = DecimalFormatSymbols.getInstance(Locale.US);
                de.setGroupingSeparator('.');
                de.setDecimalSeparator(',');
                de.setMinusSign('~');
                de.setZeroDigit('٠');
                de.setExponentSeparator("x10^");
                de.setInfinity("inf");
                d.setDecimalFormatSymbols(de);
            });
        }
        DecimalFormat a = new DecimalFormat("#,##0.##", us);
        DecimalFormat b = (DecimalFormat) a.clone();
        System.out.println("clone equals " + a.equals(b) + " same " + (a == b) + " hash " + (a.hashCode() == b.hashCode())
                + " symbols same " + (a.getDecimalFormatSymbols() == b.getDecimalFormatSymbols()) + " symbols get same "
                + (a.getDecimalFormatSymbols() == a.getDecimalFormatSymbols()));
        b.setRoundingMode(RoundingMode.UP);
        System.out.println("rounding differs: equals " + a.equals(b));
        b = (DecimalFormat) a.clone();
        b.setParseBigDecimal(true);
        System.out.println("parseBigDecimal differs: equals " + a.equals(b));
        b = (DecimalFormat) a.clone();
        b.setParseIntegerOnly(true);
        System.out.println("parseIntegerOnly differs: equals " + a.equals(b));
        b = (DecimalFormat) a.clone();
        b.setStrict(true);
        System.out.println("strict differs: equals " + a.equals(b));
        b = (DecimalFormat) a.clone();
        b.getDecimalFormatSymbols().setDecimalSeparator(',');
        System.out.println("got symbols changed: equals " + a.equals(b) + " " + b.format(1.5));
        DecimalFormatSymbols sy = DecimalFormatSymbols.getInstance(Locale.US);
        DecimalFormat c = new DecimalFormat("0.0", sy);
        sy.setDecimalSeparator(',');
        System.out.println("given symbols changed after: " + c.format(1.5));
        System.out.println("toString " + a.toString());
        System.out.println("toString default " + new DecimalFormat().toString());
        System.out.println("toString big " + new DecimalFormat("0.00E0;(0.00E0)", us).toString());
        System.out.println("hash " + a.hashCode() + " " + new DecimalFormat("0", us).hashCode() + " "
                + new DecimalFormat("#,##0.###;(#,##0.###)", us).hashCode() + " " + new DecimalFormat("x0", us).hashCode() + " "
                + new DecimalFormat("0.00E0", us).hashCode());
        NumberFormat nf = NumberFormat.getInstance(Locale.US);
        System.out.println("rounding null: " + run(() -> nf.setRoundingMode(null)));
        System.out.println("symbols null: " + run(() -> ((DecimalFormat) nf).setDecimalFormatSymbols(null)));
        System.out.println("pattern null: " + run(() -> ((DecimalFormat) nf).applyPattern(null)));
        System.out.println("new pattern null: " + run(() -> new DecimalFormat(null, us)));
        System.out.println("new symbols null: " + run(() -> new DecimalFormat("0", null)));
        System.out.println("format object string: " + run(() -> nf.format("12")));
        System.out.println("format object null: " + run(() -> nf.format((Object) null)));
        System.out.println("format char: " + run(() -> nf.format('c')));
        System.out.println("format into null buffer: " + run(() -> nf.format(1.0, null, new java.text.FieldPosition(0))));
        System.out.println("format null position: " + run(() -> nf.format(1.0, new StringBuffer(), null)));
    }

    static String run(Runnable r) {
        try {
            r.run();
            return "ok";
        } catch (Exception e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }
}
