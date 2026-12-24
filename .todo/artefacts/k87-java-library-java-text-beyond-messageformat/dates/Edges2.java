import java.text.*;
import java.util.*;

// Three questions Edges left: the week year of every day of the years 1 to 2500 and about
// the change of calendar against the fields (no day before the year 1 agrees, some do
// not); the fixed zones' names read in each locale; where a field that stands twice in a
// pattern is set.
public class Edges2 {
    static StringBuilder log = new StringBuilder();

    static final String[] NAMES = {"ERA", "YEAR", "MONTH", "WEEK_OF_YEAR", "WEEK_OF_MONTH", "DAY_OF_MONTH", "DAY_OF_YEAR",
            "DAY_OF_WEEK", "DAY_OF_WEEK_IN_MONTH", "AM_PM", "HOUR", "HOUR_OF_DAY", "MINUTE", "SECOND", "MILLISECOND", "ZONE_OFFSET",
            "DST_OFFSET"};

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
        public void setTimeZone(TimeZone zone) {
            log.append(" setTimeZone(").append(zone.getID()).append(')');
            super.setTimeZone(zone);
        }
    }

    public static void main(String[] args) {
        int checked = 0;
        int differ = 0;
        int differAfter = 0;
        long firstAgreeing = Long.MAX_VALUE;
        for (int[] pair : new int[][] {{1, 1}, {2, 4}, {7, 7}, {4, 3}, {1, 7}, {2, 1}, {5, 4}}) {
            GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
            c.setFirstDayOfWeek(pair[0]);
            c.setMinimalDaysInFirstWeek(pair[1]);
            // the days from 0001-01-01 (day -719164 of the era of 1970) through the year 2500
            for (long day = -719164 - 800; day <= 193700; day++) {
                c.setTimeInMillis(day * 86400000L);
                int year = c.get(Calendar.ERA) == GregorianCalendar.AD ? c.get(Calendar.YEAR) : 1 - c.get(Calendar.YEAR);
                int week = c.get(Calendar.WEEK_OF_YEAR);
                int month = c.get(Calendar.MONTH);
                int expected = week == 1 && month == Calendar.DECEMBER ? year + 1 : week >= 52 && month == Calendar.JANUARY ? year - 1 : year;
                checked++;
                if (expected != c.getWeekYear()) {
                    differ++;
                    if (year >= 1) {
                        if (differAfter++ < 30) {
                            System.out.println("week year differs at day " + day + " pair " + pair[0] + "/" + pair[1] + ": " + c.getWeekYear() + " not "
                                    + expected + " (year " + year + " month " + month + " week " + week + ")");
                        }
                    }
                }
            }
        }
        System.out.println("week years checked " + checked + ", differ " + differ + ", of them in the year 1 or later " + differAfter);
        for (Locale locale : new Locale[] {Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA}) {
            for (String zone : new String[] {"UTC", "GMT", "GMT+09:00", "Etc/UTC", "Etc/GMT+5"}) {
                for (String text : new String[] {"UTC", "GMT", "Coordinated Universal Time", "Greenwich Mean Time", "GMT-05:00", "GMT+09:00"}) {
                    for (String pattern : new String[] {"z", "zzzz"}) {
                        SimpleDateFormat f = new SimpleDateFormat(pattern, locale);
                        f.setCalendar(new Noting(TimeZone.getTimeZone(zone), locale));
                        log.setLength(0);
                        ParsePosition pos = new ParsePosition(0);
                        Date date = f.parse(text, pos);
                        System.out.println((locale == Locale.ROOT ? "root" : locale) + " " + pattern + " in " + zone + " [" + text + "] = "
                                + (date == null ? "null" : date.getTime()) + " @" + pos.getIndex() + "/" + pos.getErrorIndex() + " zone "
                                + f.getTimeZone().getID() + ":" + log);
                    }
                }
            }
        }
        for (String[] r : new String[][] {{"dd DDD dd", "14 005 20"}, {"DDD dd DDD", "005 14 006"}, {"yyyy MM yyyy", "2024 07 2025"},
                {"HH a hh HH", "13 PM 02 15"}, {"z HH z", "GMT+01:00 12 GMT+02:00"}, {"HH z yyyy", "12 GMT+01:00 2024"},
                {"z yyyy", "UTC 2024"}, {"yyyy z MM", "2024 UTC 07"}, {"MM dd MM", "07 14 08"}, {"E dd E", "Sun 14 Mon"}}) {
            SimpleDateFormat f = new SimpleDateFormat(r[0], Locale.US);
            f.setCalendar(new Noting(TimeZone.getTimeZone("America/Los_Angeles"), Locale.US));
            log.setLength(0);
            ParsePosition pos = new ParsePosition(0);
            Date date = f.parse(r[1], pos);
            System.out.println("twice [" + r[0] + "] [" + r[1] + "] = " + (date == null ? "null" : date.getTime()) + " @" + pos.getIndex() + "/"
                    + pos.getErrorIndex() + ":" + log);
        }
    }
}
