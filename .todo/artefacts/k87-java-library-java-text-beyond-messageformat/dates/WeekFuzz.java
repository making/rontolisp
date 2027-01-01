import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

// Week dates at random: named with other fields pending, asked for their weeks, read; a line a case, so that what
// the library refuses by name can be left out of the comparison
public class WeekFuzz {
    static long seed = 20270102;

    static int next(int bound) {
        seed = (seed * 0x5DEECE66DL + 0xBL) & ((1L << 48) - 1);
        return (int) ((seed >>> 17) % bound);
    }

    static String pad(int value, int digits) {
        String text = String.valueOf(value);
        while (text.length() < digits) {
            text = "0" + text;
        }
        return text;
    }

    public static void main(String[] args) {
        int cases = Integer.parseInt(args[0]);
        String[] zones = { "UTC", "America/Los_Angeles", "Asia/Tokyo", "Europe/London", "GMT+05:30" };
        for (int i = 0; i < cases; i++) {
            GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zones[next(zones.length)]), Locale.US);
            c.setFirstDayOfWeek(1 + next(7));
            c.setMinimalDaysInFirstWeek(1 + next(7));
            boolean strict = next(2) == 0;
            int range = next(3);
            long day = range == 0 ? -141427 + next(1200) - 600 : range == 1 ? next(40000) - 20000 : -719164 + next(3000) - 1500;
            c.setTimeInMillis(day * 86400000L + next(86400000));
            if (next(3) == 0) {
                c.clear();
            }
            c.setLenient(!strict);
            int sets = next(4);
            for (int s = 0; s < sets; s++) {
                int field = next(17);
                int value = field == 0 ? next(2) : field == 1 ? next(5) - 2 + (next(3) == 0 ? 2020 : 0) : field == 15 || field == 16 ? (next(27) - 13) * 3600000 : next(60) - (next(2) == 0 ? 15 : 0);
                c.set(field, value);
            }
            int year = range == 0 ? 1580 + next(5) : range == 1 ? 1900 + next(200) : next(7) - 3;
            int week = next(4) == 0 ? next(200) - 100 : 1 + next(53);
            StringBuilder line = new StringBuilder().append(i).append(' ');
            try {
                line.append(c.getWeeksInWeekYear());
            }
            catch (RuntimeException e) {
                line.append(e.getClass().getSimpleName()).append(' ').append(e.getMessage());
            }
            try {
                c.setWeekDate(year, week, 1 + next(7));
                line.append(" | ").append(c.getTimeInMillis());
            }
            catch (RuntimeException e) {
                line.append(" | ").append(e.getClass().getSimpleName()).append(' ').append(e.getMessage());
            }
            String[] patterns = { "YYYY-'W'ww-u", "YYYYwwu", "YYYY ww E", "u YYYY w", "YY ww u", "yyyy YYYY ww", "YYYY yyyy MM ww", "G YYYY ww u", "YYYY ww HH:mm Z", "YYYY DDD", "ww YYYY", "YYYY W u" };
            String pattern = patterns[next(patterns.length)];
            SimpleDateFormat f = new SimpleDateFormat(pattern, next(2) == 0 ? Locale.US : Locale.UK);
            f.setTimeZone(c.getTimeZone());
            f.set2DigitYearStart(new Date(-724000000000L + next(1000000) * 100000L));
            f.setLenient(next(2) == 0);
            year = Math.abs(year);
            String text = pattern.replace("'W'", "W").replace("YYYY", pad(year, 4)).replace("YY", pad(year % 100, 2)).replace("ww", pad(Math.abs(week), 2)).replace("yyyy", pad(1900 + next(200), 4))
                .replace("DDD", pad(1 + next(366), 3)).replace("HH:mm", pad(next(26), 2) + ":" + pad(next(60), 2)).replace("Z", next(2) == 0 ? "+0900" : "-0330").replace("MM", pad(1 + next(12), 2))
                .replace("u", String.valueOf(next(9))).replace("G", next(2) == 0 ? "AD" : "BC").replace("E", new String[] { "Sun", "Mon", "Wed", "Sat" }[next(4)]);
            text = text.endsWith("w") || text.indexOf(" w") >= 0 ? text.replace("w", String.valueOf(Math.abs(week))) : text;
            if (text.indexOf("W ") >= 0) {
                text = text.replace("W ", next(7) + " ");
            }
            ParsePosition pos = new ParsePosition(0);
            try {
                Date read = f.parse(text, pos);
                line.append(" | ").append(read == null ? "null" : read.getTime()).append('@').append(pos.getIndex()).append('/').append(pos.getErrorIndex());
                if (read != null) {
                    line.append(' ').append(f.format(read));
                }
            }
            catch (RuntimeException e) {
                line.append(" | ").append(e.getClass().getSimpleName()).append(' ').append(e.getMessage());
            }
            System.out.println(line.append(" [").append(pattern).append('|').append(text).append(']'));
        }
    }
}
