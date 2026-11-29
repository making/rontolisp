// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// The characters and texts a DecimalFormat writes and reads numbers with. Every locale
// the library writes (java.util.Locale: the root, an unknown language and the English
// ones) has the same characters; the currency is its region's, a JDK 25's answers for
// each (.todo/artefacts of k87, Symbols.java, Currencies.java). The hash code is our
// own: a JDK's follows the identity of the currency it holds.
// Third-party: the symbols and the currencies' symbols are Unicode CLDR data
// (Unicode-3.0), as a running JDK 25 answers them, Copyright (c) 1991-2026 Unicode, Inc.
// Notice: THIRD-PARTY-NOTICES.txt, "Unicode".
package java.text;

import java.io.Serializable;
import java.util.Locale;
import java.util.Objects;

public class DecimalFormatSymbols implements Cloneable, Serializable {

    /** The currencies a locale of the library can name, by their codes. */
    private static final String CODES = "USD GBP CAD XXX";

    private final Locale locale;

    private char zeroDigit = '0';

    private char groupingSeparator = ',';

    private char decimalSeparator = '.';

    private char perMill = '‰';

    private char percent = '%';

    private char digit = '#';

    private char patternSeparator = ';';

    private String infinity = "∞";

    private String naN = "NaN";

    private char minusSign = '-';

    private String currencySymbol;

    private String intlCurrencySymbol;

    private char monetarySeparator = '.';

    private char monetaryGroupingSeparator = ',';

    private String exponentSeparator = "E";

    public DecimalFormatSymbols() {
        this(Locale.getDefault(Locale.Category.FORMAT));
    }

    public DecimalFormatSymbols(Locale locale) {
        if (locale == null) {
            throw new NullPointerException(
                    "Cannot invoke \"java.util.Locale.getUnicodeLocaleType(String)\" because \"locale\" is null");
        }
        if (rontolisp.internal.Locales.foreign()) {
            rontolisp.internal.Locales.words("the symbols of a number", locale);
        }
        this.locale = locale;
        this.intlCurrencySymbol = code(locale);
        this.currencySymbol = this.intlCurrencySymbol == null ? null : symbol(locale, this.intlCurrencySymbol);
    }

    /**
     * The currency of a locale's region; null for a region whose currency the library
     * does not carry, refused where it is asked for.
     */
    private static String code(Locale locale) {
        String region = locale.getCountry();
        return region.isEmpty() ? "XXX"
                : region.equals("US") ? "USD" : region.equals("GB") ? "GBP" : region.equals("CA") ? "CAD" : null;
    }

    /** A currency's symbol as a locale writes it. */
    private static String symbol(Locale locale, String code) {
        boolean english = locale.getLanguage().equals("en");
        String region = locale.getCountry();
        if (code.equals("USD")) {
            return english && (region.isEmpty() || region.equals("US")) ? "$" : "US$";
        }
        if (code.equals("CAD")) {
            return english && region.equals("CA") ? "$" : "CA$";
        }
        return code.equals("GBP") ? "£" : "¤";
    }

    public static Locale[] getAvailableLocales() {
        return new Locale[] {Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA};
    }

    public static final DecimalFormatSymbols getInstance() {
        return getInstance(Locale.getDefault(Locale.Category.FORMAT));
    }

    public static final DecimalFormatSymbols getInstance(Locale locale) {
        if (locale == null) {
            throw new NullPointerException("Cannot invoke \"Object.hashCode()\" because \"key\" is null");
        }
        return new DecimalFormatSymbols(locale);
    }

    public Locale getLocale() {
        return locale;
    }

    public char getZeroDigit() {
        return zeroDigit;
    }

    public void setZeroDigit(char zeroDigit) {
        this.zeroDigit = zeroDigit;
    }

    public char getGroupingSeparator() {
        return groupingSeparator;
    }

    public void setGroupingSeparator(char groupingSeparator) {
        this.groupingSeparator = groupingSeparator;
    }

    public char getDecimalSeparator() {
        return decimalSeparator;
    }

    public void setDecimalSeparator(char decimalSeparator) {
        this.decimalSeparator = decimalSeparator;
    }

    public char getPerMill() {
        return perMill;
    }

    public void setPerMill(char perMill) {
        this.perMill = perMill;
    }

    public char getPercent() {
        return percent;
    }

    public void setPercent(char percent) {
        this.percent = percent;
    }

    public char getDigit() {
        return digit;
    }

    public void setDigit(char digit) {
        this.digit = digit;
    }

    public char getPatternSeparator() {
        return patternSeparator;
    }

    public void setPatternSeparator(char patternSeparator) {
        this.patternSeparator = patternSeparator;
    }

    public String getInfinity() {
        return infinity;
    }

    public void setInfinity(String infinity) {
        this.infinity = Objects.requireNonNull(infinity);
    }

    public String getNaN() {
        return naN;
    }

    public void setNaN(String naN) {
        this.naN = Objects.requireNonNull(naN);
    }

    public char getMinusSign() {
        return minusSign;
    }

    public void setMinusSign(char minusSign) {
        this.minusSign = minusSign;
    }

    public String getCurrencySymbol() {
        // the question alone is a condition the lowering folds
        if (rontolisp.internal.Locales.foreign()) {
            if (currencySymbol == null) {
                throw currencyRefused();
            }
        }
        return currencySymbol;
    }

    public void setCurrencySymbol(String currency) {
        this.currencySymbol = Objects.requireNonNull(currency);
    }

    public String getInternationalCurrencySymbol() {
        if (rontolisp.internal.Locales.foreign()) {
            if (intlCurrencySymbol == null) {
                throw currencyRefused();
            }
        }
        return intlCurrencySymbol;
    }

    /**
     * A currency's code: one the library has sets the currency, and its symbol as the
     * locale writes it; a text that is no code of three capital letters sets the code
     * alone, as a JDK does for one that names no currency.
     */
    public void setInternationalCurrencySymbol(String currencyCode) {
        boolean code = currencyCode != null && currencyCode.length() == 3;
        for (int i = 0; code && i < 3; i++) {
            char c = currencyCode.charAt(i);
            code = c >= 'A' && c <= 'Z';
        }
        if (code) {
            if (CODES.indexOf(currencyCode) < 0) {
                throw rontolisp.internal.Locales.refused("the currency " + currencyCode, locale);
            }
            this.currencySymbol = symbol(locale, currencyCode);
        }
        this.intlCurrencySymbol = currencyCode;
    }

    private RuntimeException currencyRefused() {
        return rontolisp.internal.Locales.refused("the currency of a number", locale);
    }

    public char getMonetaryDecimalSeparator() {
        return monetarySeparator;
    }

    public void setMonetaryDecimalSeparator(char sep) {
        this.monetarySeparator = sep;
    }

    public String getExponentSeparator() {
        return exponentSeparator;
    }

    public void setExponentSeparator(String exp) {
        this.exponentSeparator = Objects.requireNonNull(exp);
    }

    public char getMonetaryGroupingSeparator() {
        return monetaryGroupingSeparator;
    }

    public void setMonetaryGroupingSeparator(char monetaryGroupingSeparator) {
        this.monetaryGroupingSeparator = monetaryGroupingSeparator;
    }

    /** The currency symbol where the locale has one, else null: what a pattern without one asks. */
    String currencyOrNull() {
        return currencySymbol;
    }

    /** The currency code where the locale has one, else null. */
    String codeOrNull() {
        return intlCurrencySymbol;
    }

    public Object clone() {
        return rontolisp.internal.Support.copy(this);
    }

    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof DecimalFormatSymbols other)) {
            return false;
        }
        return zeroDigit == other.zeroDigit && groupingSeparator == other.groupingSeparator
                && decimalSeparator == other.decimalSeparator && perMill == other.perMill && percent == other.percent
                && digit == other.digit && patternSeparator == other.patternSeparator
                && infinity.equals(other.infinity) && naN.equals(other.naN) && minusSign == other.minusSign
                && Objects.equals(currencySymbol, other.currencySymbol)
                && Objects.equals(intlCurrencySymbol, other.intlCurrencySymbol)
                && monetarySeparator == other.monetarySeparator
                && monetaryGroupingSeparator == other.monetaryGroupingSeparator
                && exponentSeparator.equals(other.exponentSeparator) && locale.equals(other.locale);
    }

    // our own: the characters and the locale, each step times 31
    public int hashCode() {
        int hash = zeroDigit;
        hash = hash * 31 + groupingSeparator;
        hash = hash * 31 + decimalSeparator;
        hash = hash * 31 + minusSign;
        hash = hash * 31 + percent;
        hash = hash * 31 + Objects.hashCode(intlCurrencySymbol);
        return hash * 31 + locale.hashCode();
    }
}
