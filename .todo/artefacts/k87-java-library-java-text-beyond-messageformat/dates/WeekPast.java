import java.util.*;

// A week date past the long in a calendar that is not lenient.
public class WeekPast {
    public static void main(String[] args) {
        for (int[] pair : new int[][] {{1, 1}, {2, 4}}) {
            for (int[] week : new int[][] {{292278994, 33, 1}, {292278994, 33, 7}, {292278994, 34, 1}, {292278994, 35, 1}, {292278994, 50, 1}, {292278994, 52, 7}, {292278994, 53, 1}, {292278995, 1, 1},
                    {292278995, 1, 7}, {292278995, 30, 1}, {292278996, 1, 1}, {300000000, 1, 1}, {1000000000, 1, 1}, {2147483647, 1, 1}, {2147483647, 52, 7}, {584556990, 20, 3}}) {
                GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
                c.setFirstDayOfWeek(pair[0]);
                c.setMinimalDaysInFirstWeek(pair[1]);
                c.setTimeInMillis(1714567890123L);
                c.setLenient(false);
                String said;
                try {
                    c.setWeekDate(week[0], week[1], week[2]);
                    said = "" + c.getTimeInMillis();
                } catch (RuntimeException e) {
                    said = e.toString();
                }
                System.out.println(Arrays.toString(pair) + " " + Arrays.toString(week) + ": " + said);
            }
        }
    }
}
