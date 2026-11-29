// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// A number written by a pattern of digits, and read back. Every rule here is a JDK 25's
// answer to a probe written for it (.todo/artefacts of k87: Grammar.java reads every
// pattern of up to four of ten characters, Patterns, Setters, Affixes, Rounding, Digits,
// Fields and Parse the rest), stated in our own terms:
//
// - A pattern is a prefix, a number and a suffix, and after a ';' the same for a negative
//   number, whose digits are the positive one's. The number's characters (# 0 , .) are
//   counted wherever they stand, a suffix's too; a '#' after a '0' counts on the right,
//   and is refused at the end unless a point comes before it. A pattern of no 0 and a
//   point has its last # before the point, or its first after it, made a 0. A negative
//   part whose prefix and suffix are the positive part's is none.
// - A double is written by the shortest digits that read back as it, but a whole number
//   from 2^53 to 2^63, which is its own digits with the last one or two rounded away as
//   its exponent grows (the probe's answers; above 2^63 a JDK sometimes writes others).
//   A tie in those digits is decided by the double's own value. A number whose first
//   digit stands two or more places past the last one kept is zero in every mode.
// - Scientific notation keeps as many significant digits as the most integer digits and
//   the most fraction digits add up to; where the most integer digits exceed the least
//   and one, the exponent is a multiple of the most.
// Third-party: the names of the locales toString writes are Unicode CLDR data
// (Unicode-3.0), as a running JDK 25 answers them, Copyright (c) 1991-2026 Unicode, Inc.
// Notice: THIRD-PARTY-NOTICES.txt, "Unicode".
package java.text;

import java.io.Serializable;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public class DecimalFormat extends NumberFormat {

    /** The most digits a double's whole part can have. */
    private static final int DOUBLE_INTEGER_DIGITS = 309;

    /** The most digits a double's fraction can have. */
    private static final int DOUBLE_FRACTION_DIGITS = 340;

    // the symbols of an affix: a mark followed by the symbol's letter
    private static final char MARK = '￿';

    private static final char PERCENT = '%';

    private static final char PER_MILL = 'M';

    private static final char CURRENCY = 'C';

    private static final char CODE = 'I';

    private static final char MINUS = '-';

    private DecimalFormatSymbols symbols;

    // an affix as written, and as its pattern holds it (symbols marked); a pattern of
    // null is a text a setter gave
    private String positivePrefix = "";

    private String positiveSuffix = "";

    private String negativePrefix = "-";

    private String negativeSuffix = "";

    private String positivePrefixPattern = "";

    private String positiveSuffixPattern = "";

    private String negativePrefixPattern = MARK + "-";

    private String negativeSuffixPattern = "";

    private int multiplier = 1;

    private int groupingSize = 3;

    private boolean decimalSeparatorAlwaysShown;

    private boolean parseBigDecimal;

    private boolean useExponentialNotation;

    private int minExponentDigits;

    private RoundingMode roundingMode = RoundingMode.HALF_EVEN;

    private boolean strict;

    // the digit counts as set; NumberFormat's own are cut to a double's
    private int maximumIntegerDigits;

    private int minimumIntegerDigits;

    private int maximumFractionDigits;

    private int minimumFractionDigits;

    public DecimalFormat() {
        this("#,##0.###", DecimalFormatSymbols.getInstance(Locale.getDefault(Locale.Category.FORMAT)));
    }

    public DecimalFormat(String pattern) {
        this(pattern, DecimalFormatSymbols.getInstance(Locale.getDefault(Locale.Category.FORMAT)));
    }

    public DecimalFormat(String pattern, DecimalFormatSymbols symbols) {
        if (symbols == null) {
            throw new NullPointerException(
                    "Cannot invoke \"java.text.DecimalFormatSymbols.clone()\" because \"symbols\" is null");
        }
        this.symbols = (DecimalFormatSymbols) symbols.clone();
        applyPattern(pattern, false);
    }

    // ---- the pattern

    public void applyPattern(String pattern) {
        applyPattern(pattern, false);
    }

    public void applyLocalizedPattern(String pattern) {
        applyPattern(pattern, true);
    }

    /** What reading one part of a pattern found. */
    private static final class Part {

        final StringBuilder prefix = new StringBuilder();

        final StringBuilder suffix = new StringBuilder();

        int leftHashes;

        int zeros;

        int rightHashes;

        // the digits counted when the point came, -1 for none
        int point = -1;

        // the digits counted since the last grouping separator, -1 for none
        int group = -1;

        // whether the last of the number's characters was a grouping separator
        boolean groupLast;

        // whether a grouping separator stood after the point
        boolean groupAfterPoint;

        int exponentDigits = -1;

        int multiplier = 1;

        boolean percentSeen;

        // where the reading stopped: the index of the separator, or the end
        int end;

        // an unquoted 'E' of the suffix after the exponent
        boolean letterAfterExponent;
    }

    private void applyPattern(String pattern, boolean localized) {
        if (pattern == null) {
            throw new NullPointerException("Cannot invoke \"String.length()\" because \"pattern\" is null");
        }
        if (pattern.isEmpty()) {
            empty();
            return;
        }
        Part positive = part(pattern, 0, true, localized);
        int left = positive.leftHashes;
        int zeros = positive.zeros;
        int right = positive.rightHashes;
        int point = positive.point;
        int digits = left + zeros + right;
        if (right > 0 && (point < 0 || point > left + zeros) || zeros > 0 && point >= 0 && point < left
                || positive.groupLast || positive.groupAfterPoint) {
            throw new IllegalArgumentException("Malformed pattern \"" + pattern + "\"");
        }
        boolean separated = positive.end < pattern.length();
        // an empty negative part is none
        Part negative = positive.end < pattern.length() - 1 ? part(pattern, positive.end + 1, false, localized) : null;
        // a pattern of no 0 and a point: its last # before the point, or its first after it, is a 0
        if (zeros == 0 && point >= 0 && digits > 0) {
            if (point > 0) {
                right = left - point;
                left = point - 1;
            }
            else {
                right = left - 1;
                left = 0;
            }
            zeros = 1;
        }
        int integerZeros = point < 0 ? zeros : Math.max(0, Math.min(point - left, zeros));
        int integers = point < 0 ? digits : point;
        int fractions = digits - integers;
        boolean exponent = positive.exponentDigits >= 0;
        this.useExponentialNotation = exponent;
        this.minExponentDigits = exponent ? positive.exponentDigits : 0;
        counts(integerZeros, exponent ? integers : Integer.MAX_VALUE, zeros - integerZeros, fractions);
        this.decimalSeparatorAlwaysShown = point == 0 || point >= 0 && point == digits;
        this.multiplier = positive.multiplier;
        this.groupingSize = Math.max(positive.group, 0);
        super.setGroupingUsed(positive.group > 0);
        this.positivePrefixPattern = positive.prefix.toString();
        this.positiveSuffixPattern = positive.suffix.toString();
        if (!separated && positive.letterAfterExponent) {
            // an unquoted exponent's letter in the suffix after the exponent: a JDK 25
            // writes a negative number with the positive prefix and no suffix then
            this.negativePrefixPattern = this.positivePrefixPattern;
            this.negativeSuffixPattern = "";
        }
        else if (negative == null || negative.prefix.toString().equals(this.positivePrefixPattern)
                && negative.suffix.toString().equals(this.positiveSuffixPattern)) {
            this.negativePrefixPattern = MARK + "-" + this.positivePrefixPattern;
            this.negativeSuffixPattern = this.positiveSuffixPattern;
        }
        else {
            this.negativePrefixPattern = negative.prefix.toString();
            this.negativeSuffixPattern = negative.suffix.toString();
        }
        expandAffixes();
    }

    /** Sets the four digit counts at once. */
    private void counts(int minInt, int maxInt, int minFrac, int maxFrac) {
        this.minimumIntegerDigits = minInt;
        this.maximumIntegerDigits = maxInt;
        this.minimumFractionDigits = minFrac;
        this.maximumFractionDigits = maxFrac;
        super.setMinimumIntegerDigits(0);
        super.setMinimumFractionDigits(0);
        super.setMaximumIntegerDigits(Math.min(maxInt, DOUBLE_INTEGER_DIGITS));
        super.setMinimumIntegerDigits(Math.min(minInt, DOUBLE_INTEGER_DIGITS));
        super.setMaximumFractionDigits(Math.min(maxFrac, DOUBLE_FRACTION_DIGITS));
        super.setMinimumFractionDigits(Math.min(minFrac, DOUBLE_FRACTION_DIGITS));
    }

    /** What an empty pattern makes. */
    private void empty() {
        this.useExponentialNotation = false;
        this.minExponentDigits = 0;
        counts(0, Integer.MAX_VALUE, 0, DOUBLE_FRACTION_DIGITS);
        this.decimalSeparatorAlwaysShown = false;
        this.multiplier = 1;
        this.groupingSize = 3;
        super.setGroupingUsed(true);
        this.positivePrefixPattern = "";
        this.positiveSuffixPattern = "";
        this.negativePrefixPattern = MARK + "-";
        this.negativeSuffixPattern = "";
        expandAffixes();
    }

    /**
     * Reads a part of a pattern from an index: its prefix and suffix (symbols marked),
     * and its digits counted; stops at an unquoted separator, which ends a positive part
     * and is refused in a negative one or before a number.
     */
    private Part part(String pattern, int from, boolean positive, boolean localized) {
        Part part = new Part();
        char zero = localized ? symbols.getZeroDigit() : '0';
        char hash = localized ? symbols.getDigit() : '#';
        char grouping = localized ? symbols.getGroupingSeparator() : ',';
        char decimal = localized ? symbols.getDecimalSeparator() : '.';
        char percent = localized ? symbols.getPercent() : '%';
        char perMill = localized ? symbols.getPerMill() : '‰';
        char minus = localized ? symbols.getMinusSign() : '-';
        char separator = localized ? symbols.getPatternSeparator() : ';';
        String exponent = localized ? symbols.getExponentSeparator() : "E";
        // 0 the prefix, 1 the number (the last character read one of its own), 2 the suffix
        int phase = 0;
        boolean quoted = false;
        int i = from;
        for (; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            StringBuilder affix = phase == 0 ? part.prefix : part.suffix;
            if (quoted) {
                if (c == '\'') {
                    if (i + 1 < pattern.length() && pattern.charAt(i + 1) == '\'') {
                        literal(affix, '\'');
                        i++;
                    }
                    else {
                        quoted = false;
                    }
                }
                else {
                    literal(affix, c);
                }
                continue;
            }
            if (c == zero || c == hash || c == grouping || c == decimal) {
                phase = 1;
                if (!positive) {
                    // a negative part's number is the positive one's: read, not checked
                    continue;
                }
                if (c == zero) {
                    if (part.rightHashes > 0) {
                        throw new IllegalArgumentException(
                                "Unexpected '0' in pattern \"" + pattern + "\"");
                    }
                    part.zeros++;
                    counted(part);
                }
                else if (c == hash) {
                    if (part.zeros > 0) {
                        part.rightHashes++;
                    }
                    else {
                        part.leftHashes++;
                    }
                    counted(part);
                }
                else if (c == grouping) {
                    if (part.point >= 0) {
                        part.groupAfterPoint = true;
                    }
                    part.group = 0;
                    part.groupLast = true;
                }
                else {
                    if (part.point >= 0) {
                        throw new IllegalArgumentException(
                                "Multiple decimal separators in pattern \"" + pattern + "\"");
                    }
                    part.point = part.leftHashes + part.zeros + part.rightHashes;
                    if (part.groupLast) {
                        part.groupAfterPoint = true;
                    }
                }
                continue;
            }
            if (phase == 1 && pattern.startsWith(exponent, i)) {
                if (!positive) {
                    int j = i + exponent.length();
                    while (j < pattern.length() && pattern.charAt(j) == zero) {
                        j++;
                    }
                    i = j - 1;
                    continue;
                }
                if (part.exponentDigits >= 0) {
                    throw new IllegalArgumentException(
                            "Multiple exponential symbols in pattern \"" + pattern + "\"");
                }
                int digits = 0;
                int j = i + exponent.length();
                while (j < pattern.length() && pattern.charAt(j) == zero) {
                    digits++;
                    j++;
                }
                if (digits == 0 || part.leftHashes + part.zeros + part.rightHashes == 0) {
                    throw new IllegalArgumentException("Malformed exponential pattern \"" + pattern + "\"");
                }
                part.exponentDigits = digits;
                i = j - 1;
                phase = 2;
                continue;
            }
            if (c == separator) {
                if (phase == 0 || !positive) {
                    throw new IllegalArgumentException(
                            "Unquoted special character '" + c + "' in pattern \"" + pattern + "\"");
                }
                part.end = i;
                return part;
            }
            if (phase == 1) {
                phase = 2;
                affix = part.suffix;
            }
            if (c == '\'') {
                if (i + 1 < pattern.length() && pattern.charAt(i + 1) == '\'') {
                    literal(affix, '\'');
                    i++;
                }
                else {
                    quoted = true;
                }
            }
            else if (c == percent || c == perMill) {
                if (part.percentSeen) {
                    throw new IllegalArgumentException(
                            "Too many percent/per mille characters in pattern \"" + pattern + "\"");
                }
                part.percentSeen = true;
                if (positive) {
                    part.multiplier = c == percent ? 100 : 1000;
                }
                affix.append(MARK).append(c == percent ? PERCENT : PER_MILL);
            }
            else if (c == '¤') {
                if (i + 1 < pattern.length() && pattern.charAt(i + 1) == '¤') {
                    affix.append(MARK).append(CODE);
                    i++;
                }
                else {
                    affix.append(MARK).append(CURRENCY);
                }
            }
            else if (c == minus) {
                affix.append(MARK).append(MINUS);
            }
            else {
                if (phase == 2 && part.exponentDigits >= 0 && pattern.startsWith(exponent, i)) {
                    part.letterAfterExponent = true;
                }
                literal(affix, c);
            }
        }
        if (quoted) {
            throw new IllegalArgumentException("Malformed pattern \"" + pattern + "\"");
        }
        part.end = pattern.length();
        return part;
    }

    /** A digit counted: one more since the last grouping separator, before the point. */
    private static void counted(Part part) {
        if (part.group >= 0 && part.point < 0) {
            part.group++;
        }
        part.groupLast = false;
    }

    /** A literal character of an affix: the mark itself is written twice. */
    private static void literal(StringBuilder affix, char c) {
        affix.append(c);
        if (c == MARK) {
            affix.append(MARK);
        }
    }

    /** The affixes written from their patterns, in the symbols as they are. */
    private void expandAffixes() {
        if (positivePrefixPattern != null) {
            positivePrefix = expand(positivePrefixPattern);
        }
        if (positiveSuffixPattern != null) {
            positiveSuffix = expand(positiveSuffixPattern);
        }
        if (negativePrefixPattern != null) {
            negativePrefix = expand(negativePrefixPattern);
        }
        if (negativeSuffixPattern != null) {
            negativeSuffix = expand(negativeSuffixPattern);
        }
    }

    private String expand(String pattern) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c != MARK) {
                text.append(c);
                continue;
            }
            char symbol = pattern.charAt(++i);
            if (symbol == MARK) {
                text.append(MARK);
            }
            else if (symbol == PERCENT) {
                text.append(symbols.getPercent());
            }
            else if (symbol == PER_MILL) {
                text.append(symbols.getPerMill());
            }
            else if (symbol == CURRENCY) {
                text.append(symbols.getCurrencySymbol());
            }
            else if (symbol == CODE) {
                text.append(symbols.getInternationalCurrencySymbol());
            }
            else {
                text.append(symbols.getMinusSign());
            }
        }
        return text.toString();
    }

    /** Whether an affix's pattern holds a currency: such a format writes the monetary separators. */
    private boolean currencyFormat() {
        return holdsCurrency(positivePrefixPattern) || holdsCurrency(positiveSuffixPattern)
                || holdsCurrency(negativePrefixPattern) || holdsCurrency(negativeSuffixPattern);
    }

    private static boolean holdsCurrency(String pattern) {
        if (pattern == null) {
            return false;
        }
        for (int i = 0; i < pattern.length(); i++) {
            if (pattern.charAt(i) == MARK) {
                char symbol = pattern.charAt(++i);
                if (symbol == CURRENCY || symbol == CODE) {
                    return true;
                }
            }
        }
        return false;
    }

    public String toPattern() {
        return written(false);
    }

    public String toLocalizedPattern() {
        return written(true);
    }

    /** The pattern of the settings, in the pattern's own characters or in the symbols'. */
    private String written(boolean localized) {
        StringBuilder number = new StringBuilder();
        boolean currency = currencyFormat();
        char zero = localized ? symbols.getZeroDigit() : '0';
        char hash = localized ? symbols.getDigit() : '#';
        char grouping = localized
                ? currency ? symbols.getMonetaryGroupingSeparator() : symbols.getGroupingSeparator() : ',';
        char decimal = localized
                ? currency ? symbols.getMonetaryDecimalSeparator() : symbols.getDecimalSeparator() : '.';
        int minInt = getMinimumIntegerDigits();
        int count;
        if (useExponentialNotation) {
            count = getMaximumIntegerDigits();
        }
        else {
            count = Math.max(groupingSize, minInt) + 1;
        }
        boolean grouped = isGroupingUsed() && groupingSize > 0;
        for (int i = count; i > 0; i--) {
            if (grouped && i < count && i % groupingSize == 0) {
                number.append(grouping);
            }
            number.append(i <= minInt ? zero : hash);
        }
        int maxFrac = getMaximumFractionDigits();
        if (maxFrac > 0 || decimalSeparatorAlwaysShown) {
            number.append(decimal);
        }
        int minFrac = getMinimumFractionDigits();
        for (int i = 0; i < maxFrac; i++) {
            number.append(i < minFrac ? zero : hash);
        }
        if (useExponentialNotation) {
            number.append(localized ? symbols.getExponentSeparator() : "E");
            for (int i = 0; i < minExponentDigits; i++) {
                number.append(zero);
            }
        }
        StringBuilder text = new StringBuilder();
        affix(text, positivePrefixPattern, positivePrefix, localized);
        text.append(number);
        affix(text, positiveSuffixPattern, positiveSuffix, localized);
        boolean patterned = positivePrefixPattern != null && negativePrefixPattern != null
                && negativeSuffixPattern != null && positiveSuffixPattern != null;
        boolean plain = patterned
                ? negativePrefixPattern.equals(MARK + "-" + positivePrefixPattern)
                        && negativeSuffixPattern.equals(positiveSuffixPattern)
                : negativePrefix.equals(symbols.getMinusSign() + positivePrefix)
                        && negativeSuffix.equals(positiveSuffix);
        if (!plain) {
            text.append(localized ? symbols.getPatternSeparator() : ';');
            affix(text, negativePrefixPattern, negativePrefix, localized);
            text.append(number);
            affix(text, negativeSuffixPattern, negativeSuffix, localized);
        }
        return text.toString();
    }

    /**
     * An affix written back: a symbol as its pattern character, a run of literal text as
     * it is, in quotes where it holds a character a pattern reads otherwise, a quote
     * written twice.
     */
    private void affix(StringBuilder text, String pattern, String expanded, boolean localized) {
        if (pattern == null) {
            run(text, expanded, localized, false);
            return;
        }
        StringBuilder literal = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c != MARK) {
                literal.append(c);
                continue;
            }
            char symbol = pattern.charAt(++i);
            if (symbol == MARK) {
                literal.append(MARK);
                continue;
            }
            run(text, literal.toString(), localized, true);
            literal.setLength(0);
            if (symbol == PERCENT) {
                text.append(localized ? symbols.getPercent() : '%');
            }
            else if (symbol == PER_MILL) {
                text.append(localized ? symbols.getPerMill() : '‰');
            }
            else if (symbol == CURRENCY) {
                text.append('¤');
            }
            else if (symbol == CODE) {
                text.append("¤¤");
            }
            else {
                text.append(localized ? symbols.getMinusSign() : '-');
            }
        }
        run(text, literal.toString(), localized, true);
    }

    private void run(StringBuilder text, String literal, boolean localized, boolean patterned) {
        boolean special = false;
        for (int i = 0; i < literal.length() && !special; i++) {
            char c = literal.charAt(i);
            special = c == '¤' || (localized
                    ? c == symbols.getZeroDigit() || c == symbols.getDigit() || c == symbols.getGroupingSeparator()
                            || c == symbols.getDecimalSeparator() || c == symbols.getPercent()
                            || c == symbols.getPerMill() || c == symbols.getMinusSign()
                            || c == symbols.getPatternSeparator()
                    : "#0,.;%‰-".indexOf(c) >= 0);
        }
        if (special) {
            text.append('\'');
        }
        for (int i = 0; i < literal.length(); i++) {
            char c = literal.charAt(i);
            text.append(c);
            if (c == '\'') {
                // a JDK 25 writes a pattern's quote in quotes four times, which reads back as two
                text.append(special && patterned ? "'''" : "'");
            }
        }
        if (special) {
            text.append('\'');
        }
    }

    // ---- the settings

    public DecimalFormatSymbols getDecimalFormatSymbols() {
        return (DecimalFormatSymbols) symbols.clone();
    }

    public void setDecimalFormatSymbols(DecimalFormatSymbols newSymbols) {
        if (newSymbols == null) {
            return;
        }
        this.symbols = (DecimalFormatSymbols) newSymbols.clone();
        expandAffixes();
    }

    public String getPositivePrefix() {
        return positivePrefix;
    }

    public void setPositivePrefix(String newValue) {
        this.positivePrefix = nonNull(newValue, "prefix");
        this.positivePrefixPattern = null;
    }

    public String getNegativePrefix() {
        return negativePrefix;
    }

    public void setNegativePrefix(String newValue) {
        this.negativePrefix = nonNull(newValue, "prefix");
        this.negativePrefixPattern = null;
    }

    public String getPositiveSuffix() {
        return positiveSuffix;
    }

    public void setPositiveSuffix(String newValue) {
        this.positiveSuffix = nonNull(newValue, "suffix");
        this.positiveSuffixPattern = null;
    }

    public String getNegativeSuffix() {
        return negativeSuffix;
    }

    public void setNegativeSuffix(String newValue) {
        this.negativeSuffix = nonNull(newValue, "suffix");
        this.negativeSuffixPattern = null;
    }

    private static String nonNull(String value, String what) {
        if (value == null) {
            throw new NullPointerException(what + " must not be null");
        }
        return value;
    }

    public int getMultiplier() {
        return multiplier;
    }

    public void setMultiplier(int newValue) {
        this.multiplier = newValue;
    }

    public void setGroupingUsed(boolean newValue) {
        super.setGroupingUsed(newValue);
    }

    public int getGroupingSize() {
        return groupingSize;
    }

    public void setGroupingSize(int newValue) {
        if (newValue < 0 || newValue > 127) {
            throw new IllegalArgumentException("newValue is out of valid range. value: " + newValue);
        }
        this.groupingSize = newValue;
    }

    public boolean isDecimalSeparatorAlwaysShown() {
        return decimalSeparatorAlwaysShown;
    }

    public void setDecimalSeparatorAlwaysShown(boolean newValue) {
        this.decimalSeparatorAlwaysShown = newValue;
    }

    public boolean isStrict() {
        return strict;
    }

    public void setStrict(boolean strict) {
        this.strict = strict;
    }

    public boolean isParseBigDecimal() {
        return parseBigDecimal;
    }

    public void setParseBigDecimal(boolean newValue) {
        this.parseBigDecimal = newValue;
    }

    public RoundingMode getRoundingMode() {
        return roundingMode;
    }

    public void setRoundingMode(RoundingMode roundingMode) {
        if (roundingMode == null) {
            throw new NullPointerException();
        }
        this.roundingMode = roundingMode;
    }

    public void setMaximumIntegerDigits(int newValue) {
        setMaximumIntegerDigits0(newValue);
    }

    public void setMinimumIntegerDigits(int newValue) {
        setMinimumIntegerDigits0(newValue);
    }

    public void setMaximumFractionDigits(int newValue) {
        setMaximumFractionDigits0(newValue);
    }

    public void setMinimumFractionDigits(int newValue) {
        setMinimumFractionDigits0(newValue);
    }

    private void setMaximumIntegerDigits0(int newValue) {
        maximumIntegerDigits = Math.max(0, newValue);
        if (minimumIntegerDigits > maximumIntegerDigits) {
            minimumIntegerDigits = maximumIntegerDigits;
        }
        super.setMaximumIntegerDigits(Math.min(maximumIntegerDigits, DOUBLE_INTEGER_DIGITS));
        super.setMinimumIntegerDigits(Math.min(minimumIntegerDigits, DOUBLE_INTEGER_DIGITS));
    }

    private void setMinimumIntegerDigits0(int newValue) {
        minimumIntegerDigits = Math.max(0, newValue);
        if (minimumIntegerDigits > maximumIntegerDigits) {
            maximumIntegerDigits = minimumIntegerDigits;
        }
        super.setMaximumIntegerDigits(Math.min(maximumIntegerDigits, DOUBLE_INTEGER_DIGITS));
        super.setMinimumIntegerDigits(Math.min(minimumIntegerDigits, DOUBLE_INTEGER_DIGITS));
    }

    private void setMaximumFractionDigits0(int newValue) {
        maximumFractionDigits = Math.max(0, newValue);
        if (minimumFractionDigits > maximumFractionDigits) {
            minimumFractionDigits = maximumFractionDigits;
        }
        super.setMaximumFractionDigits(Math.min(maximumFractionDigits, DOUBLE_FRACTION_DIGITS));
        super.setMinimumFractionDigits(Math.min(minimumFractionDigits, DOUBLE_FRACTION_DIGITS));
    }

    private void setMinimumFractionDigits0(int newValue) {
        minimumFractionDigits = Math.max(0, newValue);
        if (minimumFractionDigits > maximumFractionDigits) {
            maximumFractionDigits = minimumFractionDigits;
        }
        super.setMaximumFractionDigits(Math.min(maximumFractionDigits, DOUBLE_FRACTION_DIGITS));
        super.setMinimumFractionDigits(Math.min(minimumFractionDigits, DOUBLE_FRACTION_DIGITS));
    }

    public int getMaximumIntegerDigits() {
        return maximumIntegerDigits;
    }

    public int getMinimumIntegerDigits() {
        return minimumIntegerDigits;
    }

    public int getMaximumFractionDigits() {
        return maximumFractionDigits;
    }

    public int getMinimumFractionDigits() {
        return minimumFractionDigits;
    }

    public Object clone() {
        DecimalFormat copy = (DecimalFormat) super.clone();
        copy.symbols = (DecimalFormatSymbols) symbols.clone();
        return copy;
    }

    public boolean equals(Object obj) {
        if (!super.equals(obj)) {
            return false;
        }
        DecimalFormat other = (DecimalFormat) obj;
        return positivePrefix.equals(other.positivePrefix) && positiveSuffix.equals(other.positiveSuffix)
                && negativePrefix.equals(other.negativePrefix) && negativeSuffix.equals(other.negativeSuffix)
                && java.util.Objects.equals(positivePrefixPattern, other.positivePrefixPattern)
                && java.util.Objects.equals(positiveSuffixPattern, other.positiveSuffixPattern)
                && java.util.Objects.equals(negativePrefixPattern, other.negativePrefixPattern)
                && java.util.Objects.equals(negativeSuffixPattern, other.negativeSuffixPattern)
                && multiplier == other.multiplier && groupingSize == other.groupingSize
                && decimalSeparatorAlwaysShown == other.decimalSeparatorAlwaysShown
                && parseBigDecimal == other.parseBigDecimal
                && useExponentialNotation == other.useExponentialNotation
                && minExponentDigits == other.minExponentDigits && roundingMode == other.roundingMode
                && strict == other.strict && maximumIntegerDigits == other.maximumIntegerDigits
                && minimumIntegerDigits == other.minimumIntegerDigits
                && maximumFractionDigits == other.maximumFractionDigits
                && minimumFractionDigits == other.minimumFractionDigits && symbols.equals(other.symbols);
    }

    public int hashCode() {
        return super.hashCode() * 37 + positivePrefix.hashCode();
    }

    /** The class, the symbols' locale in English words and the pattern; a line break after it. */
    public String toString() {
        return "DecimalFormat [locale: \"" + displayName(symbols.getLocale()) + "\", pattern: \"" + toPattern()
                + "\"]\n";
    }

    static String displayName(Locale locale) {
        String language = locale.getLanguage();
        String country = locale.getCountry();
        String name = language.equals("en") ? "English" : language;
        String region = country.equals("US") ? "United States"
                : country.equals("GB") ? "United Kingdom" : country.equals("CA") ? "Canada" : null;
        if (rontolisp.internal.Locales.foreign()) {
            if (region == null && !country.isEmpty() || !locale.getScript().isEmpty()
                    || !locale.getVariant().isEmpty()) {
                throw rontolisp.internal.Locales.refused("the name of a locale", locale);
            }
        }
        return country.isEmpty() ? name : name.isEmpty() ? region : name + " (" + region + ")";
    }

    // ---- writing

    public final StringBuffer format(Object number, StringBuffer toAppendTo, FieldPosition pos) {
        if (number instanceof Long || number instanceof Integer || number instanceof Short || number instanceof Byte
                || number instanceof AtomicInteger || number instanceof AtomicLong) {
            return format(((Number) number).longValue(), toAppendTo, pos);
        }
        String exact = rontolisp.internal.Exact.plain(number);
        if (exact != null) {
            Digits digits = Digits.of(exact);
            digits.times(multiplier);
            return written(digits, toAppendTo, pos, Integer.MAX_VALUE, Integer.MAX_VALUE);
        }
        if (number instanceof Number n) {
            return format(n.doubleValue(), toAppendTo, pos);
        }
        throw new IllegalArgumentException("Cannot format given Object as a Number");
    }

    public StringBuffer format(double number, StringBuffer result, FieldPosition fieldPosition) {
        int start = result.length();
        Fields fields = new Fields(start);
        if (number != number) {
            fields.mark(Fields.INTEGER, start);
            result.append(symbols.getNaN());
            fields.end(Fields.INTEGER, result.length());
            fields.set(fieldPosition);
            return result;
        }
        if (multiplier != 1) {
            number *= multiplier;
        }
        boolean negative = number < 0 || number == 0 && 1 / number < 0;
        if (Double.isInfinite(number)) {
            prefix(result, negative, fields);
            fields.mark(Fields.INTEGER, result.length());
            result.append(symbols.getInfinity());
            fields.end(Fields.INTEGER, result.length());
            suffix(result, negative, fields);
            fields.set(fieldPosition);
            return result;
        }
        Digits digits = Digits.of(number);
        written(digits, result, fields, DOUBLE_INTEGER_DIGITS, DOUBLE_FRACTION_DIGITS, number);
        fields.set(fieldPosition);
        return result;
    }

    public StringBuffer format(long number, StringBuffer result, FieldPosition fieldPosition) {
        Digits digits = Digits.of(number);
        digits.times(multiplier);
        return written(digits, result, fieldPosition, DOUBLE_INTEGER_DIGITS, DOUBLE_FRACTION_DIGITS);
    }

    private StringBuffer written(Digits digits, StringBuffer result, FieldPosition fieldPosition, int integerLimit,
            int fractionLimit) {
        Fields fields = new Fields(result.length());
        written(digits, result, fields, integerLimit, fractionLimit, 0);
        fields.set(fieldPosition);
        return result;
    }

    private void prefix(StringBuffer result, boolean negative, Fields fields) {
        String text = negative ? negativePrefix : positivePrefix;
        String pattern = negative ? negativePrefixPattern : positivePrefixPattern;
        fields.affix(result.length(), pattern, text, symbols);
        result.append(text);
    }

    private void suffix(StringBuffer result, boolean negative, Fields fields) {
        String text = negative ? negativeSuffix : positiveSuffix;
        String pattern = negative ? negativeSuffixPattern : positiveSuffixPattern;
        fields.affix(result.length(), pattern, text, symbols);
        result.append(text);
    }

    /**
     * Writes a number's digits: rounded where the settings cut it, ties of a double's
     * digits decided by the double (given; 0 for any other number).
     */
    private void written(Digits digits, StringBuffer result, Fields fields, int integerLimit, int fractionLimit,
            double exactly) {
        boolean negative = digits.negative;
        int maxInt = Math.min(maximumIntegerDigits, integerLimit);
        int minInt = Math.min(minimumIntegerDigits, integerLimit);
        int maxFrac = Math.min(maximumFractionDigits, fractionLimit);
        int minFrac = Math.min(minimumFractionDigits, fractionLimit);
        boolean currency = currencyFormat();
        char decimal = currency ? symbols.getMonetaryDecimalSeparator() : symbols.getDecimalSeparator();
        char grouping = currency ? symbols.getMonetaryGroupingSeparator() : symbols.getGroupingSeparator();
        char zero = symbols.getZeroDigit();
        if (useExponentialNotation) {
            int significant = maxInt + maxFrac;
            if (significant < 0) {
                significant = Integer.MAX_VALUE;
            }
            digits.round(significant, roundingMode, exactly, true);
            prefix(result, negative, fields);
            scientific(digits, result, fields, maxInt, minInt, maxFrac, minFrac, decimal, zero);
            suffix(result, negative, fields);
            return;
        }
        digits.round((int) Math.min((long) digits.point + maxFrac, Integer.MAX_VALUE), roundingMode, exactly, false);
        prefix(result, negative, fields);
        int count = Math.max(digits.point, 0);
        // the integer digits: the last maxInt of them, padded to minInt
        int shown = Math.min(count, maxInt);
        int written = Math.max(shown, minInt);
        int fractions = Math.max(digits.length() - digits.point, 0);
        fractions = Math.min(Math.max(fractions, minFrac), maxFrac);
        // nothing else written: a zero
        boolean lone = written == 0 && fractions == 0;
        if (lone) {
            written = 1;
        }
        boolean grouped = isGroupingUsed() && groupingSize > 0;
        fields.mark(Fields.INTEGER, result.length());
        for (int i = written; i > 0; i--) {
            // the digit standing i places before the point
            int index = digits.point - i;
            result.append((char) (zero + (lone ? 0 : digits.at(index))));
            if (grouped && i > 1 && (i - 1) % groupingSize == 0) {
                fields.mark(Fields.GROUPING, result.length());
                result.append(grouping);
                fields.end(Fields.GROUPING, result.length());
            }
        }
        fields.end(Fields.INTEGER, result.length());
        if (fractions > 0 || decimalSeparatorAlwaysShown) {
            fields.mark(Fields.DECIMAL, result.length());
            result.append(decimal);
            fields.end(Fields.DECIMAL, result.length());
        }
        fields.mark(Fields.FRACTION, result.length());
        for (int i = 0; i < fractions; i++) {
            result.append((char) (zero + digits.at(digits.point + i)));
        }
        fields.end(Fields.FRACTION, result.length());
        suffix(result, negative, fields);
    }

    /** The digits as a mantissa and an exponent. */
    private void scientific(Digits digits, StringBuffer result, Fields fields, int maxInt, int minInt, int maxFrac,
            int minFrac, char decimal, char zero) {
        int exponent;
        int integers;
        boolean engineering = maxInt > minInt && maxInt > 1;
        if (digits.length() == 0) {
            exponent = 0;
            integers = engineering ? 1 : minInt;
        }
        else if (engineering) {
            // the exponent a multiple of maxInt, at most the place of the first digit
            int lead = digits.point - 1;
            exponent = Math.floorDiv(lead, maxInt) * maxInt;
            integers = digits.point - exponent;
        }
        else {
            exponent = digits.point - minInt;
            integers = minInt;
        }
        int significant = digits.length();
        int minSignificant = minInt + minFrac;
        int fractions = Math.max(Math.max(significant, minSignificant) - integers, 0);
        fields.mark(Fields.INTEGER, result.length());
        for (int i = 0; i < integers; i++) {
            result.append((char) (zero + digits.at(i)));
        }
        fields.end(Fields.INTEGER, result.length());
        if (fractions > 0 || decimalSeparatorAlwaysShown) {
            fields.mark(Fields.DECIMAL, result.length());
            result.append(decimal);
            fields.end(Fields.DECIMAL, result.length());
        }
        fields.mark(Fields.FRACTION, result.length());
        for (int i = 0; i < fractions; i++) {
            result.append((char) (zero + digits.at(integers + i)));
        }
        fields.end(Fields.FRACTION, result.length());
        fields.mark(Fields.EXPONENT_SYMBOL, result.length());
        result.append(symbols.getExponentSeparator());
        fields.end(Fields.EXPONENT_SYMBOL, result.length());
        if (digits.length() == 0) {
            exponent = 0;
        }
        if (exponent < 0) {
            fields.mark(Fields.EXPONENT_SIGN, result.length());
            result.append(symbols.getMinusSign());
            fields.end(Fields.EXPONENT_SIGN, result.length());
        }
        String written = Integer.toString(Math.abs(exponent));
        fields.mark(Fields.EXPONENT, result.length());
        for (int i = written.length(); i < minExponentDigits; i++) {
            result.append(zero);
        }
        for (int i = 0; i < written.length(); i++) {
            result.append((char) (zero + written.charAt(i) - '0'));
        }
        fields.end(Fields.EXPONENT, result.length());
    }

    /**
     * The decimal digits of a number: significant digits with no zero at either end, the
     * place of the point among them (the value is 0.d1d2.. times ten to it) and a sign.
     */
    private static final class Digits {

        final StringBuilder digits = new StringBuilder();

        int point;

        boolean negative;

        int length() {
            return digits.length();
        }

        /** The digit at an index, 0 outside the digits. */
        int at(int index) {
            return index < 0 || index >= digits.length() ? 0 : digits.charAt(index) - '0';
        }

        /** Reads a plain text of digits: a sign, digits, a point. */
        static Digits of(String text) {
            Digits d = new Digits();
            int i = 0;
            if (text.startsWith("-")) {
                d.negative = true;
                i = 1;
            }
            int point = -1;
            for (; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c == '.') {
                    point = d.digits.length();
                }
                else {
                    d.digits.append(c);
                }
            }
            d.point = point < 0 ? d.digits.length() : point;
            d.trim();
            return d;
        }

        static Digits of(long value) {
            Digits d = of(Long.toString(value));
            return d;
        }

        /**
         * The digits of a double: the shortest that read back as it, but for a whole
         * number from 2^53 to 2^63 its own digits with the last one or two rounded half
         * up as its exponent grows.
         */
        static Digits of(double value) {
            boolean negative = value < 0 || value == 0 && 1 / value < 0;
            double a = Math.abs(value);
            long bits = Double.doubleToRawLongBits(a);
            int exponent = (int) (bits >>> 52) - 1023;
            Digits d;
            if (exponent >= 53 && exponent <= 62) {
                long whole = (long) a;
                long unit = exponent >= 61 ? 100 : exponent >= 58 ? 10 : 1;
                long kept = whole / unit;
                if (whole % unit * 2 >= unit && unit > 1) {
                    kept++;
                }
                d = of(Long.toString(kept * unit));
            }
            else {
                String shortest = Double.toString(a);
                int e = shortest.indexOf('E');
                d = of(e < 0 ? shortest : shortest.substring(0, e));
                if (e >= 0 && d.digits.length() > 0) {
                    d.point += Integer.parseInt(shortest.substring(e + 1));
                }
            }
            d.negative = negative;
            return d;
        }

        /** Takes away the zeros at both ends. */
        void trim() {
            int lead = 0;
            while (lead < digits.length() && digits.charAt(lead) == '0') {
                lead++;
            }
            if (lead == digits.length()) {
                digits.setLength(0);
                point = 0;
                return;
            }
            digits.delete(0, lead);
            point -= lead;
            int end = digits.length();
            while (digits.charAt(end - 1) == '0') {
                end--;
            }
            digits.setLength(end);
        }

        /** Multiplies by an int, exactly. */
        void times(int multiplier) {
            if (multiplier == 1) {
                return;
            }
            if (multiplier < 0) {
                negative = !negative;
            }
            long m = Math.abs((long) multiplier);
            StringBuilder product = new StringBuilder();
            long carry = 0;
            for (int i = digits.length() - 1; i >= 0; i--) {
                long p = (digits.charAt(i) - '0') * m + carry;
                product.append((char) ('0' + p % 10));
                carry = p / 10;
            }
            int grown = 0;
            while (carry > 0) {
                product.append((char) ('0' + carry % 10));
                carry /= 10;
                grown++;
            }
            product.reverse();
            digits.setLength(0);
            digits.append(product);
            point += grown;
            trim();
            if (digits.length() == 0) {
                negative = false;
            }
        }

        /**
         * Keeps the digits before an index, rounded in a mode; a tie of a double's digits
         * is decided by the double. A number whose first digit stands two or more places
         * past the last kept is zero in every mode; one more with no digit kept is one
         * unit there or zero.
         */
        void round(int keep, RoundingMode mode, double exactly, boolean significant) {
            if (keep >= digits.length()) {
                return;
            }
            if (keep < 0 && !significant) {
                digits.setLength(0);
                point = 0;
                return;
            }
            int first = digits.charAt(keep) - '0';
            boolean more = keep + 1 < digits.length();
            boolean odd = keep > 0 && (digits.charAt(keep - 1) - '0') % 2 == 1;
            boolean up;
            switch (mode) {
                case UP -> up = true;
                case DOWN -> up = false;
                case CEILING -> up = !negative;
                case FLOOR -> up = negative;
                case UNNECESSARY -> throw new ArithmeticException(
                        "Rounding needed with the rounding mode being set to RoundingMode.UNNECESSARY");
                default -> {
                    if (first != 5 || more) {
                        up = first >= 5;
                    }
                    else {
                        // the digits end in a 5 there: the double's own value decides, but a
                        // whole number below 2^63 rounds away from zero in every mode
                        double a = Math.abs(exactly);
                        int side = a == 0 ? 0 : a < 9.223372036854775807E18 && a == Math.rint(a) ? 1
                                : side(a, Long.parseLong(digits.toString()), point - digits.length());
                        up = side > 0 || side == 0 && (mode == RoundingMode.HALF_UP
                                || mode == RoundingMode.HALF_EVEN && odd);
                    }
                }
            }
            digits.setLength(keep);
            if (up) {
                int i = keep - 1;
                while (i >= 0 && digits.charAt(i) == '9') {
                    digits.setCharAt(i, '0');
                    i--;
                }
                if (i < 0) {
                    digits.insert(0, '1');
                    point++;
                }
                else {
                    digits.setCharAt(i, (char) (digits.charAt(i) + 1));
                }
            }
            trim0();
        }

        /** Takes away the zeros at the end, keeping the point. */
        private void trim0() {
            int end = digits.length();
            while (end > 0 && digits.charAt(end - 1) == '0') {
                end--;
            }
            digits.setLength(end);
            if (end == 0) {
                point = 0;
            }
        }
    }

    /**
     * Whether a double stands above (1), at (0) or below (-1) a whole number times ten to
     * a power: its own binary value against the decimal, exactly.
     */
    private static native int side(double value, long digits, int power);

    /** Where each field of a number written begins and ends, as a FieldPosition asks. */
    private static final class Fields {

        static final int INTEGER = 0;

        static final int FRACTION = 1;

        static final int DECIMAL = 2;

        static final int GROUPING = 3;

        static final int EXPONENT_SYMBOL = 4;

        static final int EXPONENT_SIGN = 5;

        static final int EXPONENT = 6;

        static final int SIGN = 7;

        static final int PERCENT = 8;

        static final int PER_MILL = 9;

        static final int CURRENCY = 10;

        final int[] begin = new int[11];

        final int[] end = new int[11];

        final boolean[] seen = new boolean[11];

        final int start;

        Fields(int start) {
            this.start = start;
        }

        void mark(int field, int at) {
            if (!seen[field]) {
                begin[field] = at;
                end[field] = at;
            }
        }

        void end(int field, int at) {
            if (!seen[field]) {
                end[field] = at;
                seen[field] = true;
            }
        }

        /** The symbols of an affix written at an index: each the first of its kind. */
        void affix(int at, String pattern, String text, DecimalFormatSymbols symbols) {
            if (pattern == null) {
                return;
            }
            int index = at;
            for (int i = 0; i < pattern.length(); i++) {
                char c = pattern.charAt(i);
                if (c != MARK) {
                    index++;
                    continue;
                }
                char symbol = pattern.charAt(++i);
                String written;
                int field;
                if (symbol == MARK) {
                    index++;
                    continue;
                }
                else if (symbol == DecimalFormat.PERCENT) {
                    written = String.valueOf(symbols.getPercent());
                    field = PERCENT;
                }
                else if (symbol == PER_MILL_SYMBOL) {
                    written = String.valueOf(symbols.getPerMill());
                    field = PER_MILL;
                }
                else if (symbol == DecimalFormat.CURRENCY) {
                    written = symbols.getCurrencySymbol();
                    field = CURRENCY;
                }
                else if (symbol == DecimalFormat.CODE) {
                    written = symbols.getInternationalCurrencySymbol();
                    field = CURRENCY;
                }
                else {
                    written = String.valueOf(symbols.getMinusSign());
                    field = SIGN;
                }
                mark(field, index);
                end(field, index + written.length());
                index += written.length();
            }
        }

        private static final char PER_MILL_SYMBOL = DecimalFormat.PER_MILL;

        /** Sets a position to its field, by its attribute or else its number. */
        void set(FieldPosition position) {
            Format.Field attribute = position.getFieldAttribute();
            int field;
            if (attribute != null) {
                field = attribute == NumberFormat.Field.INTEGER ? INTEGER
                        : attribute == NumberFormat.Field.FRACTION ? FRACTION
                                : attribute == NumberFormat.Field.DECIMAL_SEPARATOR ? DECIMAL
                                        : attribute == NumberFormat.Field.GROUPING_SEPARATOR ? GROUPING
                                                : attribute == NumberFormat.Field.EXPONENT_SYMBOL ? EXPONENT_SYMBOL
                                                        : attribute == NumberFormat.Field.EXPONENT_SIGN ? EXPONENT_SIGN
                                                                : attribute == NumberFormat.Field.EXPONENT ? EXPONENT
                                                                        : attribute == NumberFormat.Field.SIGN ? SIGN
                                                                                : attribute == NumberFormat.Field.PERCENT
                                                                                        ? PERCENT
                                                                                        : attribute == NumberFormat.Field.PERMILLE
                                                                                                ? PER_MILL
                                                                                                : attribute == NumberFormat.Field.CURRENCY
                                                                                                        ? CURRENCY : -1;
            }
            else {
                field = position.getField() == NumberFormat.INTEGER_FIELD ? INTEGER
                        : position.getField() == NumberFormat.FRACTION_FIELD ? FRACTION : -1;
            }
            if (field < 0) {
                return;
            }
            position.setBeginIndex(seen[field] ? begin[field] : 0);
            position.setEndIndex(seen[field] ? end[field] : 0);
        }
    }

    // ---- reading

    /**
     * Reads a number from a position: NaN there, else the longer of the two prefixes (both
     * where they are as long), infinity or the digits, and the longer of the suffixes of
     * the prefixes read. A digit is the symbols' or any Unicode decimal digit; grouping
     * separators are skipped before the point, and give back the place of the ones no
     * digit follows; the exponent's sign is the minus sign alone. A whole number that a
     * long holds is a Long, any other a Double, or a BigDecimal where asked; a multiplier
     * divides it.
     */
    public Number parse(String text, ParsePosition pos) {
        int start = pos.getIndex();
        if (start < 0) {
            return null;
        }
        if (strict) {
            throw new UnsupportedOperationException(
                    "strict parsing of a DecimalFormat is not supported by the experimental Java subset yet");
        }
        String nan = symbols.getNaN();
        if (text.startsWith(nan, start)) {
            pos.setIndex(start + nan.length());
            return Double.valueOf(Double.NaN);
        }
        boolean positive = text.startsWith(positivePrefix, start);
        boolean negative = text.startsWith(negativePrefix, start);
        if (positive && negative) {
            if (positivePrefix.length() > negativePrefix.length()) {
                negative = false;
            }
            else if (positivePrefix.length() < negativePrefix.length()) {
                positive = false;
            }
        }
        if (!positive && !negative) {
            pos.setErrorIndex(start);
            return null;
        }
        int at = start + (positive ? positivePrefix.length() : negativePrefix.length());
        String infinity = symbols.getInfinity();
        Read read = null;
        if (text.startsWith(infinity, at)) {
            at += infinity.length();
        }
        else {
            read = read(text, at);
            if (read == null) {
                pos.setErrorIndex(start);
                return null;
            }
            at = read.end;
        }
        boolean positiveSuffixed = positive && text.startsWith(positiveSuffix, at);
        boolean negativeSuffixed = negative && text.startsWith(negativeSuffix, at);
        if (positiveSuffixed && negativeSuffixed) {
            if (positiveSuffix.length() > negativeSuffix.length()) {
                negativeSuffixed = false;
            }
            else if (positiveSuffix.length() < negativeSuffix.length()) {
                positiveSuffixed = false;
            }
        }
        if (!positiveSuffixed && !negativeSuffixed) {
            pos.setErrorIndex(at);
            return null;
        }
        boolean minus = !positiveSuffixed;
        pos.setIndex(at + (positiveSuffixed ? positiveSuffix.length() : negativeSuffix.length()));
        if (read != null && read.point >= 0 && isParseIntegerOnly()) {
            // reading whole numbers, the number ends at its point
            pos.setIndex(read.point);
        }
        if (read == null) {
            return Double.valueOf(minus ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY);
        }
        return read.value(this, minus);
    }

    /**
     * The digits read: as written, how many stand after the point, the exponent, where
     * the number ends and where its point stands (-1 for none).
     */
    private static final class Read {

        final StringBuilder digits = new StringBuilder();

        int fractions;

        long exponent;

        int end;

        int point = -1;

        /** The number read, with its sign, divided by the format's multiplier. */
        Number value(DecimalFormat format, boolean minus) {
            int multiplier = format.multiplier;
            boolean integerOnly = format.isParseIntegerOnly();
            if (integerOnly && point >= 0) {
                // whole numbers: the digits before the point, no exponent
                digits.setLength(digits.length() - fractions);
                fractions = 0;
                exponent = 0;
                if (digits.length() == 0) {
                    digits.append('0');
                }
            }
            // the digits as a whole number times ten to a power, no zero leading
            int lead = 0;
            while (lead < digits.length() - 1 && digits.charAt(lead) == '0') {
                lead++;
            }
            String whole = digits.substring(lead);
            long power = exponent - fractions;
            boolean zero = whole.equals("0");
            // the question alone is a condition the lowering folds
            if (bigDecimals()) {
                if (format.parseBigDecimal) {
                    return big((minus && !zero ? "-" : "") + whole + "E" + power, multiplier, format.roundingMode);
                }
            }
            if (zero && minus && !integerOnly) {
                double z = -0.0;
                return Double.valueOf(multiplier == 1 ? z : z / multiplier);
            }
            // a whole number a long holds
            String integer = null;
            if (zero) {
                integer = "0";
            }
            else if (power >= 0 && whole.length() + power <= 19) {
                integer = whole + "0".repeat((int) power);
            }
            else if (power < 0 && -power < whole.length()) {
                int cut = (int) (whole.length() + power);
                boolean round = true;
                for (int i = cut; i < whole.length() && round; i++) {
                    round = whole.charAt(i) == '0';
                }
                if (round && cut <= 19) {
                    integer = whole.substring(0, cut);
                }
            }
            if (integer != null && (integer.length() < 19 || integer.length() == 19
                    && integer.compareTo(minus ? "9223372036854775808" : "9223372036854775807") <= 0)) {
                long value = integer.length() == 19 && minus && integer.equals("9223372036854775808")
                        ? Long.MIN_VALUE : minus ? -Long.parseLong(integer) : Long.parseLong(integer);
                if (multiplier == 1) {
                    return Long.valueOf(value);
                }
                if (multiplier != 0 && value % multiplier == 0 && !(value == Long.MIN_VALUE && multiplier == -1)) {
                    return Long.valueOf(value / multiplier);
                }
                return whole((double) value / multiplier, integerOnly);
            }
            double value = Double.parseDouble(whole + "E" + Math.max(Math.min(power, 100000), -100000));
            if (minus) {
                value = -value;
            }
            return multiplier == 1 ? Double.valueOf(value) : whole(value / multiplier, integerOnly);
        }

        /**
         * A BigDecimal of the digits, divided by a multiplier exactly, or at its own scale
         * in the format's rounding mode where the quotient has no end.
         */
        private static Number big(String text, int multiplier, RoundingMode mode) {
            java.math.BigDecimal value = new java.math.BigDecimal(text);
            if (multiplier == 1) {
                return value;
            }
            java.math.BigDecimal divisor = java.math.BigDecimal.valueOf(multiplier);
            try {
                return value.divide(divisor);
            }
            catch (ArithmeticException e) {
                return value.divide(divisor, value.scale(), mode);
            }
        }

        /**
         * A quotient as a Long where it is a whole number a long holds, else a Double;
         * reading whole numbers, its whole part.
         */
        private static Number whole(double value, boolean integerOnly) {
            if (integerOnly && !Double.isNaN(value) && !Double.isInfinite(value)) {
                return Long.valueOf((long) value);
            }
            if (value == Math.rint(value) && Math.abs(value) < 9.223372036854775807E18
                    && !(value == 0 && 1 / value < 0)) {
                return Long.valueOf((long) value);
            }
            return Double.valueOf(value);
        }
    }

    /**
     * Whether the program can ask a format for a BigDecimal (it reaches
     * setParseBigDecimal): one that cannot holds nothing of BigDecimal for a reading.
     */
    private static native boolean bigDecimals();

    /** The digits from a position, or null where there are none. */
    private Read read(String text, int from) {
        boolean currency = currencyFormat();
        char decimal = currency ? symbols.getMonetaryDecimalSeparator() : symbols.getDecimalSeparator();
        char grouping = currency ? symbols.getMonetaryGroupingSeparator() : symbols.getGroupingSeparator();
        char zero = symbols.getZeroDigit();
        String exponent = symbols.getExponentSeparator();
        boolean grouped = isGroupingUsed();
        Read read = new Read();
        boolean point = false;
        boolean any = false;
        // where a run of grouping separators no digit has followed began
        int back = -1;
        int i = from;
        while (i < text.length()) {
            char c = text.charAt(i);
            int digit = c - zero;
            if (digit < 0 || digit > 9) {
                digit = Character.digit(c, 10);
            }
            if (digit >= 0) {
                read.digits.append((char) ('0' + digit));
                if (point) {
                    read.fractions++;
                }
                any = true;
                back = -1;
                i++;
            }
            else if (c == decimal && !point) {
                point = true;
                read.point = i;
                back = -1;
                i++;
            }
            else if (c == grouping && grouped && !point) {
                if (back < 0) {
                    back = i;
                }
                i++;
            }
            else {
                if (any && text.startsWith(exponent, i)) {
                    int j = i + exponent.length();
                    boolean negative = j < text.length() && text.charAt(j) == symbols.getMinusSign();
                    if (negative) {
                        j++;
                    }
                    long value = 0;
                    boolean digits = false;
                    while (j < text.length()) {
                        char e = text.charAt(j);
                        int d = e - zero;
                        if (d < 0 || d > 9) {
                            d = Character.digit(e, 10);
                        }
                        if (d < 0) {
                            break;
                        }
                        digits = true;
                        if (value < 1000000000000L) {
                            value = value * 10 + d;
                        }
                        j++;
                    }
                    if (digits) {
                        read.exponent = negative ? -value : value;
                        i = j;
                    }
                }
                break;
            }
        }
        // reading whole numbers, a number needs a digit before its point
        if (!any || isParseIntegerOnly() && point && read.digits.length() == read.fractions) {
            return null;
        }
        read.end = back >= 0 ? back : i;
        return read;
    }
}
