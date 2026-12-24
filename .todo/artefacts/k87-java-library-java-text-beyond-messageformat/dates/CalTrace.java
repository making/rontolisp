import java.text.*;
import java.util.*;

// What a SimpleDateFormat asks of its calendar and tells it: a GregorianCalendar noting
// each call it can see (the members that are not final), given to the format, which then
// writes a date by each letter and reads texts.
public class CalTrace {
    static final String[] NAMES = {"ERA", "YEAR", "MONTH", "WEEK_OF_YEAR", "WEEK_OF_MONTH", "DAY_OF_MONTH", "DAY_OF_YEAR",
            "DAY_OF_WEEK", "DAY_OF_WEEK_IN_MONTH", "AM_PM", "HOUR", "HOUR_OF_DAY", "MINUTE", "SECOND", "MILLISECOND", "ZONE_OFFSET",
            "DST_OFFSET"};

    static StringBuilder log = new StringBuilder();

    static boolean quiet;

    static void note(String text) {
        if (!quiet) {
            log.append(' ').append(text);
        }
    }

    static class Noting extends GregorianCalendar {
        Noting(TimeZone zone, Locale locale) {
            super(zone, locale);
        }

        String state() {
            StringBuilder s = new StringBuilder();
            for (int f = 0; f < FIELD_COUNT; f++) {
                if (isSet(f)) {
                    s.append(s.length() == 0 ? "" : ",").append(NAMES[f]);
                }
            }
            return "{" + s + "}";
        }

        @Override
        public void set(int field, int value) {
            note("set(" + NAMES[field] + "," + value + ")" + state());
            super.set(field, value);
        }

        @Override
        public int get(int field) {
            boolean was = quiet;
            quiet = true;
            int value = super.get(field);
            quiet = was;
            note("get(" + NAMES[field] + ")=" + value);
            return value;
        }

        @Override
        public long getTimeInMillis() {
            boolean was = quiet;
            quiet = true;
            try {
                long value = super.getTimeInMillis();
                quiet = was;
                note("getTimeInMillis=" + value);
                return value;
            } catch (RuntimeException e) {
                quiet = was;
                note("getTimeInMillis!" + e.getClass().getSimpleName() + ":" + e.getMessage());
                throw e;
            }
        }

        @Override
        public void setTimeInMillis(long millis) {
            note("setTimeInMillis(" + millis + ")");
            boolean was = quiet;
            quiet = true;
            super.setTimeInMillis(millis);
            quiet = was;
        }

        @Override
        protected void computeTime() {
            note("computeTime" + state());
            super.computeTime();
        }

        @Override
        public void add(int field, int amount) {
            note("add(" + NAMES[field] + "," + amount + ")");
            super.add(field, amount);
        }

        @Override
        public void roll(int field, int amount) {
            note("roll(" + NAMES[field] + "," + amount + ")");
            super.roll(field, amount);
        }

        @Override
        public TimeZone getTimeZone() {
            note("getTimeZone");
            return super.getTimeZone();
        }

        @Override
        public void setTimeZone(TimeZone zone) {
            note("setTimeZone(" + zone.getID() + ")");
            super.setTimeZone(zone);
        }

        @Override
        public boolean isLenient() {
            note("isLenient");
            return super.isLenient();
        }

        @Override
        public void setLenient(boolean lenient) {
            note("setLenient(" + lenient + ")");
            super.setLenient(lenient);
        }

        @Override
        public int getFirstDayOfWeek() {
            note("getFirstDayOfWeek");
            return super.getFirstDayOfWeek();
        }

        @Override
        public int getMinimalDaysInFirstWeek() {
            note("getMinimalDaysInFirstWeek");
            return super.getMinimalDaysInFirstWeek();
        }

        @Override
        public int getWeekYear() {
            boolean was = quiet;
            quiet = true;
            int value = super.getWeekYear();
            quiet = was;
            note("getWeekYear=" + value);
            return value;
        }

        @Override
        public void setWeekDate(int weekYear, int weekOfYear, int dayOfWeek) {
            note("setWeekDate(" + weekYear + "," + weekOfYear + "," + dayOfWeek + ")");
            boolean was = quiet;
            quiet = true;
            super.setWeekDate(weekYear, weekOfYear, dayOfWeek);
            quiet = was;
        }

        @Override
        public int getWeeksInWeekYear() {
            note("getWeeksInWeekYear");
            return super.getWeeksInWeekYear();
        }

        @Override
        public int getMinimum(int field) {
            note("getMinimum(" + NAMES[field] + ")");
            return super.getMinimum(field);
        }

        @Override
        public int getMaximum(int field) {
            note("getMaximum(" + NAMES[field] + ")");
            return super.getMaximum(field);
        }

        @Override
        public int getActualMinimum(int field) {
            note("getActualMinimum(" + NAMES[field] + ")");
            return super.getActualMinimum(field);
        }

        @Override
        public int getActualMaximum(int field) {
            note("getActualMaximum(" + NAMES[field] + ")");
            return super.getActualMaximum(field);
        }

        @Override
        public int getGreatestMinimum(int field) {
            note("getGreatestMinimum(" + NAMES[field] + ")");
            return super.getGreatestMinimum(field);
        }

        @Override
        public int getLeastMaximum(int field) {
            note("getLeastMaximum(" + NAMES[field] + ")");
            return super.getLeastMaximum(field);
        }

        @Override
        public String getDisplayName(int field, int style, Locale locale) {
            String name = super.getDisplayName(field, style, locale);
            note("getDisplayName(" + NAMES[field] + "," + style + "," + locale + ")=" + name);
            return name;
        }

        @Override
        public Map<String, Integer> getDisplayNames(int field, int style, Locale locale) {
            Map<String, Integer> names = super.getDisplayNames(field, style, locale);
            note("getDisplayNames(" + NAMES[field] + "," + style + "," + locale + ")=" + (names == null ? "null" : new TreeMap<>(names).toString()));
            return names;
        }

        @Override
        public String getCalendarType() {
            note("getCalendarType");
            return super.getCalendarType();
        }

        @Override
        public Object clone() {
            note("clone");
            return super.clone();
        }

        @Override
        public boolean equals(Object other) {
            note("equals");
            return super.equals(other);
        }

        @Override
        public int hashCode() {
            note("hashCode");
            return super.hashCode();
        }
    }

    static String flush() {
        String text = log.toString();
        log.setLength(0);
        return text;
    }

    static SimpleDateFormat format(String pattern, Locale locale, String zone) {
        SimpleDateFormat f = new SimpleDateFormat(pattern, locale);
        f.setCalendar(new Noting(TimeZone.getTimeZone(zone), locale));
        flush();
        return f;
    }

    static void read(String pattern, String text, boolean lenient, String zone) {
        SimpleDateFormat f = format(pattern, Locale.US, zone);
        if (!lenient) {
            f.setLenient(false);
            flush();
        }
        ParsePosition pos = new ParsePosition(0);
        Date date;
        String ended;
        try {
            date = f.parse(text, pos);
            ended = date == null ? "null" : String.valueOf(date.getTime());
        } catch (RuntimeException e) {
            ended = e.getClass().getName() + ": " + e.getMessage();
        }
        System.out.println((lenient ? "read [" : "strict [") + pattern + "] [" + text + "] " + zone + " = " + ended + " @" + pos.getIndex() + "/"
                + pos.getErrorIndex() + " zone " + f.getTimeZone().getID() + ":" + flush());
    }

    public static void main(String[] args) {
        Date date = new Date(1720960245678L); // 2024-07-14T12:30:45.678Z
        Date early = new Date(-63549940677000L - 0L); // in 44 BC
        String letters = "GyYMLwWDdFEuaHkKhmsSzZX";
        for (int l = 0; l < letters.length(); l++) {
            for (int n = 1; n <= 5; n++) {
                if (letters.charAt(l) == 'X' && n > 3) {
                    continue;
                }
                String pattern = String.valueOf(letters.charAt(l)).repeat(n);
                SimpleDateFormat f = format(pattern, Locale.US, "America/Los_Angeles");
                String written = f.format(date);
                System.out.println("write [" + pattern + "] = [" + written + "]:" + flush());
            }
        }
        for (String pattern : new String[] {"yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "EEE, dd MMM yyyy HH:mm:ss zzz", "G y Y", "", "'x'"}) {
            SimpleDateFormat f = format(pattern, Locale.US, "UTC");
            System.out.println("write [" + pattern + "] = [" + f.format(date) + "]:" + flush());
            System.out.println("write early [" + pattern + "] = [" + f.format(early) + "]:" + flush());
        }
        // the members of the format that reach the calendar
        SimpleDateFormat f = format("yy", Locale.US, "UTC");
        f.setTimeZone(TimeZone.getTimeZone("Asia/Tokyo"));
        System.out.println("setTimeZone:" + flush());
        f.getTimeZone();
        System.out.println("getTimeZone:" + flush());
        f.setLenient(false);
        System.out.println("setLenient:" + flush());
        f.isLenient();
        System.out.println("isLenient:" + flush());
        f.set2DigitYearStart(new Date(0));
        System.out.println("set2DigitYearStart:" + flush());
        f.get2DigitYearStart();
        System.out.println("get2DigitYearStart:" + flush());
        Object copy = f.clone();
        System.out.println("clone:" + flush());
        f.equals(copy);
        System.out.println("equals:" + flush());
        f.hashCode();
        System.out.println("hashCode:" + flush());
        f.applyPattern("yyyy");
        System.out.println("applyPattern:" + flush());
        f.toPattern();
        System.out.println("toPattern:" + flush());
        f.format(date, new StringBuffer(), new FieldPosition(DateFormat.YEAR_FIELD));
        System.out.println("format with a position:" + flush());

        // what each letter tells the calendar of a text
        String[][] reads = {{"G", "AD"}, {"G", "BC"}, {"y", "2024"}, {"yy", "24"}, {"yy", "99"}, {"yy", "5"}, {"yy", "123"}, {"yyyy", "24"},
                {"yyyy", "2024"}, {"y", "-5"}, {"Y", "2024"}, {"YY", "24"}, {"M", "7"}, {"MM", "07"}, {"MMM", "Jul"}, {"MMMM", "July"},
                {"L", "7"}, {"LLL", "Jul"}, {"LLLL", "July"}, {"w", "29"}, {"W", "3"}, {"D", "196"}, {"d", "14"}, {"F", "2"}, {"E", "Sun"},
                {"EEEE", "Sunday"}, {"u", "7"}, {"u", "1"}, {"a", "PM"}, {"a", "AM"}, {"H", "0"}, {"H", "23"}, {"H", "24"}, {"k", "24"},
                {"k", "1"}, {"K", "0"}, {"K", "11"}, {"K", "12"}, {"h", "12"}, {"h", "1"}, {"h", "13"}, {"m", "30"}, {"s", "45"}, {"S", "678"},
                {"S", "6"}, {"SSS", "67"}, {"z", "PST"}, {"z", "PDT"}, {"z", "GMT"}, {"z", "UTC"}, {"z", "GMT+09:00"}, {"z", "GMT-8"},
                {"z", "+0900"}, {"z", "Pacific Standard Time"}, {"z", "JST"}, {"zzzz", "Japan Standard Time"}, {"z", "Z"}, {"Z", "+0900"},
                {"Z", "-0800"}, {"Z", "GMT+09:00"}, {"Z", "PST"}, {"Z", "Z"}, {"X", "+09"}, {"X", "Z"}, {"X", "-08"}, {"XX", "+0930"},
                {"XXX", "+09:30"}, {"XXX", "Z"}, {"X", "+0930"}, {"XX", "+09"}, {"XXX", "+0930"},
                {"yyyy-MM-dd", "2024-07-14"}, {"yyyy-MM-dd HH:mm:ss", "2024-07-14 12:30:45"}, {"yyyyMMdd", "20240714"},
                {"yyyyMMddHHmmss", "20240714123045"}, {"h:mm a", "12:30 PM"}, {"h:mm a", "12:30 AM"}, {"hh a", "07 PM"},
                {"EEE, dd MMM yyyy HH:mm:ss zzz", "Sun, 14 Jul 2024 12:30:45 GMT"},
                {"EEE, dd MMM yyyy HH:mm:ss zzz", "Mon, 14 Jul 2024 12:30:45 GMT"},
                {"yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "2024-07-14T12:30:45.678+09:00"}, {"yyyy-MM-dd'T'HH:mm:ss.SSSZ", "2024-07-14T12:30:45.678-0800"},
                {"yyyy-MM-dd", "2024-02-30"}, {"yyyy-MM-dd", "2024-13-01"}, {"yyyy-MM-dd", "2024-00-00"}, {"HH:mm:ss", "25:61:61"},
                {"yyyy-MM-dd D", "2024-07-14 5"}, {"D yyyy-MM-dd", "5 2024-07-14"}, {"yyyy-MM-dd E", "2024-07-14 Mon"},
                {"YYYY-'W'ww-u", "2024-W29-7"}, {"YYYY ww", "2024 29"}, {"yyyy-MM-dd G", "0044-03-15 BC"}, {"dd/MM/yy", "14/07/24"},
                {"MM/dd/yyyy", "01/11/12"}, {"MM/dd/yy", "01/02/-3"}, {"yyyy-MM-dd", "2024-07-14trailing"}, {"yyyy-MM-dd", " 2024-07-14"},
                {"yyyy-MM-dd", "2024-07"}, {"yyyy-MM-dd", "x"}, {"yyyy MM", "2024  07"}, {"yyyy  MM", "2024 07"}};
        for (String[] r : reads) {
            read(r[0], r[1], true, "America/Los_Angeles");
        }
        for (String[] r : reads) {
            read(r[0], r[1], false, "America/Los_Angeles");
        }
    }
}
