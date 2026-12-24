import java.text.*;
import java.util.*;

// What the other probes left open: which characters a pattern's space stands for and a
// field skips, the day number of the week read, the century of a year of two digits (the
// calendar noting what it is told), toString, the week year beside the fields, the days
// 1582 lacks in a calendar that is not lenient, the field of the letters a FieldPosition
// names, a zone's own names read.
public class Edges {
    static final String[] NAMES = {"ERA", "YEAR", "MONTH", "WEEK_OF_YEAR", "WEEK_OF_MONTH", "DAY_OF_MONTH", "DAY_OF_YEAR",
            "DAY_OF_WEEK", "DAY_OF_WEEK_IN_MONTH", "AM_PM", "HOUR", "HOUR_OF_DAY", "MINUTE", "SECOND", "MILLISECOND", "ZONE_OFFSET",
            "DST_OFFSET"};

    static StringBuilder log = new StringBuilder();

    static class Noting extends GregorianCalendar {
        Noting(TimeZone zone, Locale locale) {
            super(zone, locale);
        }

        @Override
        public void set(int field, int value) {
            log.append(" set(").append(NAMES[field]).append(',').append(value).append(')');
            super.set(field, value);
        }

        @Override
        public void add(int field, int amount) {
            log.append(" add(").append(NAMES[field]).append(',').append(amount).append(')');
            super.add(field, amount);
        }

        @Override
        public void setTimeZone(TimeZone zone) {
            log.append(" setTimeZone(").append(zone.getID()).append(')');
            super.setTimeZone(zone);
        }

        @Override
        public void setWeekDate(int weekYear, int weekOfYear, int dayOfWeek) {
            log.append(" setWeekDate(").append(weekYear).append(',').append(weekOfYear).append(',').append(dayOfWeek).append(')');
            super.setWeekDate(weekYear, weekOfYear, dayOfWeek);
        }

        @Override
        public void setTimeInMillis(long millis) {
            log.append(" setTimeInMillis(").append(millis).append(')');
            super.setTimeInMillis(millis);
        }
    }

    static String flush() {
        String text = log.toString();
        log.setLength(0);
        return text;
    }

    static String code(String text) {
        StringBuilder s = new StringBuilder();
        for (char c : text.toCharArray()) {
            s.append(c < 0x7f && c > ' ' ? String.valueOf(c) : String.format("\\u%04x", (int) c));
        }
        return s.toString();
    }

    static void read(String pattern, String text, String zone, boolean lenient, Date century) {
        SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
        f.setCalendar(new Noting(TimeZone.getTimeZone(zone), Locale.US));
        f.setLenient(lenient);
        if (century != null) {
            f.set2DigitYearStart(century);
        }
        flush();
        ParsePosition pos = new ParsePosition(0);
        String ended;
        try {
            Date date = f.parse(text, pos);
            ended = date == null ? "null" : String.valueOf(date.getTime());
        } catch (RuntimeException e) {
            ended = e.getClass().getName() + ": " + e.getMessage();
        }
        System.out.println((lenient ? "read [" : "strict [") + code(pattern) + "] [" + code(text) + "] " + zone + " = " + ended + " @" + pos.getIndex() + "/"
                + pos.getErrorIndex() + " zone " + f.getTimeZone().getID() + ":" + flush());
    }

    public static void main(String[] args) throws Exception {
        // which characters a field skips before a number, and which a pattern's space is
        String spaces = " \t\n\u000b\f\r\u001c\u0085\u00a0\u1680\u2000\u2007\u2009\u200b\u2028\u2029\u202f\u205f\u3000\ufeff";
        for (char c : spaces.toCharArray()) {
            read("yyyy", c + "2024", "UTC", true, null);
            read("yyyy MM", "2024" + c + "07", "UTC", true, null);
            read("yyyy MM", "2024" + c + "07", "UTC", false, null);
            read("yyyy" + c + "MM", "2024 07", "UTC", true, null);
            read("yyyy" + c + "MM", "2024 07", "UTC", false, null);
            read("yyyy" + c + "MM", "2024" + c + "07", "UTC", false, null);
            read("h:mm" + c + "a", "7:30 PM", "UTC", true, null);
            read("h:mm a", "7:30" + c + "PM", "UTC", true, null);
            read("MMM", c + "Jul", "UTC", true, null);
        }
        read("yyyy MM", "2024\u00a0\u00a007", "UTC", true, null);
        read("yyyy MM", "2024 \u00a007", "UTC", true, null);
        read("yyyy\u00a0\u00a0MM", "2024  07", "UTC", true, null);
        read("yyyy 'x'MM", "2024\u00a0x07", "UTC", true, null);
        read("yyyy' 'MM", "2024\u00a007", "UTC", true, null);
        read("yyyy' x'MM", "2024\u00a0x07", "UTC", true, null);
        read("h:mm\u202fa", "7:30PM", "UTC", true, null);
        read("h:mm\u202fa", "7:30  PM", "UTC", true, null);
        read("h:mm a", "7:30PM", "UTC", true, null);
        // the day number of the week, the hours of each letter
        for (String text : new String[] {"-1", "0", "1", "6", "7", "8", "14", "15"}) {
            read("u", text, "UTC", true, null);
            read("u", text, "UTC", false, null);
        }
        for (String letter : new String[] {"H", "k", "K", "h"}) {
            for (String text : new String[] {"-1", "0", "1", "11", "12", "13", "23", "24", "25", "48"}) {
                read(letter, text, "UTC", true, null);
                read(letter, text, "UTC", false, null);
            }
        }
        // the century a year of two digits is read in, about its first day
        Date start = new Date(-615513600000L + 3723004L); // 1950-07-01T01:02:03.004Z
        for (String text : new String[] {"50-01-01 00:00:00", "50-06-30 23:59:59", "50-07-01 00:00:00", "50-07-01 01:02:02", "50-07-01 01:02:03",
                "50-07-01 01:02:04", "50-12-31 00:00:00", "49-12-31 00:00:00", "51-01-01 00:00:00", "50-02-30 00:00:00"}) {
            read("yy-MM-dd HH:mm:ss", text, "UTC", true, start);
            read("yy-MM-dd HH:mm:ss", text, "UTC", false, start);
        }
        for (String text : new String[] {"50", "49", "51", "00", "99"}) {
            read("yy", text, "UTC", true, start);
            read("MM yy", "08 " + text, "UTC", true, start);
            read("yy", text, "Asia/Tokyo", true, start);
        }
        read("yy G", "50 BC", "UTC", true, start);
        read("G yy", "BC 50", "UTC", true, start);
        read("yy yy", "50 51", "UTC", true, start);
        read("yy yyyy", "50 0051", "UTC", true, start);
        SimpleDateFormat century = new SimpleDateFormat("yy", Locale.US);
        century.set2DigitYearStart(start);
        System.out.println("century start got: " + century.get2DigitYearStart().getTime() + ", apart " + (century.get2DigitYearStart() != century.get2DigitYearStart()));
        // a zone's own names and the fixed ones, read in zones of each kind
        for (String zone : new String[] {"UTC", "GMT", "GMT+09:00", "America/Los_Angeles"}) {
            for (String text : new String[] {"UTC", "GMT", "Coordinated Universal Time", "Greenwich Mean Time", "GMT+09:00", "utc", "coordinated universal time",
                    "PST", "PDT", "Pacific Standard Time", "Pacific Time", "PT", "UT", "Z", "GMT-07:00", "-0700"}) {
                read("z", text, zone, true, null);
            }
        }
        // toString
        for (Locale locale : new Locale[] {Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA}) {
            System.out.println("toString: " + new SimpleDateFormat("yyyy-MM-dd 'q' \"", locale));
        }
        System.out.println("toString of a factory's: " + DateFormat.getDateInstance(DateFormat.LONG, Locale.US));
        System.out.println("toString of symbols is Object's: " + DateFormatSymbols.getInstance(Locale.US).toString().startsWith("java.text.DateFormatSymbols@"));
        // the week year beside the year, the month and the week of the year, in three week pairs
        int checked = 0;
        int differ = 0;
        for (int[] pair : new int[][] {{Calendar.SUNDAY, 1}, {Calendar.MONDAY, 4}, {Calendar.SATURDAY, 7}, {Calendar.WEDNESDAY, 3}}) {
            GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
            c.setFirstDayOfWeek(pair[0]);
            c.setMinimalDaysInFirstWeek(pair[1]);
            for (long day = -1100000; day <= 400000; day += day > -150000 && day < -140000 || day > -720000 && day < -718000 ? 1 : 37) {
                c.setTimeInMillis(day * 86400000L);
                int year = c.get(Calendar.ERA) == GregorianCalendar.AD ? c.get(Calendar.YEAR) : 1 - c.get(Calendar.YEAR);
                int week = c.get(Calendar.WEEK_OF_YEAR);
                int month = c.get(Calendar.MONTH);
                int expected = week == 1 && month == Calendar.DECEMBER ? year + 1 : week >= 52 && month == Calendar.JANUARY ? year - 1 : year;
                checked++;
                if (expected != c.getWeekYear()) {
                    if (differ++ < 20) {
                        System.out.println("week year differs at day " + day + " pair " + pair[0] + "/" + pair[1] + ": " + c.getWeekYear() + " not " + expected
                                + " (year " + year + " month " + month + " week " + week + ")");
                    }
                }
            }
        }
        System.out.println("week years checked " + checked + ", differ " + differ);
        // the days 1582 lacks, by each way of naming a day, in a calendar that is not lenient
        int Y = Calendar.YEAR, M = Calendar.MONTH, D = Calendar.DAY_OF_MONTH, DY = Calendar.DAY_OF_YEAR, DW = Calendar.DAY_OF_WEEK,
                WY = Calendar.WEEK_OF_YEAR, WM = Calendar.WEEK_OF_MONTH, DWM = Calendar.DAY_OF_WEEK_IN_MONTH, HD = Calendar.HOUR_OF_DAY;
        for (int[] pairs : new int[][] {{Y, 1582, M, 9, D, 5}, {Y, 1582, M, 9, D, 10, DW, 1}, {DW, 1, Y, 1582, M, 9, D, 10}, {Y, 1582, M, 9, D, 10, DY, 100},
                {DY, 100, Y, 1582, M, 9, D, 10}, {Y, 1582, M, 9, D, 10, HD, 5}, {Y, 1582, M, 9, D, 4, HD, 23}, {Y, 1582, M, 9, D, 15, HD, 0},
                {Y, 1582, M, 9, WM, 2, DW, 3}, {Y, 1582, M, 9, WM, 3, DW, 3}, {Y, 1582, M, 9, DWM, 2, DW, 3}, {Y, 1582, DY, 278}, {Y, 1582, DY, 288},
                {Y, 1582, WY, 41, DW, 3}, {Y, 1582, WY, 42, DW, 3}, {Y, 1582, M, 9, D, 20}, {Y, 1582, M, 9, D, 31}, {Y, 1582, M, 9}, {Y, 1582, M, 9, D, 1},
                {Y, 1582, M, 8, D, 30}, {Y, 1582, M, 10, D, 1}, {Y, 1581, M, 9, D, 10}, {Y, 1583, M, 9, D, 10}, {Y, 1582, M, 9, D, 14, Calendar.ERA, 1},
                {Y, 1582, M, 9, D, 10, Calendar.ERA, 0}}) {
            GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
            c.clear();
            c.setLenient(false);
            StringBuilder what = new StringBuilder();
            for (int i = 0; i < pairs.length; i += 2) {
                c.set(pairs[i], pairs[i + 1]);
                what.append(NAMES[pairs[i]]).append('=').append(pairs[i + 1]).append(' ');
            }
            String ended;
            try {
                ended = String.valueOf(c.getTimeInMillis());
            } catch (RuntimeException e) {
                ended = e.getClass().getName() + ": " + e.getMessage();
            }
            c.setLenient(true);
            System.out.println("1582 " + what + "-> " + ended + " | lenient " + c.getTimeInMillis());
        }
        // the field each letter is for a FieldPosition
        Date date = new Date(1720960245678L);
        String letters = "GyYMLwWDdFEuaHkKhmsSzZX";
        for (char letter : letters.toCharArray()) {
            SimpleDateFormat f = new SimpleDateFormat("'<'" + letter + "'>'", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            StringBuilder fields = new StringBuilder();
            for (int field = 0; field <= 17; field++) {
                FieldPosition pos = new FieldPosition(field);
                f.format(date, new StringBuffer(), pos);
                if (pos.getEndIndex() != 0) {
                    fields.append(' ').append(field).append('@').append(pos.getBeginIndex()).append("..").append(pos.getEndIndex());
                }
            }
            System.out.println("letter " + letter + ":" + fields);
        }
        for (int field : new int[] {-1, 18, 100}) {
            FieldPosition pos = new FieldPosition(field);
            new SimpleDateFormat("yyyy", Locale.US).format(date, new StringBuffer(), pos);
            System.out.println("field " + field + ": " + pos.getBeginIndex() + ".." + pos.getEndIndex());
        }
    }
}
