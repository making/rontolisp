import java.text.*;
import java.util.*;

// What a SimpleDateFormat writes for each pattern letter and count, in the five locales the
// library has and a few zones; which letters and counts a pattern refuses, and its quotes.
public class Letters {
    static final Locale[] LOCALES = {Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA};

    static final String[] ZONES = {"UTC", "GMT", "GMT+05:30", "GMT-08:00", "America/Los_Angeles", "Asia/Tokyo"};

    static long at(String zone, int era, int y, int mo, int d, int h, int mi, int s, int ms) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zone), Locale.US);
        c.clear();
        c.set(Calendar.ERA, era);
        c.set(y, mo - 1, d, h, mi, s);
        c.set(Calendar.MILLISECOND, ms);
        return c.getTimeInMillis();
    }

    static String attempt(String pattern, Locale locale, String zone, long millis) {
        try {
            SimpleDateFormat f = new SimpleDateFormat(pattern, locale);
            f.setTimeZone(TimeZone.getTimeZone(zone));
            return "[" + f.format(new Date(millis)) + "]";
        } catch (Exception e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    public static void main(String[] args) {
        long[] times = {at("UTC", 1, 2024, 1, 5, 0, 7, 9, 3), at("UTC", 1, 2024, 7, 14, 12, 30, 45, 678),
                at("UTC", 1, 1999, 12, 31, 23, 59, 59, 999), at("UTC", 1, 5, 3, 1, 13, 0, 0, 0),
                at("UTC", 0, 44, 3, 15, 1, 2, 3, 40), at("UTC", 1, 12345, 9, 9, 9, 9, 9, 9),
                at("UTC", 1, 2021, 1, 3, 11, 59, 0, 0), at("UTC", 1, 2020, 12, 28, 21, 0, 0, 0)};
        String letters = "GyYMLwWDdFEuaHkKhmsSzZX";
        // every letter, one to six times, in each locale, at each time, in UTC
        for (int l = 0; l < letters.length(); l++) {
            for (int n = 1; n <= 6; n++) {
                String pattern = String.valueOf(letters.charAt(l)).repeat(n);
                for (Locale locale : LOCALES) {
                    StringBuilder line = new StringBuilder(pattern + " " + (locale == Locale.ROOT ? "root" : locale) + ":");
                    for (long t : times) {
                        line.append(' ').append(attempt(pattern, locale, "UTC", t));
                    }
                    System.out.println(line);
                }
            }
        }
        // the zone letters in each zone, summer and winter
        long winter = at("UTC", 1, 2024, 1, 15, 12, 0, 0, 0);
        long summer = at("UTC", 1, 2024, 7, 15, 12, 0, 0, 0);
        for (String zone : ZONES) {
            for (String pattern : new String[] {"z", "zz", "zzz", "zzzz", "zzzzz", "Z", "ZZ", "ZZZZ", "ZZZZZ", "X", "XX", "XXX"}) {
                for (Locale locale : LOCALES) {
                    System.out.println(zone + " " + pattern + " " + (locale == Locale.ROOT ? "root" : locale) + ": "
                            + attempt(pattern, locale, zone, winter) + " " + attempt(pattern, locale, zone, summer));
                }
            }
        }
        // the letters a pattern refuses, and every other ASCII character alone
        for (char c = ' '; c < 127; c++) {
            String one = String.valueOf(c);
            if (letters.indexOf(c) < 0) {
                System.out.println("alone " + one + ": " + attempt(one, Locale.US, "UTC", times[1]));
            }
        }
        // quotes, texts and what stands between the letters
        for (String pattern : new String[] {"", "''", "'", "'a", "a'", "'a'", "''''", "'''", "yyyy'y'MM", "'o''clock'", "h 'o''clock' a",
                "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ss.SSSZ", "EEE, dd MMM yyyy HH:mm:ss zzz", "EEE, d MMM yyyy HH:mm:ss Z",
                "yyyyy.MMMMM.dd GGG hh:mm aaa", "yyMMddHHmmssZ", "YYYY-'W'ww-u", "K:mm a, z", "hh 'o''clock' a, zzzz",
                "yyyy.MM.dd G 'at' HH:mm:ss z", "EEE, MMM d, ''yy", "h:mm a", "d MMMM", "MMMM", "MMM", "LLLL d", "d LLLL", "MMMM y", "MMMMM",
                "XXXX", "XXXXX", "yyyy\u00e9MM", "yyyy\u3042MM", "1234", "y-M-d H:m:s.S", "yyy", "yyyyyyyyyy", "SSSSSSSSS", "ddddd", "DDDDD",
                "uu", "FF", "ww", "WW", "kk", "KK", "aa", "aaaa", "EEEEE", "GGGG", "GGGGG"}) {
            for (Locale locale : new Locale[] {Locale.ROOT, Locale.US, Locale.UK}) {
                System.out.println("pattern [" + pattern + "] " + (locale == Locale.ROOT ? "root" : locale) + ": "
                        + attempt(pattern, locale, "UTC", times[1]) + " " + attempt(pattern, locale, "UTC", times[4]));
            }
        }
        // a pattern is kept as it was given
        for (String pattern : new String[] {"yyyy-MM-dd", "''", "'a'", "h 'o''clock' a", "yyyy'y'"}) {
            SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
            System.out.println("toPattern [" + pattern + "] = [" + f.toPattern() + "] localized [" + f.toLocalizedPattern() + "]");
        }
        // every month and day of the week, in words and numbers
        for (Locale locale : LOCALES) {
            SimpleDateFormat f = new SimpleDateFormat("M MM MMM MMMM MMMMM L LL LLL LLLL LLLLL E EEEE u a", locale);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            for (int month = 1; month <= 12; month++) {
                System.out.println("month " + (locale == Locale.ROOT ? "root" : locale) + ": "
                        + f.format(new Date(at("UTC", 1, 2024, month, month, month * 2 - 1, 0, 0, 0))));
            }
            SimpleDateFormat alone = new SimpleDateFormat("MMMM", locale);
            SimpleDateFormat shorter = new SimpleDateFormat("MMM", locale);
            alone.setTimeZone(TimeZone.getTimeZone("UTC"));
            shorter.setTimeZone(TimeZone.getTimeZone("UTC"));
            StringBuilder line = new StringBuilder("alone " + (locale == Locale.ROOT ? "root" : locale) + ":");
            for (int month = 1; month <= 12; month++) {
                Date date = new Date(at("UTC", 1, 2024, month, 1, 0, 0, 0, 0));
                line.append(' ').append(alone.format(date)).append('/').append(shorter.format(date));
            }
            System.out.println(line);
        }
    }
}
