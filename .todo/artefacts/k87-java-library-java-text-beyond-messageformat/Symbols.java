import java.text.DecimalFormatSymbols;
import java.util.Locale;

// What DecimalFormatSymbols holds in each locale the subset writes (the root, the English
// ones) and in a few it refuses: every getter, as code points where a character is
// unusual. Then what the setters change and equals. (A JDK's hash code follows the
// identity of the Currency the symbols hold: Hashes.java.)
public class Symbols {
    static String c(char ch) {
        return ch < 0x20 || ch > 0x7e ? String.format("U+%04X", (int) ch) : "'" + ch + "'";
    }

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

    static void show(String name, DecimalFormatSymbols d) {
        System.out.println(name + ": zero=" + c(d.getZeroDigit()) + " grouping=" + c(d.getGroupingSeparator())
                + " decimal=" + c(d.getDecimalSeparator()) + " perMill=" + c(d.getPerMill()) + " percent="
                + c(d.getPercent()) + " digit=" + c(d.getDigit()) + " patternSeparator=" + c(d.getPatternSeparator())
                + " infinity=" + s(d.getInfinity()) + " NaN=" + s(d.getNaN()) + " minus=" + c(d.getMinusSign())
                + " currency=" + s(d.getCurrencySymbol()) + " intlCurrency=" + s(d.getInternationalCurrencySymbol())
                + " monetaryDecimal=" + c(d.getMonetaryDecimalSeparator())
                + " monetaryGrouping=" + c(d.getMonetaryGroupingSeparator()) + " exponent=" + s(d.getExponentSeparator())
                + " locale=" + d.getLocale());
    }

    public static void main(String[] args) {
        Locale[] locales = {Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA, Locale.of("xx"),
            Locale.of("tlh")};
        for (Locale l : locales) {
            show("getInstance(" + l.toLanguageTag() + ")", DecimalFormatSymbols.getInstance(l));
            show("new(" + l.toLanguageTag() + ")", new DecimalFormatSymbols(l));
        }
        // locales whose symbols the library does not carry: a JDK's, refused by the library
        Locale[] others = {Locale.of("en", "AU"), Locale.of("en", "IN"), Locale.FRANCE, Locale.GERMANY, Locale.JAPAN,
            Locale.CANADA_FRENCH, Locale.forLanguageTag("en-US-u-nu-arab"), Locale.of("en", "ZZ")};
        for (Locale l : others) {
            try {
                show("other " + l.toLanguageTag(), DecimalFormatSymbols.getInstance(l));
            } catch (UnsupportedOperationException e) {
                System.out.println("other " + l.toLanguageTag() + ": " + e.getMessage());
            }
        }
        show("getInstance()", DecimalFormatSymbols.getInstance());
        show("new()", new DecimalFormatSymbols());
        DecimalFormatSymbols a = DecimalFormatSymbols.getInstance(Locale.US);
        DecimalFormatSymbols b = DecimalFormatSymbols.getInstance(Locale.US);
        System.out.println("same=" + (a == b) + " equals=" + a.equals(b) + " US.equals(ENGLISH)="
                + a.equals(DecimalFormatSymbols.getInstance(Locale.ENGLISH)) + " US.equals(ROOT)="
                + a.equals(DecimalFormatSymbols.getInstance(Locale.ROOT)) + " US.equals(UK)="
                + a.equals(DecimalFormatSymbols.getInstance(Locale.UK)));
        DecimalFormatSymbols c = (DecimalFormatSymbols) a.clone();
        System.out.println("clone equals=" + c.equals(a) + " same=" + (c == a));
        c.setZeroDigit('0');
        System.out.println("after setZeroDigit same: " + c.equals(a));
        c.setGroupingSeparator('.');
        System.out.println("grouping '.': " + c.equals(a) + " monetaryGrouping "
                + c(c.getMonetaryGroupingSeparator()));
        c = (DecimalFormatSymbols) a.clone();
        c.setDecimalSeparator(',');
        System.out.println("decimal ',': monetary " + c(c.getMonetaryDecimalSeparator()));
        c = (DecimalFormatSymbols) a.clone();
        c.setZeroDigit('a');
        System.out.println("zero 'a': equals " + c.equals(a));
        c = (DecimalFormatSymbols) a.clone();
        c.setMinusSign('~');
        System.out.println("minus '~': eq " + c.equals(a));
        c = (DecimalFormatSymbols) a.clone();
        c.setInfinity("inf");
        System.out.println("infinity: eq " + c.equals(a));
        c = (DecimalFormatSymbols) a.clone();
        c.setExponentSeparator("x10^");
        System.out.println("exponent: eq " + c.equals(a) + " " + c.getExponentSeparator());
        c = (DecimalFormatSymbols) a.clone();
        c.setCurrencySymbol("USD$");
        System.out.println("currencySymbol: " + s(c.getCurrencySymbol()) + " intl " + s(c.getInternationalCurrencySymbol())
                + " eq " + c.equals(a));
        c = (DecimalFormatSymbols) a.clone();
        c.setInternationalCurrencySymbol("GBP");
        System.out.println("intl GBP: " + s(c.getCurrencySymbol()) + " intl " + s(c.getInternationalCurrencySymbol()));
        c.setInternationalCurrencySymbol("XYZ1");
        System.out.println("intl XYZ1: " + s(c.getCurrencySymbol()) + " intl " + s(c.getInternationalCurrencySymbol()));
        try {
            c.setExponentSeparator(null);
            System.out.println("null exponent: " + c.getExponentSeparator());
        } catch (Exception e) {
            System.out.println("null exponent: " + e);
        }
        try {
            c.setInfinity(null);
            System.out.println("null infinity: " + c.getInfinity());
        } catch (Exception e) {
            System.out.println("null infinity: " + e);
        }
        try {
            c.setNaN(null);
            System.out.println("null NaN: " + c.getNaN());
        } catch (Exception e) {
            System.out.println("null NaN: " + e);
        }
        try {
            c.setCurrencySymbol(null);
            System.out.println("null currency symbol: " + c.getCurrencySymbol());
        } catch (Exception e) {
            System.out.println("null currency symbol: " + e);
        }
        try {
            DecimalFormatSymbols.getInstance(null);
        } catch (Exception e) {
            System.out.println("getInstance(null): " + e);
        }
        try {
            new DecimalFormatSymbols(null);
        } catch (Exception e) {
            System.out.println("new(null): " + e);
        }
        // a JDK's 1,158, the library's five
        System.out.println("available: " + DecimalFormatSymbols.getAvailableLocales().length);
        System.out.println("toString has class: " + a.toString().startsWith("java.text.DecimalFormatSymbols@"));
    }
}
