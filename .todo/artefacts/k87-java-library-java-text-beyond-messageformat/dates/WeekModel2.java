import java.util.*;

// The day a week date names, counted from the first day of week 1 of the week year's own
// calendar; the era the fields stand in; the count of a week year's weeks; the week year of
// a day before the year 1.
public class WeekModel2 {
    static final int[] BEFORE = {0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334, 365};

    // the first day of a year: the Julian through 1582, the Gregorian after
    static long first(long year) {
        boolean julian = year <= 1582;
        long days = 365 * year + Math.floorDiv(year + 3, 4L);
        return julian ? days - 719530L : days - Math.floorDiv(year + 99, 100L) + Math.floorDiv(year + 399, 400L) - 719528L;
    }

    static int dayOfWeek(long day) {
        return (int) Math.floorMod(day + 4, 7L) + 1;
    }

    static long weekOne(long first, int firstDayOfWeek, int minimalDays) {
        long start = first - Math.floorMod(dayOfWeek(first) - firstDayOfWeek, 7);
        return 7 - (first - start) >= minimalDays ? start : start + 7;
    }

    static int weeks(long year, int start, int least) {
        return (int) (weekOne(first(year + 1), start, least) - weekOne(first(year), start, least)) / 7;
    }

    static GregorianCalendar utc(int start, int least) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
        c.setFirstDayOfWeek(start);
        c.setMinimalDaysInFirstWeek(least);
        return c;
    }

    public static void main(String[] args) {
        Random r = new Random(11);
        String[] zones = {"UTC", "America/Los_Angeles", "Asia/Tokyo", "Europe/London", "GMT+05:30"};
        int total = 0;
        int differ = 0;
        int refusedDiffer = 0;
        int refused = 0;
        GregorianCalendar utc = utc(1, 1);
        for (int i = 0; i < 1000000; i++) {
            GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zones[r.nextInt(zones.length)]), Locale.US);
            c.setFirstDayOfWeek(1 + r.nextInt(7));
            c.setMinimalDaysInFirstWeek(1 + r.nextInt(7));
            boolean strict = r.nextInt(2) == 0;
            int range = r.nextInt(3);
            long day = range == 0 ? -141427 + r.nextInt(1200) - 600 : range == 1 ? r.nextInt(40000) - 20000 : -719164 + r.nextInt(3000) - 1500;
            c.setTimeInMillis(day * 86400000L + r.nextInt(86400000));
            StringBuilder said = new StringBuilder();
            said.append(c.getTimeZone().getID()).append(' ').append(c.getFirstDayOfWeek()).append('/').append(c.getMinimalDaysInFirstWeek()).append(" at ").append(c.getTimeInMillis());
            if (r.nextInt(3) == 0) {
                c.clear();
                said.append(" cleared");
            }
            int sets = r.nextInt(4);
            for (int s = 0; s < sets; s++) {
                int field = r.nextInt(17);
                int value = field == 0 ? r.nextInt(2) : field == 1 ? r.nextInt(5) - 2 + (r.nextInt(3) == 0 ? 2020 : 0) : field == 15 || field == 16 ? (r.nextInt(27) - 13) * 3600000 : r.nextInt(60) - (r.nextBoolean() ? 15 : 0);
                c.set(field, value);
                said.append(" set(").append(field).append(',').append(value).append(')');
            }
            int year = range == 0 ? 1580 + r.nextInt(5) : range == 1 ? 1900 + r.nextInt(200) : r.nextInt(7) - 3;
            int week = r.nextInt(4) == 0 ? r.nextInt(200) - 100 : 1 + r.nextInt(53);
            int dow = 1 + r.nextInt(7);
            said.append(strict ? " strict" : "");
            GregorianCalendar real = (GregorianCalendar) c.clone();
            real.setLenient(!strict);
            String answer;
            try {
                real.setWeekDate(year, week, dow);
                answer = "" + real.getTimeInMillis();
            } catch (IllegalArgumentException e) {
                answer = e.getMessage();
                refused++;
            }
            // the model
            GregorianCalendar done = (GregorianCalendar) c.clone();
            done.getTimeInMillis();
            int era = done.get(Calendar.ERA);
            long y = era == 1 ? year : 1L - year;
            long named = weekOne(first(y), c.getFirstDayOfWeek(), c.getMinimalDaysInFirstWeek()) + 7L * (week - 1) + Math.floorMod(dow - c.getFirstDayOfWeek(), 7);
            utc.setFirstDayOfWeek(c.getFirstDayOfWeek());
            utc.setMinimalDaysInFirstWeek(c.getMinimalDaysInFirstWeek());
            utc.setTimeInMillis(named * 86400000L);
            String model;
            if (strict && (utc.getWeekYear() != year || utc.get(Calendar.WEEK_OF_YEAR) != week)) {
                model = null;
            } else {
                GregorianCalendar m = (GregorianCalendar) c.clone();
                m.setLenient(!strict);
                m.set(Calendar.ERA, utc.get(Calendar.ERA));
                m.set(Calendar.YEAR, utc.get(Calendar.YEAR));
                m.set(Calendar.WEEK_OF_YEAR, utc.get(Calendar.WEEK_OF_YEAR));
                m.set(Calendar.MONTH, utc.get(Calendar.MONTH));
                m.set(Calendar.DAY_OF_MONTH, utc.get(Calendar.DAY_OF_MONTH));
                try {
                    model = "" + m.getTimeInMillis();
                } catch (IllegalArgumentException e) {
                    model = e.getMessage();
                }
            }
            total++;
            if (!Objects.equals(model, answer)) {
                if (differ++ < 40) {
                    System.out.println(said + " week date " + year + "-W" + week + "-" + dow + ": " + answer + " not " + model);
                }
            }
        }
        System.out.println("total " + total + " refused " + refused + " differ " + differ);
        // the weeks of a week year, of the years 1 to 4000 and of those before
        int weeksChecked = 0;
        int weeksDiffer = 0;
        int before = 0;
        int beforeDiffer = 0;
        for (int start = 1; start <= 7; start++) {
            for (int least = 1; least <= 7; least++) {
                GregorianCalendar c = utc(start, least);
                for (int year = -3000; year <= 4000; year++) {
                    c.setTimeInMillis((first(year) + 180) * 86400000L);
                    int weeks = c.getWeeksInWeekYear();
                    if (year >= 1) {
                        weeksChecked++;
                        if (weeks != weeks(year, start, least) && weeksDiffer++ < 20) {
                            System.out.println("weeks of " + year + " in " + start + "/" + least + ": " + weeks + " not " + weeks(year, start, least));
                        }
                    } else {
                        before++;
                        if (weeks != weeks(1 - year, start, least) && beforeDiffer++ < 20) {
                            System.out.println("weeks of " + year + " in " + start + "/" + least + ": " + weeks + " not " + weeks(1 - year, start, least) + " (the year's own "
                                    + weeks(year, start, least) + ")");
                        }
                    }
                }
            }
        }
        System.out.println("weeks checked " + weeksChecked + " differ " + weeksDiffer + "; before the year 1, by the year of the era: " + before + " differ " + beforeDiffer);
        // the weeks asked on every day about a new year
        int days = 0;
        int daysDiffer = 0;
        for (int start = 1; start <= 7; start++) {
            for (int least = 1; least <= 7; least++) {
                GregorianCalendar c = utc(start, least);
                for (long day = -719162; day <= 200000; day++) {
                    if (day == -718000) {
                        day = -150000;
                    }
                    if (day == -130000) {
                        day = 0;
                    }
                    c.setTimeInMillis(day * 86400000L);
                    days++;
                    int weekYear = c.getWeekYear();
                    if (c.getWeeksInWeekYear() != weeks(weekYear, start, least) && daysDiffer++ < 20) {
                        System.out.println("weeks on day " + day + " of week year " + weekYear + " in " + start + "/" + least + ": " + c.getWeeksInWeekYear() + " not "
                                + weeks(weekYear, start, least));
                    }
                }
            }
        }
        System.out.println("days checked " + days + " differ " + daysDiffer);
        // the week year before the year 1
        int early = 0;
        int earlyDiffer = 0;
        for (int start = 1; start <= 7; start++) {
            for (int least = 1; least <= 7; least++) {
                GregorianCalendar c = utc(start, least);
                for (long day = -719165 - 20000; day < -719162; day++) {
                    c.setTimeInMillis(day * 86400000L);
                    int year = c.get(Calendar.ERA) == 1 ? c.get(Calendar.YEAR) : 1 - c.get(Calendar.YEAR);
                    int week = c.get(Calendar.WEEK_OF_YEAR);
                    int month = c.get(Calendar.MONTH);
                    int expected = week == 1 && month == Calendar.DECEMBER ? year + 1 : week > 6 && month == Calendar.JANUARY ? year - 1 : year;
                    early++;
                    if (expected != c.getWeekYear() && earlyDiffer++ < 60) {
                        System.out.println("week year on day " + day + " (" + year + "-" + (month + 1) + "-" + c.get(Calendar.DAY_OF_MONTH) + " week " + week + ") in " + start + "/" + least
                                + ": " + c.getWeekYear() + " not " + expected);
                    }
                }
            }
        }
        System.out.println("early days " + early + " differ " + earlyDiffer);
    }
}
