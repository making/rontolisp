import java.time.*;
import java.util.*;

public class Cal5 {

    static String limits(Calendar c) {
        StringBuilder b = new StringBuilder();
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            b.append(c.getMinimum(f)).append('/').append(c.getGreatestMinimum(f)).append('/').append(c.getLeastMaximum(f)).append('/').append(c.getMaximum(f)).append(' ');
        }
        return b.toString();
    }

    static String actual(Calendar c) {
        StringBuilder b = new StringBuilder();
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            b.append(c.getActualMinimum(f)).append('/');
            if (f != Calendar.YEAR && !(f == Calendar.WEEK_OF_MONTH && c.get(Calendar.YEAR) == 1582) && !((f == 3 || f == 4) && c.get(Calendar.ERA) == 0)) {
                b.append(c.getActualMaximum(f));
            }
            b.append(' ');
        }
        return b.toString();
    }

    static String fields(Calendar c) {
        StringBuilder b = new StringBuilder();
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            b.append(c.get(f)).append(' ');
        }
        return b.append(c.getTimeInMillis()).toString();
    }

    static String set(Calendar c) {
        StringBuilder b = new StringBuilder();
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            b.append(c.isSet(f) ? '1' : '0');
        }
        return b.toString();
    }

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"));
        Locale.setDefault(Locale.US);
        System.out.println(limits(new GregorianCalendar()));
        for (int first = 1; first <= 7; first++) {
            for (int least = 1; least <= 7; least++) {
                GregorianCalendar c = new GregorianCalendar();
                c.setFirstDayOfWeek(first);
                c.setMinimalDaysInFirstWeek(least);
                System.out.println(first + " " + least + " " + limits(c));
            }
        }
        System.out.println(limits(new GregorianCalendar(TimeZone.getTimeZone("GMT+3"), Locale.GERMANY)));
        int[][] dates = {{2024, 1, 30}, {2024, 0, 31}, {2023, 11, 31}, {2023, 1, 1}, {2023, 13, 40}, {2024, -1, 0}, {1582, 9, 4}, {1582, 9, 15}, {1582, 9, 10}, {1500, 1, 29},
                {1900, 1, 1}, {2000, 1, 1}, {1, 0, 1}, {0, 5, 5}, {-5, 5, 5}, {2026, 2, 29}, {2026, 9, 25}, {1970, 0, 1}, {2020, 0, 1}, {2020, 11, 31}, {2021, 0, 3}};
        for (int[] d : dates) {
            GregorianCalendar c = new GregorianCalendar(d[0], d[1], d[2]);
            System.out.println(Arrays.toString(d) + " " + set(c));
            System.out.println("  " + fields(c) + " " + set(c));
            System.out.println("  " + actual(c));
            c = new GregorianCalendar(d[0], d[1], d[2], 25, 61);
            System.out.println("  " + set(c) + " " + fields(c));
            c = new GregorianCalendar(d[0], d[1], d[2], 13, 5, 59);
            System.out.println("  " + set(c) + " " + fields(c));
            c = new GregorianCalendar(d[0], d[1], d[2]);
            c.set(Calendar.MONTH, Calendar.FEBRUARY);
            System.out.println("  month " + fields(c));
            c = new GregorianCalendar(d[0], d[1], d[2], 23, 59);
            c.set(Calendar.HOUR, 3);
            System.out.println("  hour " + fields(c));
            c = new GregorianCalendar(d[0], d[1], d[2]);
            c.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY);
            System.out.println("  weekday " + fields(c));
            c = new GregorianCalendar(d[0], d[1], d[2]);
            c.set(Calendar.AM_PM, Calendar.PM);
            System.out.println("  half " + fields(c));
            c = new GregorianCalendar(d[0], d[1], d[2]);
            c.set(Calendar.WEEK_OF_YEAR, 3);
            System.out.println("  week " + fields(c));
            c = new GregorianCalendar(d[0], d[1], d[2]);
            c.clear(Calendar.DAY_OF_MONTH);
            System.out.println("  cleared " + set(c) + " " + fields(c));
        }
        for (int year : new int[] {2024, 2023, 1900, 2000, 1582, 1500, 1580, 1600, 0, -1, -4, 4, 1700}) {
            System.out.print(new GregorianCalendar().isLeapYear(year) + " ");
        }
        System.out.println();
        GregorianCalendar c = new GregorianCalendar(2024, Calendar.MARCH, 31, 1, 30);
        System.out.println(c.toInstant() + " " + c.toZonedDateTime());
        System.out.println(fields(c) + " " + c.getTimeZone().getID() + " " + c.getFirstDayOfWeek() + " " + c.getMinimalDaysInFirstWeek() + " " + c.toZonedDateTime());
        System.out.println(c.getCalendarType());
        System.out.println(new GregorianCalendar(2024, 0, 1).equals(new GregorianCalendar(2024, 0, 1)) + " "
                + new GregorianCalendar(2024, 0, 1).compareTo(new GregorianCalendar(2024, 0, 2)));
    }
}
