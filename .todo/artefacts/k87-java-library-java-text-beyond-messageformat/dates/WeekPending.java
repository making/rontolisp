import java.text.*;
import java.util.*;

// Whether asking a calendar for its week year and for the weeks of it computes the fields
// set; a day of the week read beside a week year at the ends of an int; what a set after a
// week date joins; a week date of a calendar whose zone skips or repeats the local time.
public class WeekPending {
    static GregorianCalendar pending(boolean lenient) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
        c.clear();
        c.setLenient(lenient);
        c.set(2024, Calendar.JANUARY, lenient ? 60 : 30);
        return c;
    }

    static String date(Calendar c) {
        return c.get(Calendar.ERA) + " " + c.get(Calendar.YEAR) + "-" + (c.get(Calendar.MONTH) + 1) + "-" + c.get(Calendar.DAY_OF_MONTH) + " "
                + c.get(Calendar.HOUR_OF_DAY) + ":" + c.get(Calendar.MINUTE) + " " + c.getTimeInMillis();
    }

    static String sets(Calendar c) {
        StringBuilder b = new StringBuilder();
        for (int f = 0; f < 17; f++) {
            b.append(c.isSet(f) ? '1' : '0');
        }
        return b.toString();
    }

    public static void main(String[] args) {
        for (boolean lenient : new boolean[] {true, false}) {
            GregorianCalendar a = pending(lenient), b = pending(lenient), d = pending(lenient);
            System.out.println("weeks " + a.getWeeksInWeekYear() + " then set " + sets(a));
            a.set(Calendar.MONTH, Calendar.MARCH);
            System.out.println("  and a month: " + date(a));
            System.out.println("week year " + b.getWeekYear() + " then set " + sets(b));
            b.set(Calendar.MONTH, Calendar.MARCH);
            System.out.println("  and a month: " + date(b));
            d.set(Calendar.MONTH, Calendar.MARCH);
            System.out.println("  neither asked: " + date(d));
        }
        for (String day : new String[] {"2147483647", "-2147483648", "2147483648", "-2147483649", "-2147483647", "99999999999999999999", "-99999999999999999999"}) {
            SimpleDateFormat f = new SimpleDateFormat("YYYY ww u", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            ParsePosition pos = new ParsePosition(0);
            Date read = f.parse("2024 29 " + day, pos);
            System.out.println("day " + day + ": " + (read == null ? "null" : read.getTime()) + " @" + pos.getIndex() + "/" + pos.getErrorIndex());
        }
        for (String zone : new String[] {"America/Los_Angeles", "Europe/London", "America/Sao_Paulo"}) {
            for (int[] week : new int[][] {{2024, 11, 1}, {2024, 45, 1}, {2024, 14, 1}, {2024, 44, 1}, {2018, 45, 1}}) {
                GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zone), Locale.US);
                c.clear();
                c.set(2024, Calendar.JANUARY, 1, 1, 30);
                c.setWeekDate(week[0], week[1], week[2]);
                String one = date(c);
                c.set(2024, Calendar.JANUARY, 1, 2, 30);
                c.setWeekDate(week[0], week[1], week[2]);
                String two = date(c);
                c.set(2024, Calendar.JANUARY, 1, 0, 0);
                c.setWeekDate(week[0], week[1], week[2]);
                System.out.println(zone + " " + week[0] + "-W" + week[1] + "-" + week[2] + ": " + one + " | " + two + " | " + date(c));
            }
        }
        // the extremes
        for (int[] week : new int[][] {{Integer.MAX_VALUE, 1, 1}, {Integer.MIN_VALUE, 1, 1}, {292278994, 33, 1}, {292278995, 1, 1}, {2024, Integer.MAX_VALUE, 1}, {2024, Integer.MIN_VALUE, 7},
                {Integer.MAX_VALUE, Integer.MAX_VALUE, 7}, {Integer.MIN_VALUE, Integer.MIN_VALUE, 1}}) {
            for (int era = 0; era < 2; era++) {
                GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
                c.clear();
                c.set(Calendar.ERA, era);
                String said;
                try {
                    c.setWeekDate(week[0], week[1], week[2]);
                    said = date(c);
                } catch (RuntimeException e) {
                    said = e.toString();
                }
                System.out.println("era " + era + " " + week[0] + "-W" + week[1] + "-" + week[2] + ": " + said);
            }
        }
    }
}
