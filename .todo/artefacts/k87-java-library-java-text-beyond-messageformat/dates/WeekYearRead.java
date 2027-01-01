import java.text.*;
import java.util.*;

// A week year read (the pattern letter Y): what the calendar is told, in which order, what
// the instant is, which readings fail and where; the century of a week year of two digits.
public class WeekYearRead {
    static final String[] NAMES = {"ERA", "YEAR", "MONTH", "WEEK_OF_YEAR", "WEEK_OF_MONTH", "DAY_OF_MONTH", "DAY_OF_YEAR",
            "DAY_OF_WEEK", "DAY_OF_WEEK_IN_MONTH", "AM_PM", "HOUR", "HOUR_OF_DAY", "MINUTE", "SECOND", "MILLISECOND", "ZONE_OFFSET",
            "DST_OFFSET"};

    static StringBuilder log = new StringBuilder();

    static boolean quiet;

    static class Noting extends GregorianCalendar {
        Noting(TimeZone zone, Locale locale) {
            super(zone, locale);
        }

        static void note(String text) {
            if (!quiet) {
                log.append(' ').append(text);
            }
        }

        @Override
        public void set(int field, int value) {
            note("set(" + NAMES[field] + "," + value + ")");
            super.set(field, value);
        }

        @Override
        public void setWeekDate(int year, int week, int day) {
            StringBuilder set = new StringBuilder();
            for (int f = 0; f < FIELD_COUNT; f++) {
                if (isSet(f)) {
                    set.append(set.length() == 0 ? "" : ",").append(NAMES[f]);
                }
            }
            note("setWeekDate(" + year + "," + week + "," + day + "){" + set + "}");
            boolean was = quiet;
            quiet = true;
            try {
                super.setWeekDate(year, week, day);
            } finally {
                quiet = was;
            }
        }

        @Override
        public boolean isLenient() {
            note("isLenient");
            return super.isLenient();
        }

        @Override
        public int getWeekYear() {
            note("getWeekYear");
            return super.getWeekYear();
        }

        @Override
        public int get(int field) {
            note("get(" + NAMES[field] + ")");
            return super.get(field);
        }

        @Override
        public int getActualMaximum(int field) {
            note("getActualMaximum(" + NAMES[field] + ")");
            return super.getActualMaximum(field);
        }

        @Override
        public int getActualMinimum(int field) {
            note("getActualMinimum(" + NAMES[field] + ")");
            return super.getActualMinimum(field);
        }
    }

    static void read(String pattern, String text, Locale locale, boolean lenient) {
        SimpleDateFormat f = new SimpleDateFormat(pattern, locale);
        f.setCalendar(new Noting(TimeZone.getTimeZone("UTC"), locale));
        f.setLenient(lenient);
        f.set2DigitYearStart(new Date(-724000000000L)); // 1947-01-22T08:53:20Z
        log.setLength(0);
        ParsePosition pos = new ParsePosition(0);
        String read;
        try {
            Date date = f.parse(text, pos);
            read = date == null ? "null" : String.valueOf(date.getTime());
        } catch (RuntimeException e) {
            read = e.toString();
        }
        System.out.println("[" + pattern + "] [" + text + "] " + locale + (lenient ? "" : " strict") + " = " + read + " @" + pos.getIndex() + "/"
                + pos.getErrorIndex() + ":" + log);
    }

    public static void main(String[] args) {
        String[][] cases = {{"YYYY", "2024"}, {"Y", "2024"}, {"YY", "24"}, {"YY", "47"}, {"YY", "48"}, {"YY", "46"}, {"YY ww u", "47 01 1"},
                {"YY ww u", "47 04 2"}, {"YY ww u", "47 04 4"}, {"YY-MM-dd", "47-01-01"}, {"YY", "5"}, {"YY", "-5"}, {"YY", "123"},
                {"YYYY ww", "2024 29"}, {"YYYY ww u", "2024 29 7"}, {"YYYY ww E", "2024 29 Sun"}, {"YYYY-'W'ww-u", "2020-W53-7"}, {"YYYY-'W'ww-u", "2021-W53-7"},
                {"YYYY-'W'ww-u", "2024-W00-1"}, {"YYYY-'W'ww-u", "2024-W54-1"}, {"YYYY-'W'ww-u", "2024-W29-0"}, {"YYYY-'W'ww-u", "2024-W29-8"},
                {"YYYY-'W'ww-u", "2024-W29-9"}, {"YYYY-'W'ww-u", "2024-W29-20"}, {"YYYY-'W'ww-u", "2024-W29--1"}, {"YYYY-MM-dd", "2024-07-14"}, {"YYYY-MM-dd", "2024-01-01"}, {"YYYY-MM-dd", "2024-12-30"},
                {"yyyy YYYY", "2023 2024"}, {"YYYY yyyy", "2024 2023"}, {"YYYY yyyy ww u", "2024 2023 29 7"}, {"yyyy ww YYYY", "2023 29 2024"},
                {"YYYY D", "2024 196"}, {"YYYY W", "2024 3"}, {"YYYY F E", "2024 3 Sun"}, {"YYYY MM W", "2024 07 3"},
                {"YYYY HH:mm", "2024 12:30"}, {"HH:mm YYYY", "12:30 2024"}, {"YYYY ww u HH:mm:ss.SSS", "2024 29 7 12:30:45.678"}, {"YYYY ww u HH", "2024 29 7 26"},
                {"YYYY ww u hh a", "2024 29 7 03 PM"}, {"YYYY ww u Z", "2024 29 7 +0900"}, {"Z YYYY ww u", "+0900 2024 29 7"}, {"YYYY ww u z", "2024 29 7 GMT-05:00"},
                {"YYYY ww u z", "2024 29 7 UTC"}, {"G YYYY", "BC 2024"}, {"YYYY G", "2024 BC"}, {"YYYY G", "2024 AD"}, {"YYYY ww u G", "2024 29 7 BC"},
                {"YYYY", "0"}, {"YYYY", "-5"}, {"YYYY", "1"}, {"YYYY", "99999999999"}, {"YYYY YY", "2023 24"}, {"YY YYYY", "24 2023"}, {"YYYY ww ww", "2024 29 30"},
                {"yy YY", "24 25"}, {"YY yy", "25 24"}, {"YY yy", "47 47"}, {"yy YY", "47 47"}, {"YYYYww", "202429"}, {"YYYYwwu", "2024297"}, {"YYYY ww", "2024"}, {"YYYY ww", "2024 "}, {"YYYY", ""},
                {"YYYY", "x"}, {"YYYY", " 2024"}, {"YYYY EEE", "2024 Mon"}, {"EEE YYYY", "Mon 2024"}, {"YYYY-MM-dd'T'HH:mm:ss", "2024-07-14T12:30:45"}};
        for (Locale locale : new Locale[] {Locale.US, Locale.UK}) {
            for (boolean lenient : new boolean[] {true, false}) {
                for (String[] c : cases) {
                    read(c[0], c[1], locale, lenient);
                }
            }
        }
    }
}
