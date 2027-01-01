import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.List;
import java.util.Locale;
import java.util.SimpleTimeZone;
import java.util.TimeZone;

// The name z and zzzz write of every id TimeZone has, in the five locales, at instants of
// standard and of daylight time from 1850 to 2100: each name that differs from the one
// before, by the time it was written of (s or d: the calendar's DST_OFFSET). A line per id,
// so that one which differs is found; what an id stands for in getDisplayName beside it.
public class ZoneNamed {
    static final Locale[] LOCALES = { Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA };

    static String names(TimeZone zone, long[] instants) {
        StringBuilder line = new StringBuilder();
        for (Locale locale : LOCALES) {
            for (String pattern : new String[] { "z", "zzzz" }) {
                SimpleDateFormat f = new SimpleDateFormat(pattern, locale);
                f.setTimeZone(zone);
                GregorianCalendar c = new GregorianCalendar(zone, locale);
                String standard = null;
                String daylight = null;
                line.append(" |");
                for (long instant : instants) {
                    c.setTimeInMillis(instant);
                    boolean summer = c.get(Calendar.DST_OFFSET) != 0;
                    String name = f.format(new Date(instant));
                    if (!name.equals(summer ? daylight : standard)) {
                        line.append(summer ? " d:" : " s:").append(name);
                        if (summer) {
                            daylight = name;
                        }
                        else {
                            standard = name;
                        }
                    }
                }
            }
        }
        return line.toString();
    }

    public static void main(String[] args) throws Exception {
        long[] instants = new long[120];
        long seed = 42;
        for (int i = 0; i < instants.length; i++) {
            // January and July of every third year from 1900, and a few far ones
            instants[i] = i < 100 ? (i / 2 * 3 - 70) * 31556952000L + (i % 2 == 0 ? 14 : 195) * 86400000L
                    : -3786825600000L + (i - 100) * 397000000000L;
        }
        // the ids a JDK lists, in order: ZoneIds.txt
        List<String> ids = Files.readAllLines(Path.of("ZoneIds.txt"));
        for (String id : ids) {
            System.out.println(id + names(TimeZone.getTimeZone(id), instants));
        }
        System.out.println(ids.size() + " ids");
        for (String id : new String[] { "Foo", "America/Los_Angeles", "JST", "PST", "Asia/Tokyo", "GMT+9", "gmt+09:00", "GMT+09:00:30", "Etc/GMT+5", "utc", "" }) {
            for (int raw : new int[] { 0, -28800000, 34200000, 1000, -1000, 999, 59999, 86400000, -86400001, 360000000 }) {
                SimpleTimeZone simple = new SimpleTimeZone(raw, id);
                System.out.println("simple " + id + " " + raw + ":" + names(simple, new long[] { 0L, 1721044800000L }));
            }
        }
        for (String id : new String[] { "Foo", "America/Los_Angeles", "PST", "UTC", "Asia/Tokyo" }) {
            for (int saving : new int[] { 3600000, 1800000, 1234 }) {
                SimpleTimeZone simple = new SimpleTimeZone(-28800000, id, Calendar.MARCH, 8, -Calendar.SUNDAY, 7200000, Calendar.NOVEMBER, 1,
                        -Calendar.SUNDAY, 7200000, saving);
                System.out.println("schedule " + id + " " + saving + ":" + names(simple, new long[] { 1705320000000L, 1721044800000L }));
            }
        }
    }
}
