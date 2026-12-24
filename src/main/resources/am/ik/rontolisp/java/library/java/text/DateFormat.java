// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
//
// The base of a format of dates: a subclass writes and reads a date, this writes a number
// as the date of its milliseconds and reads a whole text, and holds the calendar and the
// number format. What the specification leaves open is a JDK 25's answers to the probes
// of .todo/artefacts/o34-jackson-on-the-compile-paths (DateFormats, DateFormatEquals):
// the words of a refusal; equality is the class, the calendar's zone, leniency and week
// and the number format, not the calendar's instant; the hash code is the number
// format's; a copy copies the calendar and the number format. The factories make a
// SimpleDateFormat of the pattern a JDK 25 answers for the styles in the locales the
// library has (the probes Members and Edges6 of
// .todo/artefacts/k87-java-library-java-text-beyond-messageformat/dates), which holds no
// number format where the program asks for none and so compares and copies itself.
// Third-party: the patterns are Unicode CLDR data (Unicode-3.0), as a running JDK writes
// it, Copyright (c) 1991-2026 Unicode, Inc. Notice: THIRD-PARTY-NOTICES.txt, "Unicode".
package java.text;

import java.util.Calendar;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

public abstract class DateFormat extends Format {

    protected Calendar calendar;

    protected NumberFormat numberFormat;

    public static final int ERA_FIELD = 0;

    public static final int YEAR_FIELD = 1;

    public static final int MONTH_FIELD = 2;

    public static final int DATE_FIELD = 3;

    public static final int HOUR_OF_DAY1_FIELD = 4;

    public static final int HOUR_OF_DAY0_FIELD = 5;

    public static final int MINUTE_FIELD = 6;

    public static final int SECOND_FIELD = 7;

    public static final int MILLISECOND_FIELD = 8;

    public static final int DAY_OF_WEEK_FIELD = 9;

    public static final int DAY_OF_YEAR_FIELD = 10;

    public static final int DAY_OF_WEEK_IN_MONTH_FIELD = 11;

    public static final int WEEK_OF_YEAR_FIELD = 12;

    public static final int WEEK_OF_MONTH_FIELD = 13;

    public static final int AM_PM_FIELD = 14;

    public static final int HOUR1_FIELD = 15;

    public static final int HOUR0_FIELD = 16;

    public static final int TIMEZONE_FIELD = 17;

    public static final int FULL = 0;

    public static final int LONG = 1;

    public static final int MEDIUM = 2;

    public static final int SHORT = 3;

    public static final int DEFAULT = MEDIUM;

    protected DateFormat() {
    }

    /**
     * The patterns of the styles, eight for each kind of locale (DateFormatSymbols.kind)
     * from the root's: the dates in full, long, medium and short, then the times, each
     * ended by '|'. A class of its own, which a program calling no factory does not hold.
     */
    private static final class Styles {

        static final String PATTERNS =
                "y MMMM d, EEEE|y MMMM d|y MMM d|y-MM-dd|HH:mm:ss zzzz|HH:mm:ss z|HH:mm:ss|HH:mm|"
                + "EEEE, MMMM d, y|MMMM d, y|MMM d, y|M/d/yy|h:mm:ss\u202fa zzzz|h:mm:ss\u202fa z|h:mm:ss\u202fa|h:mm\u202fa|"
                + "EEEE, d MMMM y|d MMMM y|d MMM y|dd/MM/y|HH:mm:ss zzzz|HH:mm:ss z|HH:mm:ss|HH:mm|"
                + "EEEE, MMMM d, y|MMMM d, y|MMM d, y|y-MM-dd|h:mm:ss\u202fa zzzz|h:mm:ss\u202fa z|h:mm:ss\u202fa|h:mm\u202fa|";

        static String piece(int index) {
            int at = 0;
            for (int i = 0; i < index; i++) {
                at = PATTERNS.indexOf('|', at) + 1;
            }
            return PATTERNS.substring(at, PATTERNS.indexOf('|', at));
        }
    }

    /**
     * The pattern of a date's and a time's style in a locale, either -1 for none: side by
     * side with a space between in the root's, with a comma and a space in English.
     */
    static String pattern(int dateStyle, int timeStyle, Locale locale) {
        int kind = DateFormatSymbols.kind(locale);
        String time = timeStyle < 0 ? "" : Styles.piece(8 * kind + 4 + timeStyle);
        if (dateStyle < 0) {
            return time;
        }
        String date = Styles.piece(8 * kind + dateStyle);
        return timeStyle < 0 ? date : date + (kind == 0 ? " " : ", ") + time;
    }

    /** A style given, refused where it is no style: -1 is none only inside. */
    private static int style(int style, String what) {
        if (style < FULL || style > SHORT) {
            throw new IllegalArgumentException("Illegal " + what + " style " + style);
        }
        return style;
    }

    public static final DateFormat getTimeInstance() {
        return getTimeInstance(DEFAULT);
    }

    public static final DateFormat getTimeInstance(int style) {
        return getTimeInstance(style, Locale.getDefault(Locale.Category.FORMAT));
    }

    public static final DateFormat getTimeInstance(int style, Locale aLocale) {
        return new SimpleDateFormat(pattern(-1, style(style, "time"), aLocale), aLocale);
    }

    public static final DateFormat getDateInstance() {
        return getDateInstance(DEFAULT);
    }

    public static final DateFormat getDateInstance(int style) {
        return getDateInstance(style, Locale.getDefault(Locale.Category.FORMAT));
    }

    public static final DateFormat getDateInstance(int style, Locale aLocale) {
        return new SimpleDateFormat(pattern(style(style, "date"), -1, aLocale), aLocale);
    }

    public static final DateFormat getDateTimeInstance() {
        return getDateTimeInstance(DEFAULT, DEFAULT);
    }

    public static final DateFormat getDateTimeInstance(int dateStyle, int timeStyle) {
        return getDateTimeInstance(dateStyle, timeStyle, Locale.getDefault(Locale.Category.FORMAT));
    }

    public static final DateFormat getDateTimeInstance(int dateStyle, int timeStyle, Locale aLocale) {
        // the time's style is looked at first
        int time = style(timeStyle, "time");
        return new SimpleDateFormat(pattern(style(dateStyle, "date"), time, aLocale), aLocale);
    }

    public static final DateFormat getInstance() {
        return getDateTimeInstance(SHORT, SHORT);
    }

    public static Locale[] getAvailableLocales() {
        return new Locale[] {Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA};
    }

    public final StringBuffer format(Object obj, StringBuffer toAppendTo, FieldPosition fieldPosition) {
        if (obj instanceof Date date) {
            return format(date, toAppendTo, fieldPosition);
        }
        if (obj instanceof Number number) {
            return format(new Date(number.longValue()), toAppendTo, fieldPosition);
        }
        throw new IllegalArgumentException("Cannot format given Object as a Date");
    }

    public abstract StringBuffer format(Date date, StringBuffer toAppendTo, FieldPosition fieldPosition);

    public final String format(Date date) {
        return format(date, new StringBuffer(), new FieldPosition(0)).toString();
    }

    public Date parse(String source) throws ParseException {
        ParsePosition pos = new ParsePosition(0);
        Date result = parse(source, pos);
        if (pos.getIndex() == 0) {
            throw new ParseException("Unparseable date: \"" + source + "\"", pos.getErrorIndex());
        }
        return result;
    }

    public abstract Date parse(String source, ParsePosition pos);

    public Object parseObject(String source, ParsePosition pos) {
        return parse(source, pos);
    }

    public void setCalendar(Calendar newCalendar) {
        this.calendar = newCalendar;
    }

    public Calendar getCalendar() {
        return calendar;
    }

    public void setNumberFormat(NumberFormat newNumberFormat) {
        this.numberFormat = newNumberFormat;
    }

    public NumberFormat getNumberFormat() {
        return numberFormat;
    }

    public void setTimeZone(TimeZone zone) {
        calendar.setTimeZone(zone);
    }

    public TimeZone getTimeZone() {
        return calendar.getTimeZone();
    }

    public void setLenient(boolean lenient) {
        calendar.setLenient(lenient);
    }

    public boolean isLenient() {
        return calendar.isLenient();
    }

    public int hashCode() {
        return numberFormat.hashCode();
    }

    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (obj == null || getClass() != obj.getClass()) {
            return false;
        }
        DateFormat other = (DateFormat) obj;
        return calendar.getFirstDayOfWeek() == other.calendar.getFirstDayOfWeek()
                && calendar.getMinimalDaysInFirstWeek() == other.calendar.getMinimalDaysInFirstWeek()
                && calendar.isLenient() == other.calendar.isLenient()
                && calendar.getTimeZone().equals(other.calendar.getTimeZone())
                && numberFormat.equals(other.numberFormat);
    }

    public Object clone() {
        DateFormat copy = (DateFormat) super.clone();
        copy.calendar = (Calendar) calendar.clone();
        copy.numberFormat = (NumberFormat) numberFormat.clone();
        return copy;
    }
}
