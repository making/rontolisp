import java.util.*;

// The week year of a day before the year 1: by the week year of the day of the same number
// in the year of the era's number counted from the year 1.
public class WeekYearBefore {
    static long first(long year) {
        return 365 * year + Math.floorDiv(year + 3, 4L) - 719530L;
    }

    static int dayOfWeek(long day) {
        return (int) Math.floorMod(day + 4, 7L) + 1;
    }

    static long weekOne(long first, int firstDayOfWeek, int minimalDays) {
        long start = first - Math.floorMod(dayOfWeek(first) - firstDayOfWeek, 7);
        return 7 - (first - start) >= minimalDays ? start : start + 7;
    }

    public static void main(String[] args) {
        int checked = 0;
        int differ = 0;
        int weeksDiffer = 0;
        for (int start = 1; start <= 7; start++) {
            for (int least = 1; least <= 7; least++) {
                GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
                c.setFirstDayOfWeek(start);
                c.setMinimalDaysInFirstWeek(least);
                for (long day = -719165 - 300000; day <= -719165; day++) {
                    c.setTimeInMillis(day * 86400000L);
                    int ofEra = c.get(Calendar.YEAR);
                    int year = 1 - ofEra;
                    if (c.get(Calendar.ERA) != 0) {
                        System.out.println("not before: " + day);
                        continue;
                    }
                    long there = first(ofEra) + c.get(Calendar.DAY_OF_YEAR) - 1;
                    int step = there >= weekOne(first(ofEra + 1), start, least) ? 1 : there < weekOne(first(ofEra), start, least) ? -1 : 0;
                    int expected = year + step;
                    checked++;
                    if (expected != c.getWeekYear() && differ++ < 40) {
                        System.out.println("week year on day " + day + " (" + year + "-" + (c.get(Calendar.MONTH) + 1) + "-" + c.get(Calendar.DAY_OF_MONTH) + " week "
                                + c.get(Calendar.WEEK_OF_YEAR) + " day of year " + c.get(Calendar.DAY_OF_YEAR) + ") in " + start + "/" + least + ": " + c.getWeekYear() + " not " + expected);
                    }
                    int weekYear = c.getWeekYear();
                    int counted = weekYear <= 0 ? 1 - weekYear : weekYear;
                    int weeks = (int) (weekOne(first(counted + 1), start, least) - weekOne(first(counted), start, least)) / 7;
                    if (weeks != c.getWeeksInWeekYear() && weeksDiffer++ < 20) {
                        System.out.println("weeks on day " + day + " (" + year + "-" + (c.get(Calendar.MONTH) + 1) + "-" + c.get(Calendar.DAY_OF_MONTH) + ", week year " + weekYear + ") in " + start
                                + "/" + least + ": " + c.getWeeksInWeekYear() + " not " + weeks);
                    }
                }
            }
        }
        System.out.println("checked " + checked + " differ " + differ + ", weeks differ " + weeksDiffer);
    }
}
