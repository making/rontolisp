// Written for rontolisp's experimental Java subset from the API specification's names
// and behaviour; nothing here is copied or translated from a JDK
// (.kb/java-frontend-provenance.md). Lowered with every program that names it.
package java.util;

import java.io.Serializable;
import java.time.Instant;
import rontolisp.internal.Dates;

// An instant as the milliseconds since 1970-01-01T00:00Z. It is written in the host's
// zone at that instant and in the calendar rontolisp.internal.Dates reads. A field set
// carries what is past its range, and so does a date made of fields.
public class Date implements Serializable, Cloneable, Comparable<Date> {

    private static final String[] DAYS = { "Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat" };

    private static final String[] MONTHS = { "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct",
            "Nov", "Dec" };

    private long time;

    public Date() {
        this(System.currentTimeMillis());
    }

    public Date(long date) {
        this.time = date;
    }

    /** The year counted from 1900, the month from 0. */
    @Deprecated
    public Date(int year, int month, int date) {
        this(year, month, date, 0, 0, 0);
    }

    @Deprecated
    public Date(int year, int month, int date, int hrs, int min) {
        this(year, month, date, hrs, min, 0);
    }

    @Deprecated
    public Date(int year, int month, int date, int hrs, int min, int sec) {
        this(instant(year, month, date, hrs, min, sec));
    }

    private static long instant(long year, long month, long date, long hours, long minutes, long seconds) {
        return Dates.millis(1900 + year + Math.floorDiv(month, 12L), Math.floorMod(month, 12) + 1, date,
                hours * 3600 + minutes * 60 + seconds);
    }

    /** The milliseconds the fields of UTC name. */
    @Deprecated
    public static long UTC(int year, int month, int date, int hrs, int min, int sec) {
        return Dates.utc(1900L + year + Math.floorDiv(month, 12), Math.floorMod(month, 12) + 1, date,
                hrs * 3600L + min * 60L + sec);
    }

    /** The fields as the constructor takes them: year, month, day, hour, minute, second. */
    private long[] parts() {
        long[] f = Dates.fields(getTime());
        return new long[] { year(f), f[1] - 1, f[2], f[4], f[5], f[6] };
    }

    private void set(int part, int value) {
        long[] parts = parts();
        parts[part] = value;
        setTime(instant(parts[0], parts[1], parts[2], parts[3], parts[4], parts[5]) + Math.floorMod(getTime(), 1000L));
    }

    /** The year of the fields of an instant, 0 the one before 1. */
    private long year(long[] f) {
        long day = Math.floorDiv(Math.floorDiv(getTime(), 1000L) + f[8], 86400L);
        return (day < FIRST ? 1 - f[0] : f[0]) - 1900;
    }

    /** The first day of the year 1, counted from 1970-01-01. */
    private static final long FIRST = -719164L;

    /** The year of its era, counted from 1900. */
    @Deprecated
    public int getYear() {
        return (int) (Dates.fields(getTime())[0] - 1900);
    }

    @Deprecated
    public void setYear(int year) {
        set(0, year);
    }

    @Deprecated
    public int getMonth() {
        return (int) parts()[1];
    }

    @Deprecated
    public void setMonth(int month) {
        set(1, month);
    }

    @Deprecated
    public int getDate() {
        return (int) parts()[2];
    }

    @Deprecated
    public void setDate(int date) {
        set(2, date);
    }

    /** The day of the week, 0 for Sunday. */
    @Deprecated
    public int getDay() {
        return (int) Dates.fields(getTime())[3];
    }

    @Deprecated
    public int getHours() {
        return (int) parts()[3];
    }

    @Deprecated
    public void setHours(int hours) {
        set(3, hours);
    }

    @Deprecated
    public int getMinutes() {
        return (int) parts()[4];
    }

    @Deprecated
    public void setMinutes(int minutes) {
        set(4, minutes);
    }

    @Deprecated
    public int getSeconds() {
        return (int) parts()[5];
    }

    @Deprecated
    public void setSeconds(int seconds) {
        set(5, seconds);
    }

    /** The minutes UTC is ahead of the zone at this instant. */
    @Deprecated
    public int getTimezoneOffset() {
        return (int) (-Dates.fields(getTime())[8] / 60);
    }

    public static Date from(Instant instant) {
        try {
            return new Date(instant.toEpochMilli());
        }
        catch (ArithmeticException ex) {
            throw new IllegalArgumentException(ex);
        }
    }

    public long getTime() {
        return time;
    }

    public void setTime(long time) {
        this.time = time;
    }

    public boolean before(Date when) {
        return getTime() < when.getTime();
    }

    public boolean after(Date when) {
        return getTime() > when.getTime();
    }

    public Object clone() {
        return rontolisp.internal.Support.copy(this);
    }

    public boolean equals(Object obj) {
        return obj instanceof Date && getTime() == ((Date) obj).getTime();
    }

    public int hashCode() {
        long ht = getTime();
        return (int) ht ^ (int) (ht >>> 32);
    }

    public int compareTo(Date anotherDate) {
        return Long.compare(getTime(), anotherDate.getTime());
    }

    public Instant toInstant() {
        return Instant.ofEpochMilli(getTime());
    }

    /** {@code EEE MMM dd HH:mm:ss zzz yyyy}, the year with no sign or padding. */
    public String toString() {
        long[] f = Dates.fields(getTime());
        return DAYS[(int) f[3]] + " " + MONTHS[(int) f[1] - 1] + " " + Dates.two(f[2]) + " " + Dates.two(f[4]) + ":"
                + Dates.two(f[5]) + ":" + Dates.two(f[6]) + " " + Dates.zoneName(f) + " " + f[0];
    }

}
