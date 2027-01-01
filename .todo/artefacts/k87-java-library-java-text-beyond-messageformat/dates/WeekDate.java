import java.util.*;

// GregorianCalendar.setWeekDate and getWeeksInWeekYear: what instant a week date names
// (the time of day, a zone whose clock changes, what was set before), which values are
// refused, and the count of a week year's weeks.
public class WeekDate {
    static final TimeZone UTC = TimeZone.getTimeZone("UTC");

    static String state(GregorianCalendar c) {
        StringBuilder s = new StringBuilder();
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            s.append(c.isSet(f) ? '1' : '0');
        }
        return s.toString();
    }

    static String fields(GregorianCalendar c) {
        StringBuilder s = new StringBuilder();
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            s.append(f == 0 ? "" : " ").append(c.get(f));
        }
        return s.toString();
    }

    static String week(GregorianCalendar c, int year, int week, int day) {
        try {
            c.setWeekDate(year, week, day);
            String set = state(c);
            return c.getTimeInMillis() + " " + set;
        } catch (RuntimeException e) {
            String after;
            try {
                after = " then " + c.getTimeInMillis();
            } catch (RuntimeException f) {
                after = " then " + f.getMessage();
            }
            return e.getClass().getSimpleName() + ": " + e.getMessage() + after;
        }
    }

    static GregorianCalendar of(TimeZone zone, int first, int least, long instant) {
        GregorianCalendar c = new GregorianCalendar(zone, Locale.US);
        c.setFirstDayOfWeek(first);
        c.setMinimalDaysInFirstWeek(least);
        c.setTimeInMillis(instant);
        return c;
    }

    public static void main(String[] args) {
        long noon = 1720960245678L; // 2024-07-14T12:30:45.678Z
        int[][] pairs = {{1, 1}, {2, 4}, {7, 7}, {4, 3}};
        // the date of a week date, the time of day kept
        for (int[] pair : pairs) {
            for (boolean lenient : new boolean[] {true, false}) {
                for (int[] w : new int[][] {{2024, 1, 1}, {2024, 1, 2}, {2024, 29, 1}, {2024, 52, 7}, {2024, 53, 1}, {2024, 54, 1}, {2024, 0, 1},
                        {2024, -3, 4}, {2024, 100, 4}, {2020, 53, 6}, {2021, 53, 6}, {2024, 1, 0}, {2024, 1, 8}, {2024, 1, -1}, {2024, 1, 15},
                        {1, 1, 1}, {0, 1, 1}, {-1, 1, 1}, {0, 53, 3}, {1582, 1, 3}, {1582, 40, 5}, {1582, 41, 5}, {1582, 42, 1}, {1582, 50, 1}, {1582, 51, 6},
                        {1582, 52, 6}, {1582, 53, 6}, {1583, 1, 7}, {1583, 52, 7}, {1581, 52, 1}, {9999, 52, 1}, {292278994, 10, 1}, {292278995, 1, 1},
                        {292278993, 60, 1}, {2147483647, 1, 1}, {-2147483648, 1, 1}, {2024, 2147483647, 1}, {2024, -2147483648, 1}, {2024, 1, 2147483647}}) {
                    GregorianCalendar c = of(UTC, pair[0], pair[1], noon);
                    c.setLenient(lenient);
                    System.out.println(pair[0] + "/" + pair[1] + (lenient ? " " : " strict ") + w[0] + "-W" + w[1] + "-" + w[2] + " = " + week(c, w[0], w[1], w[2]));
                }
            }
        }
        // a zone whose clock changes: local times skipped and repeated, before and after
        TimeZone la = TimeZone.getTimeZone("America/Los_Angeles");
        for (long instant : new long[] {1720960245678L, 1704447045678L, 1710066600000L /* 2024-03-10T02:30-08:00 */, 1710063000000L /* 01:30-08:00 */,
                1730622600000L /* 2024-11-03T01:30-07:00 */, 1730626200000L /* 01:30-08:00 */, 1710065400000L, 1709980200000L /* 2024-03-09T02:30-08:00 */}) {
            for (int[] w : new int[][] {{2024, 10, 1}, {2024, 11, 1}, {2024, 11, 2}, {2024, 45, 1}, {2024, 45, 2}, {2024, 1, 1}, {2024, 29, 1}}) {
                GregorianCalendar c = of(la, 1, 1, instant);
                System.out.println("LA " + instant + " " + w[0] + "-W" + w[1] + "-" + w[2] + " = " + week(c, w[0], w[1], w[2]) + " [" + fields(c) + "]");
            }
        }
        // what was set before and not computed: in each order
        for (int field = 0; field < Calendar.FIELD_COUNT; field++) {
            for (boolean cleared : new boolean[] {false, true}) {
                for (boolean lenient : new boolean[] {true, false}) {
                    for (int value : new int[] {0, 1, 3, 30}) {
                        GregorianCalendar c = of(la, 1, 1, noon);
                        c.setLenient(lenient);
                        if (cleared) {
                            c.clear();
                        }
                        c.set(field, value);
                        System.out.println("set " + field + "=" + value + (cleared ? " cleared" : "") + (lenient ? "" : " strict") + " = " + week(c, 2023, 29, 3));
                    }
                }
            }
        }
        // after clear alone, and after clear with a time of day in two fields
        for (boolean lenient : new boolean[] {true, false}) {
            GregorianCalendar c = of(la, 1, 1, noon);
            c.setLenient(lenient);
            c.clear();
            System.out.println("clear = " + week(c, 2023, 29, 3));
            c.clear();
            c.set(Calendar.AM_PM, 1);
            c.set(Calendar.HOUR, 3);
            c.set(Calendar.MINUTE, 4);
            c.set(Calendar.SECOND, 5);
            c.set(Calendar.MILLISECOND, 6);
            System.out.println("clear, 3:04:05.006 PM = " + week(c, 2023, 29, 3));
            c.clear();
            c.set(Calendar.HOUR_OF_DAY, 26);
            System.out.println("clear, hour 26 = " + week(c, 2023, 29, 3));
            c.clear();
            c.set(Calendar.ZONE_OFFSET, 9 * 3600000);
            c.set(Calendar.DST_OFFSET, 0);
            c.set(Calendar.HOUR_OF_DAY, 5);
            System.out.println("clear, zone +9, hour 5 = " + week(c, 2023, 29, 3) + " [" + fields(c) + "]");
            c.clear();
            c.set(Calendar.YEAR, 2000);
            c.set(Calendar.MONTH, 1);
            c.set(Calendar.DAY_OF_MONTH, 31);
            System.out.println("clear, 2000-02-31 = " + week(c, 2023, 29, 3));
            c.clear();
            c.set(Calendar.ERA, 0);
            System.out.println("clear, BC = " + week(c, 2023, 29, 3) + " [" + fields(c) + "]");
        }
        // what stands after: a set joins the fields, the week fields are computed
        GregorianCalendar after = of(UTC, 2, 4, noon);
        after.setWeekDate(2020, 53, 6);
        after.set(Calendar.DAY_OF_WEEK, 3);
        System.out.println("after, DAY_OF_WEEK 3 = " + after.getTimeInMillis());
        after.setWeekDate(2020, 53, 6);
        after.set(Calendar.WEEK_OF_YEAR, 3);
        System.out.println("after, WEEK_OF_YEAR 3 = " + after.getTimeInMillis());
        after.setWeekDate(2020, 53, 6);
        after.set(Calendar.YEAR, 2019);
        System.out.println("after, YEAR 2019 = " + after.getTimeInMillis());
        // the weeks of a week year
        for (int[] pair : pairs) {
            StringBuilder line = new StringBuilder();
            for (int year : new int[] {-4, -3, -2, -1, 0, 1, 2, 3, 4, 5, 6, 1500, 1580, 1581, 1582, 1583, 1584, 2015, 2016, 2019, 2020, 2021, 2022, 2023, 2024, 2025, 2026, 2027, 2028}) {
                GregorianCalendar c = of(UTC, pair[0], pair[1], noon);
                c.setWeekDate(year, 20, 4);
                int weeks;
                try {
                    weeks = c.getWeeksInWeekYear();
                    line.append(' ').append(year).append(':').append(c.getWeekYear()).append(':').append(weeks);
                } catch (RuntimeException e) {
                    line.append(' ').append(year).append(':').append(e);
                }
            }
            System.out.println("weeks " + pair[0] + "/" + pair[1] + line);
        }
        // with a field set and not computed
        GregorianCalendar pending = of(UTC, 2, 4, noon);
        pending.set(Calendar.YEAR, 2020);
        System.out.println("weeks with YEAR 2020 set = " + pending.getWeeksInWeekYear() + " " + state(pending));
        pending.setLenient(false);
        pending.set(Calendar.MONTH, 15);
        try {
            System.out.println("weeks with MONTH 15 set, strict = " + pending.getWeeksInWeekYear());
        } catch (RuntimeException e) {
            System.out.println("weeks with MONTH 15 set, strict = " + e);
        }
        try {
            System.out.println("week year with MONTH 15 set, strict = " + pending.getWeekYear());
        } catch (RuntimeException e) {
            System.out.println("week year with MONTH 15 set, strict = " + e);
        }
    }
}
