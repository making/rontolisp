// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// What writes a number as text and reads one back, and the formats of a locale: a
// DecimalFormat of the locale's pattern, the patterns a JDK 25 answers for the root, an
// unknown language and the English locales (.todo/artefacts of k87, Factories.java).
// What the specification leaves open -- a digit count set below zero, the words of a
// refusal, the hash code (37 times the most integer digits, and 3) -- is a JDK 25's
// answers to probes.
// Third-party: the patterns of the locales are Unicode CLDR data (Unicode-3.0), as a
// running JDK 25 answers them, Copyright (c) 1991-2026 Unicode, Inc. Notice:
// THIRD-PARTY-NOTICES.txt, "Unicode".
package java.text;

import java.math.RoundingMode;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import rontolisp.internal.Cold;

public abstract class NumberFormat extends Format {

    public static final int INTEGER_FIELD = 0;

    public static final int FRACTION_FIELD = 1;

    private boolean groupingUsed = true;

    private int maximumIntegerDigits = 40;

    private int minimumIntegerDigits = 1;

    private int maximumFractionDigits = 3;

    private int minimumFractionDigits = 0;

    private boolean parseIntegerOnly = false;

    protected NumberFormat() {
    }

    public StringBuffer format(Object number, StringBuffer toAppendTo, FieldPosition pos) {
        if (number instanceof Long || number instanceof Integer || number instanceof Short || number instanceof Byte
                || number instanceof AtomicInteger || number instanceof AtomicLong) {
            return format(((Number) number).longValue(), toAppendTo, pos);
        }
        if (number instanceof Number n) {
            return format(n.doubleValue(), toAppendTo, pos);
        }
        throw new IllegalArgumentException("Cannot format given Object as a Number");
    }

    public final Object parseObject(String source, ParsePosition pos) {
        return parse(source, pos);
    }

    public final String format(double number) {
        return format(number, new StringBuffer(), new FieldPosition(INTEGER_FIELD)).toString();
    }

    public final String format(long number) {
        return format(number, new StringBuffer(), new FieldPosition(INTEGER_FIELD)).toString();
    }

    public abstract StringBuffer format(double number, StringBuffer toAppendTo, FieldPosition pos);

    public abstract StringBuffer format(long number, StringBuffer toAppendTo, FieldPosition pos);

    public abstract Number parse(String source, ParsePosition parsePosition);

    public Number parse(String source) throws ParseException {
        ParsePosition parsePosition = new ParsePosition(0);
        Number result = parse(source, parsePosition);
        if (parsePosition.getIndex() == 0) {
            throw new ParseException("Unparseable number: \"" + source + "\"", parsePosition.getErrorIndex());
        }
        return result;
    }

    public boolean isParseIntegerOnly() {
        return parseIntegerOnly;
    }

    public void setParseIntegerOnly(boolean value) {
        parseIntegerOnly = value;
    }

    public boolean isStrict() {
        throw new UnsupportedOperationException("Subclasses should override this method when implementing strict parsing");
    }

    public void setStrict(boolean strict) {
        throw new UnsupportedOperationException("Subclasses should override this method when implementing strict parsing");
    }

    public static final NumberFormat getInstance() {
        return getNumberInstance(Locale.getDefault(Locale.Category.FORMAT));
    }

    public static NumberFormat getInstance(Locale inLocale) {
        return getNumberInstance(inLocale);
    }

    public static final NumberFormat getNumberInstance() {
        return getNumberInstance(Locale.getDefault(Locale.Category.FORMAT));
    }

    public static NumberFormat getNumberInstance(Locale inLocale) {
        return made(inLocale, "#,##0.###");
    }

    public static final NumberFormat getIntegerInstance() {
        return getIntegerInstance(Locale.getDefault(Locale.Category.FORMAT));
    }

    public static NumberFormat getIntegerInstance(Locale inLocale) {
        DecimalFormat format = made(inLocale, "#,##0");
        format.setParseIntegerOnly(true);
        return format;
    }

    public static final NumberFormat getCurrencyInstance() {
        return getCurrencyInstance(Locale.getDefault(Locale.Category.FORMAT));
    }

    /** The root's currency pattern has a no-break space after the sign, the English ones none. */
    public static NumberFormat getCurrencyInstance(Locale inLocale) {
        DecimalFormatSymbols symbols = symbols(inLocale);
        String pattern = inLocale.getLanguage().equals("en") ? "¤#,##0.00" : "¤ #,##0.00";
        // a currency the library does not carry is refused here, as the pattern needs it
        symbols.getCurrencySymbol();
        return new DecimalFormat(pattern, symbols);
    }

    public static final NumberFormat getPercentInstance() {
        return getPercentInstance(Locale.getDefault(Locale.Category.FORMAT));
    }

    public static NumberFormat getPercentInstance(Locale inLocale) {
        return made(inLocale, "#,##0%");
    }

    public static Locale[] getAvailableLocales() {
        return DecimalFormatSymbols.getAvailableLocales();
    }

    private static DecimalFormat made(Locale locale, String pattern) {
        return new DecimalFormat(pattern, symbols(locale));
    }

    private static DecimalFormatSymbols symbols(Locale locale) {
        if (locale == null) {
            throw new NullPointerException("Cannot invoke \"Object.hashCode()\" because \"key\" is null");
        }
        return new DecimalFormatSymbols(locale);
    }

    @Cold
    public int hashCode() {
        return maximumIntegerDigits * 37 + 3;
    }

    @Cold
    public boolean equals(Object obj) {
        if (obj == null) {
            return false;
        }
        if (this == obj) {
            return true;
        }
        if (getClass() != obj.getClass()) {
            return false;
        }
        NumberFormat other = (NumberFormat) obj;
        return maximumIntegerDigits == other.maximumIntegerDigits
                && minimumIntegerDigits == other.minimumIntegerDigits
                && maximumFractionDigits == other.maximumFractionDigits
                && minimumFractionDigits == other.minimumFractionDigits && groupingUsed == other.groupingUsed
                && parseIntegerOnly == other.parseIntegerOnly;
    }

    public Object clone() {
        return super.clone();
    }

    public boolean isGroupingUsed() {
        return groupingUsed;
    }

    public void setGroupingUsed(boolean newValue) {
        groupingUsed = newValue;
    }

    public int getMaximumIntegerDigits() {
        return maximumIntegerDigits;
    }

    public void setMaximumIntegerDigits(int newValue) {
        maximumIntegerDigits = Math.max(0, newValue);
        if (minimumIntegerDigits > maximumIntegerDigits) {
            minimumIntegerDigits = maximumIntegerDigits;
        }
    }

    public int getMinimumIntegerDigits() {
        return minimumIntegerDigits;
    }

    public void setMinimumIntegerDigits(int newValue) {
        minimumIntegerDigits = Math.max(0, newValue);
        if (minimumIntegerDigits > maximumIntegerDigits) {
            maximumIntegerDigits = minimumIntegerDigits;
        }
    }

    public int getMaximumFractionDigits() {
        return maximumFractionDigits;
    }

    public void setMaximumFractionDigits(int newValue) {
        maximumFractionDigits = Math.max(0, newValue);
        if (maximumFractionDigits < minimumFractionDigits) {
            minimumFractionDigits = maximumFractionDigits;
        }
    }

    public int getMinimumFractionDigits() {
        return minimumFractionDigits;
    }

    public void setMinimumFractionDigits(int newValue) {
        minimumFractionDigits = Math.max(0, newValue);
        if (maximumFractionDigits < minimumFractionDigits) {
            maximumFractionDigits = minimumFractionDigits;
        }
    }

    public RoundingMode getRoundingMode() {
        throw new UnsupportedOperationException();
    }

    public void setRoundingMode(RoundingMode roundingMode) {
        throw new UnsupportedOperationException();
    }

    /** The names of the fields of a number written as text. */
    public static class Field extends Format.Field {

        public static final Field INTEGER = new Field("integer");

        public static final Field FRACTION = new Field("fraction");

        public static final Field EXPONENT = new Field("exponent");

        public static final Field DECIMAL_SEPARATOR = new Field("decimal separator");

        public static final Field SIGN = new Field("sign");

        public static final Field GROUPING_SEPARATOR = new Field("grouping separator");

        public static final Field EXPONENT_SYMBOL = new Field("exponent symbol");

        public static final Field PERCENT = new Field("percent");

        public static final Field PERMILLE = new Field("per mille");

        public static final Field CURRENCY = new Field("currency");

        public static final Field EXPONENT_SIGN = new Field("exponent sign");

        public static final Field PREFIX = new Field("prefix");

        public static final Field SUFFIX = new Field("suffix");

        protected Field(String name) {
            super(name);
        }
    }
}
