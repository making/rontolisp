import java.text.*;
import java.time.*;
import java.time.format.*;
import java.util.*;

// A zone's name as a SimpleDateFormat writes it (z, zzzz) beside what a DateTimeFormatter
// writes of the same instant, for every id TimeZone has, in the five locales: where they
// are the same, the names java.time's formatter has are the names of java.text's.
public class ZoneWords {
    public static void main(String[] args) {
        Locale[] locales = {Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA};
        long[] instants = {1705320000000L, 1721044800000L, -1000000000000L, 0L}; // 2024-01-15, 2024-07-15, 1938, 1970
        String[] ids = TimeZone.getAvailableIDs();
        Arrays.sort(ids);
        int same = 0;
        int differ = 0;
        int fixed = 0;
        for (String id : ids) {
            TimeZone zone = TimeZone.getTimeZone(id);
            ZoneId zoneId;
            try {
                zoneId = ZoneId.of(id, ZoneId.SHORT_IDS);
            } catch (Exception e) {
                System.out.println(id + ": no ZoneId: " + e.getMessage());
                continue;
            }
            boolean isFixed = zoneId.getRules().isFixedOffset();
            StringBuilder fixedLine = new StringBuilder();
            for (Locale locale : locales) {
                for (String pattern : new String[] {"z", "zzzz"}) {
                    SimpleDateFormat f = new SimpleDateFormat(pattern, locale);
                    f.setTimeZone(zone);
                    DateTimeFormatter g = DateTimeFormatter.ofPattern(pattern, locale);
                    for (long instant : instants) {
                        String text = f.format(new Date(instant));
                        String time = g.format(Instant.ofEpochMilli(instant).atZone(zoneId));
                        if (text.equals(time)) {
                            same++;
                        } else {
                            differ++;
                            if (differ <= 400) {
                                System.out.println("differ " + id + " " + pattern + " " + (locale == Locale.ROOT ? "root" : locale) + " " + instant
                                        + ": [" + text + "] [" + time + "]");
                            }
                        }
                        if (isFixed && instant == instants[0]) {
                            fixedLine.append(' ').append(text);
                        }
                    }
                }
            }
            if (isFixed) {
                fixed++;
                System.out.println("fixed " + id + " (" + zone.getRawOffset() + "):" + fixedLine);
            }
        }
        System.out.println("ids " + ids.length + ", fixed " + fixed + ", same " + same + ", differ " + differ);
        // a zone of the program's own and a SimpleTimeZone, by their ids
        for (String id : new String[] {"Foo", "America/Los_Angeles", "UTC", "GMT", "GMT+09:00", "JST", "PST", "Asia/Tokyo"}) {
            for (int raw : new int[] {0, 3600000, -28800000, 34200000, 1000, -1000, 59999, 86400000}) {
                SimpleTimeZone simple = new SimpleTimeZone(raw, id);
                StringBuilder line = new StringBuilder("simple " + id + " " + raw + ":");
                for (Locale locale : new Locale[] {Locale.ROOT, Locale.US}) {
                    for (String pattern : new String[] {"z", "zzzz", "Z", "X", "XX", "XXX"}) {
                        SimpleDateFormat f = new SimpleDateFormat(pattern, locale);
                        f.setTimeZone(simple);
                        line.append(" [").append(f.format(new Date(1721044800000L))).append(']');
                    }
                }
                System.out.println(line);
            }
        }
        // a schedule of daylight saving of the program's own under an id with names and without
        for (String id : new String[] {"Foo", "America/Los_Angeles"}) {
            SimpleTimeZone simple = new SimpleTimeZone(-28800000, id, Calendar.MARCH, 8, -Calendar.SUNDAY, 7200000, Calendar.NOVEMBER, 1,
                    -Calendar.SUNDAY, 7200000, 3600000);
            for (String pattern : new String[] {"z", "zzzz", "Z", "XXX"}) {
                SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
                f.setTimeZone(simple);
                System.out.println("schedule " + id + " " + pattern + ": [" + f.format(new Date(1705320000000L)) + "] ["
                        + f.format(new Date(1721044800000L)) + "]");
            }
        }
    }
}
