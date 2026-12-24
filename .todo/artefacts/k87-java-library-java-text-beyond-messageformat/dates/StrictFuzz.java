import java.util.*;

// Fields set in a calendar that is not lenient, by a generator of its own: the instant or
// the refusal's words, a line each, for a JDK and the library to print alike.
public class StrictFuzz {
    static long seed = 20261225L;

    static int next(int bound) {
        seed = seed * 6364136223846793005L + 1442695040888963407L;
        return (int) Long.remainderUnsigned(seed >>> 33, bound);
    }

    public static void main(String[] args) {
        int[] fields = { Calendar.YEAR, Calendar.MONTH, Calendar.DAY_OF_MONTH, Calendar.DAY_OF_YEAR, Calendar.DAY_OF_WEEK, Calendar.WEEK_OF_YEAR,
                Calendar.WEEK_OF_MONTH, Calendar.DAY_OF_WEEK_IN_MONTH, Calendar.AM_PM, Calendar.HOUR, Calendar.HOUR_OF_DAY, Calendar.MINUTE, Calendar.SECOND,
                Calendar.MILLISECOND, Calendar.ERA };
        int[] least = { 1990, 0, 1, 1, 1, 1, 0, 1, 0, 0, 0, 0, 0, 0, 1 };
        int[] span = { 40, 12, 31, 366, 7, 53, 6, 5, 2, 12, 24, 60, 60, 1000, 1 };
        TimeZone[] zones = { TimeZone.getTimeZone("UTC"), TimeZone.getTimeZone("America/Los_Angeles"), TimeZone.getTimeZone("GMT+05:30") };
        int refused = 0;
        for (int round = 0; round < 6000; round++) {
            GregorianCalendar c = new GregorianCalendar(zones[next(3)], next(2) == 0 ? Locale.US : Locale.UK);
            boolean from = next(4) == 0;
            if (from) {
                c.setTimeInMillis(946684800000L + next(1000000) * 86400L);
            }
            else {
                c.clear();
            }
            c.setLenient(false);
            StringBuilder line = new StringBuilder(round + (from ? " from" : " clear") + " " + c.getTimeZone().getID() + " " + c.getFirstDayOfWeek());
            int count = 1 + next(5);
            for (int i = 0; i < count; i++) {
                int at = next(fields.length);
                // mostly a value of the field's, now and then one just outside
                int value = least[at] + next(span[at]) + (next(9) == 0 ? (next(2) == 0 ? span[at] : -1 - next(2)) : 0);
                c.set(fields[at], value);
                line.append(' ').append(fields[at]).append('=').append(value);
            }
            String ended;
            try {
                ended = String.valueOf(c.getTimeInMillis());
            }
            catch (IllegalArgumentException e) {
                ended = "refused " + e.getMessage();
                refused++;
            }
            System.out.println(line + " -> " + ended);
        }
        System.out.println("refused " + refused);
    }
}
