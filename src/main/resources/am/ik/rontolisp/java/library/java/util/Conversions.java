// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.TextStyle;
import java.time.temporal.ChronoField;
import java.time.temporal.TemporalAccessor;
import java.time.temporal.TemporalQueries;
import rontolisp.internal.Dates;
import rontolisp.internal.Exact;
import rontolisp.internal.Locales;

// The conversions of a format the run time does not write itself (%s %d %x %o %f %e %g
// %c %b %h are its own): %a, %t, a Formattable's %s and a BigInteger's or a
// BigDecimal's own digits. Each is a branch behind a question the lowering answers while
// it lowers this class (JavaIntrinsics): whether a control of the program can name the
// conversion, whether the program makes a class the branch reads. A program holds the
// branches it can take and no other; one taking none is handed no function at all. A
// format given a locale that may write otherwise than English is handed moreIn, the
// locale bound in (a %t's words, a Formattable's Formatter).
//
// What a specifier refuses of its flags, width and precision is refused before the
// format writes anything (JavaFormatControls, %java-format-walk): what is refused here
// is what an argument is refused, as the format reaches it.
final class Conversions {

    private Conversions() {
    }

    /** Whether a control of the program can name %g or %G. */
    private static native boolean generals();

    /** %a or %A. */
    private static native boolean hexes();

    /** %t or %T. */
    private static native boolean times();

    /** %tZ or %tc, which write a zone's name. */
    private static native boolean zoneTexts();

    /** Whether the program makes a BigInteger or a BigDecimal. */
    private static native boolean exacts();

    /** A zone that is no offset. */
    private static native boolean regions();

    /** A java.util.Date. */
    private static native boolean dates();

    /** Whether a format of the program can be given a long or a Date: an argument a %t reads in the host's zone. */
    private static native boolean millis();

    /** A TemporalAccessor. */
    private static native boolean temporals();

    /** A java.util.Calendar. */
    private static native boolean calendars();

    /** A Formattable. */
    private static native boolean formattables();

    /** The run time's conversion of a number by its own digits, null where it has none. */
    private static native String exact0(int conversion, String flags, int width, int precision, Object[] digits);

    /** The run time's %g of a number by its own digits. */
    private static native String exactGeneral0(int conversion, String flags, int width, int precision,
            Object[] digits);

    /** The run time's %f of a number by its own digits, before its flags. */
    private static native String fixed0(Object[] digits, int places);

    /** The run time's %e of one. */
    private static native String scientific0(Object[] digits, int places);

    /** The run time's %g of one, of so many digits and one more. */
    private static native String general0(Object[] digits, int places);

    // What a format of a constant control calls (JavaFormatPieces): of a number of any size
    // whose static type tells it is one, its text before the conversion's flags; of an
    // object that can be one, the conversion's text whole, null where it is none.

    static String exact(Object argument, int conversion, String flags, int width, int precision) {
        return argument instanceof Exact exact ? exact0(conversion, flags, width, precision, exact.digits()) : null;
    }

    static String exactGeneral(Object argument, int conversion, String flags, int width, int precision) {
        return argument instanceof Exact exact ? exactGeneral0(conversion, flags, width, precision, exact.digits())
                : null;
    }

    static String fixed(BigDecimal value, int places) {
        return fixed0(value.digits(), places);
    }

    static String scientific(BigDecimal value, int places) {
        return scientific0(value.digits(), places);
    }

    static String general(BigDecimal value, int places) {
        return general0(value.digits(), places);
    }

    static String whole(BigInteger value, int radix) {
        return value.toString(radix);
    }

    // What a %t of a constant control calls (JavaFormatTimes), its argument's type telling
    // the field: an array made where a word is asked for is fewer bytes than a held one.

    static String month(int month) {
        return new String[] { "January", "February", "March", "April", "May", "June", "July", "August", "September",
                "October", "November", "December" }[month - 1];
    }

    static String shortMonth(int month) {
        return new String[] { "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov",
                "Dec" }[month - 1];
    }

    /** A day of the week, 0 Sunday. */
    static String day(int day) {
        return new String[] { "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday" }[day];
    }

    static String shortDay(int day) {
        return new String[] { "Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat" }[day];
    }

    static int weekday(LocalDate date) {
        // 1970-01-01 was a Thursday
        return (int) Math.floorMod(date.toEpochDay() + 4, 7L);
    }

    static String zone(ZonedDateTime time) {
        ZoneId zone = time.getZone();
        if (regions() && !(zone instanceof ZoneOffset)) {
            return universal(zone.getId()) ? "GMT"
                    : new DateTimeFormatterBuilder().appendZoneText(TextStyle.SHORT).toFormatter().format(time);
        }
        return zone.getId();
    }

    /** UT and an offset behind UTC or UT, which a JDK's %tZ names GMT, whatever the locale. */
    private static boolean universal(String id) {
        return id.startsWith("UT") && !id.equals("UTC");
    }

    /**
     * Raises an exception of the format's as the run time raises its own: a refusal is
     * no object of the program's until a catch takes it, so a program that formats
     * holds no code throwing one (JavaLowering.RAISED).
     */
    private static native void refuse(String exception, String message);

    /** The run time's writing of a conversion's text: its case, its width. */
    private static native String written0(String text, int conversion, String flags, int width, int precision);

    /**
     * A conversion of the run time's format: its letter, the letter after a t or T (0
     * after any other), the flags, the
     * width (0 where none is given), the precision (-1 where none is given), the argument
     * and what the format is written to -- the builder of String.format or the
     * Formatter. Answers the text, or null where the conversion is the run time's own, as
     * that of a null is.
     */
    static String more(int conversion, int suffix, String flags, int width, int precision,
            Object argument, Object out) {
        if (argument == null) {
            return null;
        }
        char c = (char) conversion;
        char kind = lower(c);
        if (exacts() && argument instanceof Exact exact) {
            String text = generals() && kind == 'g'
                    ? exactGeneral0(conversion, flags, width, precision, exact.digits())
                    : exact0(conversion, flags, width, precision, exact.digits());
            if (text != null) {
                return text;
            }
        }
        // a double's digits are the run time's, the class of what is none is named here
        if (generals() && kind == 'g' && !(argument instanceof Double) && !(argument instanceof Float)) {
            mismatched(kind, argument);
        }
        if (hexes() && kind == 'a') {
            return written0(hex(real(argument, c), flags, width, precision), conversion, flags, width, -1);
        }
        if (times() && kind == 't') {
            StringBuilder written = new StringBuilder();
            moment(argument, (char) suffix).print(written, (char) suffix);
            return written0(written.toString(), conversion, flags, width, -1);
        }
        if (formattables() && kind == 's' && argument instanceof Formattable formattable) {
            Formatter formatter = out instanceof Formatter given ? given.written()
                    : new Formatter((StringBuilder) out);
            formattable.formatTo(formatter,
                    (flags.indexOf('-') >= 0 ? FormattableFlags.LEFT_JUSTIFY : 0)
                            | (c == 'S' ? FormattableFlags.UPPERCASE : 0)
                            | (flags.indexOf('#') >= 0 ? FormattableFlags.ALTERNATE : 0),
                    width == 0 ? -1 : width, precision);
            return "";
        }
        return null;
    }

    /**
     * A conversion of a format given a locale that may write otherwise than English: a
     * String.format, a print or a Formatter of a locale, in a program whose controls can
     * name %t or that makes a Formattable (JavaIntrinsics). A %t is written in the
     * locale's words, a Formattable into a Formatter of the locale; anything else as more
     * writes it, which is English.
     */
    static String moreIn(Locale l, int conversion, int suffix, String flags, int width, int precision,
            Object argument, Object out) {
        if (times() && argument != null && lower((char) conversion) == 't') {
            int kind = words(l);
            if (kind != 1) {
                StringBuilder written = new StringBuilder();
                moment(argument, (char) suffix).print(written, (char) suffix, kind, l);
                return written0(written.toString(), conversion, flags, width, -1);
            }
        }
        if (formattables() && argument instanceof Formattable && !(out instanceof Formatter)) {
            out = new Formatter((StringBuilder) out, l);
        }
        return more(conversion, suffix, flags, width, precision, argument, out);
    }

    /**
     * The words a %t writes in a locale, of java.time.format.Texts' kinds: 0 the root's
     * (an unknown language's too), 1 English (null's too), 2 British, 3 Canadian. A locale
     * the program does not carry the words of refused the %t before (Locales.control).
     */
    private static int words(Locale l) {
        if (l == null) {
            return 1;
        }
        if (Locales.foreign()) {
            return Locales.kind(l);
        }
        String country = l.getCountry();
        return l.getLanguage().isEmpty() ? 0 : country.equals("GB") ? 2 : country.equals("CA") ? 3 : 1;
    }

    /** A conversion's letter in lower case: an ASCII letter, which needs no table of Unicode's. */
    private static char lower(char c) {
        return c >= 'A' && c <= 'Z' ? (char) (c + ('a' - 'A')) : c;
    }

    /** IllegalFormatConversionException: a conversion that does not take the argument's class. */
    private static void mismatched(char conversion, Object argument) {
        refuse("java.util.IllegalFormatConversionException", conversion + " != " + argument.getClass().getName());
    }

    /** The double a %a writes of its argument. */
    private static double real(Object argument, char conversion) {
        if (argument instanceof Double d) {
            return d;
        }
        if (argument instanceof Float f) {
            return f.doubleValue();
        }
        mismatched(lower(conversion), argument);
        return 0;
    }

    /**
     * %a: the sign, 0x, the leading bit, the fraction's hexadecimal digits and the
     * exponent of two. The digits are all the fraction's where no precision is given, a
     * subnormal's as they are after 0x0. and with p-1022 where none or 13 or more are
     * given, and otherwise the precision's count of them (at least one, a subnormal's
     * after its first bit) rounded half to even; their last zeros are dropped and those a
     * precision asks for written after the zeros that fill the width, which a JDK counts
     * without them. The spaces of a width are the caller's to write.
     */
    static String hex(double d, String flags, int width, int precision) {
        String plus = flags.indexOf('+') >= 0 ? "+" : flags.indexOf(' ') >= 0 ? " " : "";
        if (d != d) {
            return "NaN";
        }
        if (d == Double.POSITIVE_INFINITY || d == Double.NEGATIVE_INFINITY) {
            return (d < 0 ? "-" : plus) + "Infinity";
        }
        long bits = Double.doubleToLongBits(d);
        String sign = bits < 0 ? "-" : plus;
        int exponent = (int) ((bits >>> 52) & 0x7ff);
        long fraction = bits & 0xfffffffffffffL;
        int count = Math.max(precision, 1);
        String lead = "1";
        int power = exponent - 1023;
        String digits;
        if (precision < 0 || count >= 13 || fraction == 0) {
            digits = hexDigits(fraction, 13);
            if (exponent == 0) {
                lead = "0";
                power = fraction == 0 ? 0 : -1022;
            }
        }
        else {
            if (exponent == 0) {
                // a subnormal from its first bit
                int top = 63 - Long.numberOfLeadingZeros(fraction);
                power = top - 1074;
                fraction = (fraction << (52 - top)) & 0xfffffffffffffL;
            }
            int dropped = 52 - 4 * count;
            long kept = fraction >>> dropped;
            long rest = fraction & ((1L << dropped) - 1);
            long half = 1L << (dropped - 1);
            if (rest > half || (rest == half && (kept & 1) != 0)) {
                kept++;
            }
            if (kept >>> (4 * count) != 0) {
                kept = 0;
                power++;
            }
            digits = hexDigits(kept, count);
        }
        int end = digits.length();
        while (end > 1 && digits.charAt(end - 1) == '0') {
            end--;
        }
        digits = digits.substring(0, end);
        String tail = "p" + power;
        int missing = width - sign.length() - 3 - lead.length() - digits.length() - tail.length();
        String zeros = flags.indexOf('0') >= 0 && missing > 0 ? "0".repeat(missing) : "";
        String asked = precision > digits.length() ? "0".repeat(precision - digits.length()) : "";
        return sign + "0x" + zeros + lead + "." + digits + asked + tail;
    }

    private static String hexDigits(long value, int count) {
        String text = Long.toHexString(value);
        return "0".repeat(Math.max(0, count - text.length())) + text;
    }

    /** What a %t reads its fields from. */
    private static Moment moment(Object argument, char suffix) {
        if (millis() && argument instanceof Long millis) {
            return new Millis(millis);
        }
        if (millis() && dates() && argument instanceof Date date) {
            return new Millis(date.getTime());
        }
        if (temporals() && argument instanceof TemporalAccessor temporal) {
            return new Accessor(temporal);
        }
        if (calendars() && argument instanceof Calendar calendar) {
            return new Zoned(calendar, Calendar.formatted(calendar));
        }
        mismatched(suffix, argument);
        return null;
    }

    // The fields a %t writes, each a number of Moment.get.
    private static final int HOUR = 0;

    private static final int CLOCK_HOUR = 1;

    private static final int MINUTE = 2;

    private static final int SECOND = 3;

    private static final int MILLI = 4;

    private static final int NANO = 5;

    private static final int AFTERNOON = 6;

    private static final int OFFSET = 7;

    private static final int SECONDS = 8;

    private static final int MILLIS = 9;

    private static final int MONTH = 10;

    /** The day of the week, 0 Sunday. */
    private static final int WEEKDAY = 11;

    private static final int YEAR_OF_ERA = 12;

    private static final int DAY_OF_YEAR = 13;

    private static final int DAY = 14;

    /** The proleptic year, a temporal's alone. */
    private static final int YEAR = 15;

    /**
     * An instant's or a temporal's fields as %t writes them. A letter that writes several
     * asks for each under its own letter, which is the one a refusal names, but F's year,
     * which F's refusal names.
     */
    private abstract static class Moment {

        private static final String[] MONTHS = { "January", "February", "March", "April", "May", "June", "July",
                "August", "September", "October", "November", "December" };

        private static final String[] DAYS = { "Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday",
                "Saturday" };

        /** A field, refused under a letter where the value has none. */
        abstract long get(int field, char letter);

        /** F's year. */
        abstract void year(StringBuilder into, char letter);

        static void digits(StringBuilder into, long value, int count) {
            String text = String.valueOf(value);
            for (int i = text.length(); i < count; i++) {
                into.append('0');
            }
            into.append(text);
        }

        void print(StringBuilder into, char letter) {
            switch (letter) {
                case 'H' -> digits(into, get(HOUR, letter), 2);
                case 'I' -> digits(into, get(CLOCK_HOUR, letter), 2);
                case 'k' -> into.append(get(HOUR, letter));
                case 'l' -> into.append(get(CLOCK_HOUR, letter));
                case 'M' -> digits(into, get(MINUTE, letter), 2);
                case 'S' -> digits(into, get(SECOND, letter), 2);
                case 'L' -> digits(into, get(MILLI, letter), 3);
                case 'N' -> digits(into, get(NANO, letter), 9);
                case 'p' -> into.append(get(AFTERNOON, letter) == 0 ? "am" : "pm");
                case 'z' -> {
                    long offset = get(OFFSET, letter);
                    long minutes = Math.abs(offset) / 60;
                    into.append(offset < 0 ? '-' : '+');
                    digits(into, minutes / 60, 2);
                    digits(into, minutes % 60, 2);
                }
                case 'Z' -> {
                    // named only where a control can name it
                    if (zoneTexts()) {
                        into.append(zone(letter, null));
                    }
                }
                case 's' -> into.append(get(SECONDS, letter));
                case 'Q' -> into.append(get(MILLIS, letter));
                case 'B' -> into.append(MONTHS[(int) get(MONTH, letter) - 1]);
                case 'b', 'h' -> into.append(MONTHS[(int) get(MONTH, letter) - 1], 0, 3);
                case 'A' -> into.append(DAYS[(int) get(WEEKDAY, letter)]);
                case 'a' -> into.append(DAYS[(int) get(WEEKDAY, letter)], 0, 3);
                case 'C' -> digits(into, get(YEAR_OF_ERA, letter) / 100, 2);
                case 'Y' -> digits(into, get(YEAR_OF_ERA, letter), 4);
                case 'y' -> digits(into, get(YEAR_OF_ERA, letter) % 100, 2);
                case 'j' -> digits(into, get(DAY_OF_YEAR, letter), 3);
                case 'm' -> digits(into, get(MONTH, letter), 2);
                case 'd' -> digits(into, get(DAY, letter), 2);
                case 'e' -> into.append(get(DAY, letter));
                case 'R' -> {
                    print(into, 'H');
                    into.append(':');
                    print(into, 'M');
                }
                case 'T' -> {
                    print(into, 'R');
                    into.append(':');
                    print(into, 'S');
                }
                case 'r' -> {
                    print(into, 'I');
                    into.append(':');
                    print(into, 'M');
                    into.append(':');
                    print(into, 'S');
                    into.append(get(AFTERNOON, 'p') == 0 ? " AM" : " PM");
                }
                case 'D' -> {
                    print(into, 'm');
                    into.append('/');
                    print(into, 'd');
                    into.append('/');
                    print(into, 'y');
                }
                case 'F' -> {
                    year(into, letter);
                    into.append('-');
                    print(into, 'm');
                    into.append('-');
                    print(into, 'd');
                }
                default -> {
                    // c
                    print(into, 'a');
                    into.append(' ');
                    print(into, 'b');
                    into.append(' ');
                    print(into, 'd');
                    into.append(' ');
                    print(into, 'T');
                    into.append(' ');
                    print(into, 'Z');
                    into.append(' ');
                    print(into, 'Y');
                }
            }
        }

        /**
         * A letter in the words of a locale that writes otherwise than English (moreIn's
         * kinds): the root writes a month's and a day's short word for the full one, the
         * British Sept for September's short word, the Canadian a.m. and p.m.; a zone's
         * name is the locale's. The letters writing no word are print's.
         */
        void print(StringBuilder into, char letter, int kind, Locale l) {
            switch (letter) {
                case 'B' -> {
                    String month = MONTHS[(int) get(MONTH, letter) - 1];
                    into.append(kind == 0 ? month.substring(0, 3) : month);
                }
                case 'b', 'h' -> {
                    int month = (int) get(MONTH, letter);
                    into.append(kind == 2 && month == 9 ? "Sept" : MONTHS[month - 1].substring(0, 3));
                }
                case 'A' -> {
                    String day = DAYS[(int) get(WEEKDAY, letter)];
                    into.append(kind == 0 ? day.substring(0, 3) : day);
                }
                case 'p' -> {
                    boolean morning = get(AFTERNOON, letter) == 0;
                    into.append(kind == 3 ? (morning ? "a.m." : "p.m.") : morning ? "am" : "pm");
                }
                case 'Z' -> {
                    if (zoneTexts()) {
                        into.append(zone(letter, l));
                    }
                }
                case 'r' -> {
                    print(into, 'I');
                    into.append(':');
                    print(into, 'M');
                    into.append(':');
                    print(into, 'S');
                    into.append(' ');
                    StringBuilder half = new StringBuilder();
                    print(half, 'p', kind, l);
                    into.append(half.toString().toUpperCase());
                }
                case 'c' -> {
                    print(into, 'a');
                    into.append(' ');
                    print(into, 'b', kind, l);
                    into.append(' ');
                    print(into, 'd');
                    into.append(' ');
                    print(into, 'T');
                    into.append(' ');
                    print(into, 'Z', kind, l);
                    into.append(' ');
                    print(into, 'Y');
                }
                default -> print(into, letter);
            }
        }

        /** The zone's name in a locale, null the default's. */
        abstract String zone(char letter, Locale l);
    }

    /**
     * The milliseconds of a long or a Date, read as a Date reads them: in the host's zone
     * at that instant and the calendar of rontolisp.internal.Dates.
     */
    private static final class Millis extends Moment {

        private final long millis;

        private final long[] fields;

        Millis(long millis) {
            this.millis = millis;
            this.fields = Dates.fields(millis);
        }

        /** A calendar's, its milliseconds after the fields. */
        Millis(long[] fields) {
            this.millis = fields[10];
            this.fields = fields;
        }

        long get(int field, char letter) {
            long hour = fields[4];
            return switch (field) {
                case HOUR -> hour;
                case CLOCK_HOUR -> hour % 12 == 0 ? 12 : hour % 12;
                case MINUTE -> fields[5];
                case SECOND -> fields[6];
                case MILLI -> fields[7];
                case NANO -> fields[7] * 1000000;
                case AFTERNOON -> hour < 12 ? 0 : 1;
                case OFFSET -> fields[8];
                case SECONDS -> millis / 1000;
                case MILLIS -> millis;
                case MONTH -> fields[1];
                case WEEKDAY -> fields[3];
                case YEAR_OF_ERA -> fields[0];
                case DAY_OF_YEAR -> fields[9];
                default -> fields[2];
            };
        }

        /** The host's zone is named by its offset in every locale. */
        String zone(char letter, Locale l) {
            return Dates.zoneName(fields);
        }

        void year(StringBuilder into, char letter) {
            digits(into, fields[0], 4);
        }
    }

    /**
     * A Calendar's fields, read in its own zone. Named in no member's type, Calendar is
     * read by a program that makes one alone.
     */
    private static final class Zoned extends Moment {

        private final Object calendar;

        private final long[] fields;

        private final Millis read;

        Zoned(Object calendar, long[] fields) {
            this.calendar = calendar;
            this.fields = fields;
            this.read = new Millis(fields);
        }

        long get(int field, char letter) {
            return read.get(field, letter);
        }

        void year(StringBuilder into, char letter) {
            read.year(into, letter);
        }

        String zone(char letter, Locale l) {
            return Calendar.zoneNamed((Calendar) calendar, fields, words(l));
        }
    }

    /** A TemporalAccessor's fields, a field it does not support refused under the letter. */
    private static final class Accessor extends Moment {

        private final TemporalAccessor temporal;

        Accessor(TemporalAccessor temporal) {
            this.temporal = temporal;
        }

        long get(int field, char letter) {
            try {
                long value = temporal.getLong(switch (field) {
                    case HOUR -> ChronoField.HOUR_OF_DAY;
                    case CLOCK_HOUR -> ChronoField.CLOCK_HOUR_OF_AMPM;
                    case MINUTE -> ChronoField.MINUTE_OF_HOUR;
                    case SECOND -> ChronoField.SECOND_OF_MINUTE;
                    case MILLI -> ChronoField.MILLI_OF_SECOND;
                    case NANO -> ChronoField.NANO_OF_SECOND;
                    case AFTERNOON -> ChronoField.AMPM_OF_DAY;
                    case OFFSET -> ChronoField.OFFSET_SECONDS;
                    case SECONDS, MILLIS -> ChronoField.INSTANT_SECONDS;
                    case MONTH -> ChronoField.MONTH_OF_YEAR;
                    case WEEKDAY -> ChronoField.DAY_OF_WEEK;
                    case YEAR_OF_ERA -> ChronoField.YEAR_OF_ERA;
                    case DAY_OF_YEAR -> ChronoField.DAY_OF_YEAR;
                    case YEAR -> ChronoField.YEAR;
                    default -> ChronoField.DAY_OF_MONTH;
                });
                return field == MILLIS ? value * 1000 + temporal.getLong(ChronoField.MILLI_OF_SECOND)
                        : field == WEEKDAY ? value % 7 : value;
            }
            catch (DateTimeException ex) {
                mismatched(letter, temporal);
                return 0;
            }
        }

        /**
         * The offset's id, or a region's short name as the z of a formatter of the locale
         * writes it: a JDK's %tZ in every region.
         */
        String zone(char letter, Locale l) {
            ZoneId zone = temporal.query(TemporalQueries.zone());
            if (zone == null) {
                mismatched(letter, temporal);
            }
            String id = zone.getId();
            if (zone instanceof ZoneOffset) {
                return id;
            }
            if (universal(id)) {
                return "GMT";
            }
            DateTimeFormatterBuilder name = new DateTimeFormatterBuilder().appendZoneText(TextStyle.SHORT);
            return (l == null ? name.toFormatter() : name.toFormatter(l)).format(temporal);
        }

        /** The proleptic year as ISO writes it: four digits at least, a sign past 9999. */
        void year(StringBuilder into, char letter) {
            long year = get(YEAR, letter);
            into.append(year < 0 ? "-" : year > 9999 ? "+" : "");
            digits(into, Math.abs(year), 4);
        }
    }
}
