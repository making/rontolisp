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
// format's; a copy copies the calendar and the number format. The factories of a style
// and a locale are not here: they make a SimpleDateFormat, which the subset lacks.
package java.text;

import java.util.Calendar;
import java.util.Date;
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
