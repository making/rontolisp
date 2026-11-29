import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.text.NumberFormat;
import java.util.Locale;

// The currency of the symbols of each locale the subset writes, and what an international
// currency symbol set on them makes of the currency symbol; which settings a symbols'
// and a format's hash codes follow.
public class Currencies {
    public static void main(String[] args) {
        Locale[] locales = {Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA, Locale.of("xx")};
        for (Locale l : locales) {
            StringBuilder line = new StringBuilder(l.toLanguageTag() + ":");
            for (String code : new String[] {"USD", "GBP", "CAD", "XXX", "EUR", "JPY", "XYZ", "usd", "", "US"}) {
                DecimalFormatSymbols d = DecimalFormatSymbols.getInstance(l);
                d.setInternationalCurrencySymbol(code);
                line.append(' ').append(code).append('=').append(d.getCurrencySymbol()).append('/')
                    .append(d.getInternationalCurrencySymbol()).append('/').append(d.getCurrency());
            }
            System.out.println(line);
        }
        // the hash code of the symbols: one setting changed at a time
        DecimalFormatSymbols base = DecimalFormatSymbols.getInstance(Locale.ROOT);
        System.out.println("root " + base.hashCode());
        String[] names = {"zero", "grouping", "decimal", "perMill", "percent", "digit", "patternSeparator", "minus",
            "monetaryDecimal", "monetaryGrouping"};
        for (int k = 0; k < names.length; k++) {
            StringBuilder line = new StringBuilder(names[k] + ":");
            for (char c : new char[] {'0', '1', '2', 'a', 'b', '٠'}) {
                DecimalFormatSymbols d = (DecimalFormatSymbols) base.clone();
                switch (k) {
                    case 0 -> d.setZeroDigit(c);
                    case 1 -> d.setGroupingSeparator(c);
                    case 2 -> d.setDecimalSeparator(c);
                    case 3 -> d.setPerMill(c);
                    case 4 -> d.setPercent(c);
                    case 5 -> d.setDigit(c);
                    case 6 -> d.setPatternSeparator(c);
                    case 7 -> d.setMinusSign(c);
                    case 8 -> d.setMonetaryDecimalSeparator(c);
                    default -> d.setMonetaryGroupingSeparator(c);
                }
                line.append(' ').append(d.hashCode() - base.hashCode());
            }
            System.out.println(line);
        }
        for (String text : new String[] {"", "a", "b", "ab", "E", "x10^"}) {
            DecimalFormatSymbols d = (DecimalFormatSymbols) base.clone();
            d.setInfinity(text);
            DecimalFormatSymbols n = (DecimalFormatSymbols) base.clone();
            n.setNaN(text);
            DecimalFormatSymbols e = (DecimalFormatSymbols) base.clone();
            e.setExponentSeparator(text);
            DecimalFormatSymbols c = (DecimalFormatSymbols) base.clone();
            c.setCurrencySymbol(text);
            System.out.println("text '" + text + "': infinity " + (d.hashCode() - base.hashCode()) + " NaN "
                    + (n.hashCode() - base.hashCode()) + " exponent " + (e.hashCode() - base.hashCode()) + " currency "
                    + (c.hashCode() - base.hashCode()));
        }
        for (Locale l : new Locale[] {Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA, Locale.of("xx"),
            Locale.of("ab"), Locale.of("xx", "US")}) {
            DecimalFormatSymbols d = new DecimalFormatSymbols(l);
            System.out.println(l.toLanguageTag() + " " + d.hashCode() + " locale hash " + l.hashCode() + " text hash "
                    + l.toString().hashCode() + " equals root " + d.equals(base));
        }
        // a format's hash code: one setting changed at a time
        DecimalFormat f = new DecimalFormat("0", DecimalFormatSymbols.getInstance(Locale.US));
        System.out.println("format 0 " + f.hashCode());
        String[] settings = {"maxInt 5", "minInt 3", "maxFrac 4", "minFrac 2", "prefix a", "prefix b", "suffix a",
            "negPrefix a", "negSuffix a", "multiplier 3", "grouping 3", "grouping off", "point", "symbols UK",
            "parseBig", "rounding UP", "integerOnly", "maxInt 1", "maxInt 2", "maxInt 1000", "maxFrac 1000"};
        for (String s : settings) {
            DecimalFormat g = (DecimalFormat) f.clone();
            switch (s) {
                case "maxInt 5" -> g.setMaximumIntegerDigits(5);
                case "maxInt 1" -> g.setMaximumIntegerDigits(1);
                case "maxInt 2" -> g.setMaximumIntegerDigits(2);
                case "maxInt 1000" -> g.setMaximumIntegerDigits(1000);
                case "minInt 3" -> g.setMinimumIntegerDigits(3);
                case "maxFrac 4" -> g.setMaximumFractionDigits(4);
                case "maxFrac 1000" -> g.setMaximumFractionDigits(1000);
                case "minFrac 2" -> g.setMinimumFractionDigits(2);
                case "prefix a" -> g.setPositivePrefix("a");
                case "prefix b" -> g.setPositivePrefix("b");
                case "suffix a" -> g.setPositiveSuffix("a");
                case "negPrefix a" -> g.setNegativePrefix("a");
                case "negSuffix a" -> g.setNegativeSuffix("a");
                case "multiplier 3" -> g.setMultiplier(3);
                case "grouping 3" -> g.setGroupingSize(3);
                case "grouping off" -> g.setGroupingUsed(true);
                case "point" -> g.setDecimalSeparatorAlwaysShown(true);
                case "symbols UK" -> g.setDecimalFormatSymbols(DecimalFormatSymbols.getInstance(Locale.UK));
                case "parseBig" -> g.setParseBigDecimal(true);
                case "rounding UP" -> g.setRoundingMode(java.math.RoundingMode.UP);
                default -> g.setParseIntegerOnly(true);
            }
            System.out.println("format " + s + " " + g.hashCode() + " delta " + (g.hashCode() - f.hashCode()));
        }
        NumberFormat custom = new NumberFormat() {
            public StringBuffer format(double n, StringBuffer b, java.text.FieldPosition p) { return b; }
            public StringBuffer format(long n, StringBuffer b, java.text.FieldPosition p) { return b; }
            public Number parse(String s, java.text.ParsePosition p) { return null; }
        };
        System.out.println("custom " + custom.hashCode() + " int " + custom.getMinimumIntegerDigits() + ".."
                + custom.getMaximumIntegerDigits() + " frac " + custom.getMinimumFractionDigits() + ".."
                + custom.getMaximumFractionDigits() + " grouping " + custom.isGroupingUsed() + " equals "
                + custom.equals(custom.clone()));
        custom.setMaximumFractionDigits(7);
        System.out.println("custom maxFrac 7 " + custom.hashCode());
        custom.setMaximumIntegerDigits(7);
        System.out.println("custom maxInt 7 " + custom.hashCode());
        try {
            custom.getRoundingMode();
        } catch (Exception e) {
            System.out.println("custom rounding: " + e);
        }
        try {
            custom.isStrict();
            System.out.println("custom strict: " + custom.isStrict());
        } catch (Exception e) {
            System.out.println("custom strict: " + e);
        }
        try {
            custom.getCurrency();
        } catch (Exception e) {
            System.out.println("custom currency: " + e);
        }
    }
}
