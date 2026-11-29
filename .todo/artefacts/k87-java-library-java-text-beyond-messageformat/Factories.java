import java.math.BigDecimal;
import java.math.BigInteger;
import java.text.DecimalFormat;
import java.text.NumberFormat;
import java.util.Locale;

// What NumberFormat's factories make in each locale the subset writes: the class, the
// pattern, every setting, and a few numbers written; then what the same factory answers
// twice (a new object or one shared), and the default locale's. (The currency of each:
// Currencies.java.)
public class Factories {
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

    static void show(String name, NumberFormat f) {
        StringBuilder line = new StringBuilder(name + ": " + f.getClass().getName());
        if (f instanceof DecimalFormat d) {
            line.append(" pattern=").append(s(d.toPattern())).append(" localized=").append(s(d.toLocalizedPattern()))
                .append(" +prefix=").append(s(d.getPositivePrefix())).append(" +suffix=")
                .append(s(d.getPositiveSuffix())).append(" -prefix=").append(s(d.getNegativePrefix()))
                .append(" -suffix=").append(s(d.getNegativeSuffix())).append(" multiplier=")
                .append(d.getMultiplier()).append(" groupingSize=").append(d.getGroupingSize())
                .append(" decimalShown=").append(d.isDecimalSeparatorAlwaysShown()).append(" bigDecimal=")
                .append(d.isParseBigDecimal());
        }
        line.append(" int=").append(f.getMinimumIntegerDigits()).append("..").append(f.getMaximumIntegerDigits())
            .append(" frac=").append(f.getMinimumFractionDigits()).append("..").append(f.getMaximumFractionDigits())
            .append(" grouping=").append(f.isGroupingUsed()).append(" integerOnly=").append(f.isParseIntegerOnly())
            .append(" strict=").append(f.isStrict()).append(" rounding=").append(f.getRoundingMode());
        System.out.println(line);
        StringBuilder out = new StringBuilder("  ");
        Object[] values = {0L, -0.0, 1234567L, -1234567L, 0.5, 1.5, 2.5, -2.5, 1234.5678, -0.004, 0.125, 1e20,
            Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, new BigDecimal("12345.6789"),
            new BigInteger("-123456789012345678901234567890")};
        for (Object v : values) {
            out.append(s(f.format(v))).append(' ');
        }
        System.out.println(out);
    }

    public static void main(String[] args) {
        Locale[] locales = {Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA, Locale.of("xx")};
        for (Locale l : locales) {
            String t = l.toLanguageTag();
            show("getInstance(" + t + ")", NumberFormat.getInstance(l));
            show("getNumberInstance(" + t + ")", NumberFormat.getNumberInstance(l));
            show("getIntegerInstance(" + t + ")", NumberFormat.getIntegerInstance(l));
            show("getPercentInstance(" + t + ")", NumberFormat.getPercentInstance(l));
            show("getCurrencyInstance(" + t + ")", NumberFormat.getCurrencyInstance(l));
        }
        show("getInstance()", NumberFormat.getInstance());
        show("getNumberInstance()", NumberFormat.getNumberInstance());
        show("getIntegerInstance()", NumberFormat.getIntegerInstance());
        show("getPercentInstance()", NumberFormat.getPercentInstance());
        show("getCurrencyInstance()", NumberFormat.getCurrencyInstance());
        show("new DecimalFormat()", new DecimalFormat());
        NumberFormat a = NumberFormat.getInstance(Locale.US);
        NumberFormat b = NumberFormat.getInstance(Locale.US);
        System.out.println("same=" + (a == b) + " equals=" + a.equals(b) + " hash=" + (a.hashCode() == b.hashCode())
                + " number==instance " + a.equals(NumberFormat.getNumberInstance(Locale.US)) + " integer "
                + a.equals(NumberFormat.getIntegerInstance(Locale.US)) + " US==UK "
                + a.equals(NumberFormat.getInstance(Locale.UK)) + " US==ROOT "
                + a.equals(NumberFormat.getInstance(Locale.ROOT)));
        // a JDK's 1,158, the library's five
        System.out.println("available: " + NumberFormat.getAvailableLocales().length);
        try {
            NumberFormat.getInstance(null);
        } catch (Exception e) {
            System.out.println("getInstance(null): " + e);
        }
        // locales whose formats the library does not carry: a JDK's, refused by the library
        for (Locale l : new Locale[] {Locale.FRANCE, Locale.of("en", "AU")}) {
            try {
                NumberFormat f = NumberFormat.getInstance(l);
                System.out.println(l + " " + s(((DecimalFormat) f).toPattern()) + " " + s(f.format(1234567.891)));
            } catch (UnsupportedOperationException e) {
                System.out.println(l + ": " + e.getMessage());
            }
        }
    }
}
