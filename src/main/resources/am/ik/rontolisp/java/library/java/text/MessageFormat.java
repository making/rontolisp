// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// A pattern of text and arguments {n}, an argument of the format type number, choice, date
// or time written by a NumberFormat, a ChoiceFormat or a SimpleDateFormat. What the
// specification leaves to the implementation -- the refusals' words, the largest index,
// the quotes toPattern writes, how a number and a date with no format type print, which
// style a format is written back as, which styles are trimmed, the hash code (the text's)
// -- is a JDK 25's answers to a grid of patterns and arguments (.kb/java-frontend.md, "The
// library"; .todo/artefacts of k87, Messages.java, MessageStyles.java, MessageDates.java,
// MessageQuotes.java).
package java.text;

import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import rontolisp.internal.Cold;
import rontolisp.internal.Exact;

public class MessageFormat extends Format {

    /**
     * The format types a JDK knows, by their lower-case names: each but number, choice,
     * date and time refused by name, and those four in a program whose patterns cannot name
     * them.
     */
    private static final String[] TYPES = {"number", "choice", "date", "time", "list", "dtf_date", "dtf_time",
        "dtf_datetime",
        "basic_iso_date", "iso_date", "iso_date_time", "iso_instant", "iso_local_date", "iso_local_date_time",
        "iso_local_time", "iso_offset_date", "iso_offset_date_time", "iso_offset_time", "iso_ordinal_date",
        "iso_time", "iso_week_date", "iso_zoned_date_time", "rfc_1123_date_time"};

    /** One more than the largest argument index a pattern may name. */
    private static final int INDEXES = 10000;

    private Locale locale;

    /** The text before each argument, and after the last: one more than the arguments. */
    private String[] texts;

    /** The index of each argument, in the pattern's order. */
    private int[] indexes;

    /** The format of each argument, in the pattern's order; null for none. */
    private Format[] formats;

    public MessageFormat(String pattern) {
        this(pattern, rontolisp.internal.Locales.format());
    }

    public MessageFormat(String pattern, Locale locale) {
        this.locale = locale;
        applyPattern(pattern);
    }

    // what a format holds is replaced, never changed, by applyPattern; its formats are copied
    public Object clone() {
        MessageFormat copy = (MessageFormat) super.clone();
        copy.formats = new Format[formats.length];
        for (int i = 0; i < formats.length; i++) {
            copy.formats[i] = formats[i] == null ? null : (Format) formats[i].clone();
        }
        return copy;
    }

    public Locale getLocale() {
        return this.locale;
    }

    public void setLocale(Locale locale) {
        this.locale = locale;
    }

    public static String format(String pattern, Object... arguments) {
        return new MessageFormat(pattern).format(arguments);
    }

    /**
     * Reads a pattern. One that is refused leaves the format as it was.
     */
    public void applyPattern(String pattern) {
        ArrayList<String> texts = new ArrayList<>();
        ArrayList<Integer> indexes = new ArrayList<>();
        ArrayList<Format> formats = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        boolean quoted = false;
        int i = 0;
        while (i < pattern.length()) {
            char c = pattern.charAt(i++);
            if (c == '\'') {
                if (i < pattern.length() && pattern.charAt(i) == '\'') {
                    text.append(c);
                    i++;
                }
                else {
                    quoted = !quoted;
                }
            }
            else if (c == '{' && !quoted) {
                // the index, the type and the style, separated by the first two commas a
                // quote does not hold; a brace in them nests
                StringBuilder[] parts = {new StringBuilder(), new StringBuilder(), new StringBuilder()};
                int part = 0;
                int depth = 0;
                boolean held = false;
                while (true) {
                    if (i == pattern.length()) {
                        throw new IllegalArgumentException("Unmatched braces in the pattern.");
                    }
                    char d = pattern.charAt(i++);
                    if (d == '\'') {
                        held = !held;
                    }
                    else if (held) {
                        // as it is
                    }
                    else if (d == '}' && depth == 0) {
                        break;
                    }
                    else if (d == ',' && part < 2) {
                        part++;
                        continue;
                    }
                    else if (d == ' ' && part == 1 && parts[1].length() == 0) {
                        continue;
                    }
                    else if (d == '{') {
                        depth++;
                    }
                    else if (d == '}') {
                        depth--;
                    }
                    parts[part].append(d);
                }
                indexes.add(index(parts[0].toString()));
                formats.add(made(parts[1].toString(), parts[2].toString()));
                texts.add(text.toString());
                text.setLength(0);
            }
            else {
                text.append(c);
            }
        }
        texts.add(text.toString());
        this.texts = texts.toArray(new String[0]);
        this.indexes = new int[indexes.size()];
        for (int k = 0; k < this.indexes.length; k++) {
            this.indexes[k] = indexes.get(k);
        }
        this.formats = formats.toArray(new Format[0]);
    }

    /**
     * The format of a type and a style: none for no type, a NumberFormat of the locale for
     * number with no style or a keyword (trimmed, of either case), else a DecimalFormat of
     * the style as written; a ChoiceFormat of the style for choice; for date and time the
     * locale's of a style, else a SimpleDateFormat of the style as written. Any other type
     * a JDK knows is refused by name.
     */
    private Format made(String type, String style) {
        String name = type.trim().toLowerCase(Locale.ROOT);
        if (name.isEmpty()) {
            return null;
        }
        // where no pattern of the program can name number or choice, one no call of it
        // gives (a JUnit test's name) is refused as the other types are
        if (typed()) {
            Format format = subformat(name, style);
            if (format != null) {
                return format;
            }
        }
        if (dated()) {
            boolean time = name.equals("time");
            if (time || name.equals("date")) {
                return dateFormat(time, style);
            }
        }
        for (String known : TYPES) {
            if (known.equals(name)) {
                throw new UnsupportedOperationException("the format type " + type.trim()
                        + " of MessageFormat is not supported by the experimental Java subset yet");
            }
        }
        throw new IllegalArgumentException("unknown format type: " + type);
    }

    /** The format of the type number or choice and a style; null for another type. */
    private Format subformat(String name, String style) {
        if (name.equals("number")) {
            String keyword = style.trim().toLowerCase(Locale.ROOT);
            if (keyword.isEmpty()) {
                return NumberFormat.getInstance(this.locale);
            }
            if (keyword.equals("integer")) {
                return NumberFormat.getIntegerInstance(this.locale);
            }
            if (keyword.equals("currency")) {
                return NumberFormat.getCurrencyInstance(this.locale);
            }
            if (keyword.equals("percent")) {
                return NumberFormat.getPercentInstance(this.locale);
            }
            if (keyword.equals("compact_short") || keyword.equals("compact_long")) {
                throw new UnsupportedOperationException("the number style " + keyword
                        + " of MessageFormat is not supported by the experimental Java subset yet");
            }
            return new DecimalFormat(style, DecimalFormatSymbols.getInstance(this.locale));
        }
        if (name.equals("choice")) {
            return new ChoiceFormat(style);
        }
        return null;
    }

    /** The locale's format of a date or a time in a style, or the date format of a pattern. */
    private Format dateFormat(boolean time, String style) {
        String keyword = style.trim().toLowerCase(Locale.ROOT);
        int known = keyword.isEmpty() || keyword.equals("medium") ? DateFormat.MEDIUM
                : keyword.equals("short") ? DateFormat.SHORT
                        : keyword.equals("long") ? DateFormat.LONG : keyword.equals("full") ? DateFormat.FULL : -1;
        return new SimpleDateFormat(
                known < 0 ? style : DateFormat.pattern(time ? -1 : known, time ? known : -1, this.locale), this.locale);
    }

    private static int index(String digits) {
        int index;
        try {
            index = Integer.parseInt(digits);
        }
        catch (NumberFormatException e) {
            throw new IllegalArgumentException("can't parse argument number: " + digits, e);
        }
        if (index < 0) {
            throw new IllegalArgumentException("negative argument number: " + index);
        }
        if (index >= INDEXES) {
            throw new IllegalArgumentException(index + " exceeds the ArgumentIndex implementation limit");
        }
        return index;
    }

    /**
     * The pattern read back: a brace of the text quoted, a run of them in one quote, a
     * quote doubled.
     */
    @Cold
    public String toPattern() {
        StringBuilder pattern = new StringBuilder();
        for (int i = 0; i < this.texts.length; i++) {
            boolean quoted = false;
            String text = this.texts[i];
            for (int k = 0; k < text.length(); k++) {
                char c = text.charAt(k);
                if (c == '{') {
                    if (!quoted) {
                        pattern.append('\'');
                        quoted = true;
                    }
                    pattern.append(c);
                }
                else if (c == '\'') {
                    pattern.append("''");
                }
                else {
                    if (quoted) {
                        pattern.append('\'');
                        quoted = false;
                    }
                    pattern.append(c);
                }
            }
            if (quoted) {
                pattern.append('\'');
            }
            if (i < this.indexes.length) {
                pattern.append('{').append(this.indexes[i]);
                Format format = this.formats[i];
                if (format != null) {
                    written(pattern, format);
                }
                pattern.append('}');
            }
        }
        return pattern.toString();
    }

    /**
     * The type and style of a format written back: number, date or time and a keyword where
     * the format equals the locale's of it, else number, date or choice and its pattern with
     * its braces quoted; nothing for a format of another kind.
     */
    private void written(StringBuilder pattern, Format format) {
        if (decimals() && format instanceof DecimalFormat decimal) {
            decimal(pattern, decimal);
        }
        else if (choices() && format instanceof ChoiceFormat choice) {
            pattern.append(",choice");
            styled(pattern, choice.toPattern());
        }
        else if (dates() && format instanceof SimpleDateFormat date) {
            date(pattern, date);
        }
    }

    private void date(StringBuilder pattern, SimpleDateFormat date) {
        String text = date.toPattern();
        if (date.equals(new SimpleDateFormat(text, this.locale))) {
            // made as the locale's styles are: the one of this pattern, a date's before a time's
            for (int i = 0; i < 8; i++) {
                int style = i % 4;
                if (DateFormat.pattern(i < 4 ? style : -1, i < 4 ? -1 : style, this.locale).equals(text)) {
                    pattern.append(i < 4 ? ",date" : ",time");
                    if (style != DateFormat.MEDIUM) {
                        pattern.append(style == DateFormat.SHORT ? ",short" : style == DateFormat.LONG ? ",long" : ",full");
                    }
                    return;
                }
            }
        }
        pattern.append(",date");
        styled(pattern, text);
    }

    private void decimal(StringBuilder pattern, DecimalFormat decimal) {
        pattern.append(",number");
        if (this.locale != null) {
            if (decimal.equals(NumberFormat.getInstance(this.locale))) {
                return;
            }
            String keyword = decimal.equals(NumberFormat.getIntegerInstance(this.locale)) ? "integer"
                    : decimal.equals(NumberFormat.getCurrencyInstance(this.locale)) ? "currency"
                            : decimal.equals(NumberFormat.getPercentInstance(this.locale)) ? "percent" : null;
            if (keyword != null) {
                pattern.append(',').append(keyword);
                return;
            }
        }
        styled(pattern, decimal.toPattern());
    }

    /**
     * A style written after a comma: its braces and its quoted texts in quotes, opened and
     * closed only where the next character needs it, and a doubled quote as it is.
     */
    private static void styled(StringBuilder pattern, String style) {
        pattern.append(',');
        boolean quoted = false;
        boolean open = false;
        for (int i = 0; i < style.length(); i++) {
            char c = style.charAt(i);
            if (c == '\'') {
                if (i + 1 < style.length() && style.charAt(i + 1) == c) {
                    pattern.append("''");
                    i++;
                }
                else {
                    quoted = !quoted;
                }
            }
            else {
                if (open != (quoted || c == '{' || c == '}')) {
                    pattern.append('\'');
                    open = !open;
                }
                pattern.append(c);
            }
        }
        if (open) {
            pattern.append('\'');
        }
    }

    public void setFormatsByArgumentIndex(Format[] newFormats) {
        for (int i = 0; i < this.indexes.length; i++) {
            int index = this.indexes[i];
            if (index < newFormats.length) {
                this.formats[i] = newFormats[index];
            }
        }
    }

    public void setFormats(Format[] newFormats) {
        int count = Math.min(newFormats.length, this.formats.length);
        for (int i = 0; i < count; i++) {
            this.formats[i] = newFormats[i];
        }
    }

    public void setFormatByArgumentIndex(int argumentIndex, Format newFormat) {
        for (int i = 0; i < this.indexes.length; i++) {
            if (this.indexes[i] == argumentIndex) {
                this.formats[i] = newFormat;
            }
        }
    }

    public void setFormat(int formatElementIndex, Format newFormat) {
        if (formatElementIndex < 0 || formatElementIndex >= this.formats.length) {
            throw new ArrayIndexOutOfBoundsException(formatElementIndex);
        }
        this.formats[formatElementIndex] = newFormat;
    }

    /** The formats by argument index, the last of an index's: up to the largest index. */
    public Format[] getFormatsByArgumentIndex() {
        int largest = -1;
        for (int index : this.indexes) {
            largest = Math.max(largest, index);
        }
        Format[] byIndex = new Format[largest + 1];
        for (int i = 0; i < this.indexes.length; i++) {
            byIndex[this.indexes[i]] = this.formats[i];
        }
        return byIndex;
    }

    public Format[] getFormats() {
        Format[] copy = new Format[this.formats.length];
        System.arraycopy(this.formats, 0, copy, 0, copy.length);
        return copy;
    }

    public final StringBuffer format(Object arguments, StringBuffer result, FieldPosition pos) {
        return format((Object[]) arguments, result, pos);
    }

    /**
     * The text of the pattern with each argument's in its place; an index past the
     * arguments is left as it was written. A choice's text holding a brace is a pattern
     * of the same arguments.
     */
    public final StringBuffer format(Object[] arguments, StringBuffer result, FieldPosition pos) {
        result.append(this.texts[0]);
        for (int i = 0; i < this.indexes.length; i++) {
            int index = this.indexes[i];
            if (arguments == null || index >= arguments.length) {
                result.append('{').append(index).append('}');
            }
            else {
                Object value = arguments[index];
                Format format = this.formats[i];
                if (value == null) {
                    result.append("null");
                }
                else if (format != null) {
                    String written = format.format(value);
                    // a chosen text holding a brace is a pattern of the same arguments
                    if (choices() && format instanceof ChoiceFormat && written.indexOf('{') >= 0) {
                        written = new MessageFormat(written, this.locale).format(arguments);
                    }
                    result.append(written);
                }
                else {
                    result.append(value instanceof Number number ? number(number)
                            : moments() ? moment(value) : String.valueOf(value));
                }
            }
            result.append(this.texts[i + 1]);
        }
        return result;
    }

    /**
     * Whether a pattern of the program can name number or choice: a constant one given to a
     * member taking one holds one, or one is computed where it runs (answered while
     * lowering). A program whose patterns name none holds nothing of NumberFormat.
     */
    private static native boolean typed();

    /**
     * Whether a pattern of the program can name date or time: a constant one holds one, or
     * one is computed in a program that hands a Date on as an object (answered while
     * lowering).
     */
    private static native boolean dated();

    /** Whether a message can hold a date format: one named, or one set (answered while lowering). */
    private static native boolean dates();

    /**
     * Whether a message may be given a Date: the program hands one on as an object (answered
     * while lowering).
     */
    private static native boolean moments();

    /** Whether the program makes a DecimalFormat (answered while lowering). */
    private static native boolean decimals();

    /** Whether the program makes a ChoiceFormat (answered while lowering). */
    private static native boolean choices();

    /** Reading a message back is not here yet: refused by name. */
    public Object parseObject(String source, ParsePosition pos) {
        throw new UnsupportedOperationException(
                "parseObject of MessageFormat is not supported by the experimental Java subset yet");
    }

    @Cold
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (obj == null || getClass() != obj.getClass()) {
            return false;
        }
        MessageFormat other = (MessageFormat) obj;
        return java.util.Arrays.equals(this.texts, other.texts) && java.util.Arrays.equals(this.indexes, other.indexes)
                && java.util.Objects.equals(this.locale, other.locale)
                && java.util.Arrays.equals(this.formats, other.formats);
    }

    /** The hash code of the pattern's text, its arguments taken out. */
    @Cold
    public int hashCode() {
        StringBuilder text = new StringBuilder();
        for (String piece : this.texts) {
            text.append(piece);
        }
        return text.toString().hashCode();
    }

    /** The class, the locale in English words and the pattern; a line break after it. */
    public String toString() {
        return "MessageFormat [locale: \"" + (this.locale == null ? "null" : LocaleNames.of(this.locale))
                + "\", pattern: \"" + toPattern() + "\"]\n";
    }

    /** A value with no format type: a date in the locale's short styles, any other as its text. */
    private String moment(Object value) {
        return value instanceof Date date
                ? new SimpleDateFormat(DateFormat.pattern(DateFormat.SHORT, DateFormat.SHORT, this.locale), this.locale)
                    .format(date)
                : String.valueOf(value);
    }

    /** A number as the root and English locales write one: grouped by three. */
    private String number(Number number) {
        if (this.locale == null) {
            throw new NullPointerException();
        }
        if (rontolisp.internal.Locales.foreign()) {
            rontolisp.internal.Locales.words("a number a MessageFormat writes", this.locale);
        }
        if (number instanceof Integer || number instanceof Long || number instanceof Short || number instanceof Byte
                || number instanceof AtomicInteger || number instanceof AtomicLong) {
            return grouped(Long.toString(number.longValue()));
        }
        if (number instanceof Exact exact) {
            return exactly(exact.written(3));
        }
        return decimal(number.doubleValue());
    }

    /**
     * A number written by its own digits (a BigInteger, a BigDecimal): at most three
     * after the point, those that are 0 left out.
     */
    private static String exactly(String digits) {
        int point = digits.indexOf('.');
        if (point < 0) {
            return grouped(digits);
        }
        int end = digits.length();
        while (digits.charAt(end - 1) == '0') {
            end--;
        }
        return grouped(digits.substring(0, point)) + (end - 1 > point ? digits.substring(point, end) : "");
    }

    /**
     * A double rounded half to even at three digits after the point, those that are 0 left
     * out. The digits are the shortest that read back as it, but for two rules a probe
     * found: a tie in them is decided by the double's own value, and a whole number from
     * 2^53 to 2^63 is its own digits with the last one or two rounded away as its
     * exponent grows.
     */
    private static String decimal(double x) {
        if (x != x) {
            return "NaN";
        }
        long bits = Double.doubleToRawLongBits(x);
        String sign = bits < 0 ? "-" : "";
        double a = Math.abs(x);
        if (a == Double.POSITIVE_INFINITY) {
            return sign + "\u221E";
        }
        int exponent = (int) ((bits >>> 52) & 0x7FF) - 1023;
        if (exponent >= 53 && exponent <= 62) {
            long whole = (long) a;
            long unit = exponent >= 61 ? 100 : exponent >= 58 ? 10 : 1;
            long kept = whole / unit;
            if (whole % unit * 2 >= unit && unit > 1) {
                kept++;
            }
            return sign + grouped(Long.toString(kept * unit));
        }
        // the shortest digits: n / 10^f, n with no 0 last while f > 0
        String shortest = Double.toString(a);
        long n = 0;
        int f = 0;
        boolean after = false;
        int i = 0;
        for (; i < shortest.length() && shortest.charAt(i) != 'E'; i++) {
            char c = shortest.charAt(i);
            if (c == '.') {
                after = true;
            }
            else {
                n = n * 10 + (c - '0');
                f += after ? 1 : 0;
            }
        }
        if (i < shortest.length()) {
            f -= Integer.parseInt(shortest.substring(i + 1));
        }
        while (f > 0 && n % 10 == 0) {
            n /= 10;
            f--;
        }
        if (exponent > 62) {
            return sign + grouped(n + "0".repeat(-f));
        }
        // below 2^53, so a thousand times it is a long
        long thousandths = 0;
        if (f <= 3) {
            thousandths = n * ten(3 - f);
        }
        else if (f - 3 < 19) {
            long unit = ten(f - 3);
            long q = n / unit;
            long r = n % unit;
            int c = Long.compare(r, unit / 2);
            if (c == 0) {
                // a tie, so n ends in its one 5 and f is 4: n / 10^4 against the double,
                // m * 2^-j, is m * 625 against n * 2^(j - 4)
                long m = (bits & 0xFFFFFFFFFFFFFL) | 0x10000000000000L;
                int j = 1075 - (exponent + 1023);
                c = Long.compare(m * 625, n << (j - 4));
            }
            thousandths = q + (c > 0 || c == 0 && q % 2 == 1 ? 1 : 0);
        }
        String text = sign + grouped(Long.toString(thousandths / 1000));
        int fraction = (int) (thousandths % 1000);
        if (fraction == 0) {
            return text;
        }
        String three = Integer.toString(fraction + 1000);
        int end = 4;
        while (three.charAt(end - 1) == '0') {
            end--;
        }
        return text + "." + three.substring(1, end);
    }

    private static long ten(int power) {
        long ten = 1;
        for (int i = 0; i < power; i++) {
            ten *= 10;
        }
        return ten;
    }

    /** Digits with a comma before each three from the right, past a sign. */
    private static String grouped(String digits) {
        int from = digits.startsWith("-") ? 1 : 0;
        StringBuilder text = new StringBuilder(digits.substring(0, from));
        for (int i = from; i < digits.length(); i++) {
            if (i > from && (digits.length() - i) % 3 == 0) {
                text.append(',');
            }
            text.append(digits.charAt(i));
        }
        return text.toString();
    }
}
