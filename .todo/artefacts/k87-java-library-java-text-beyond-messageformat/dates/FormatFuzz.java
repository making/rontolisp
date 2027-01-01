import java.text.*;
import java.util.*;

// Patterns made by a generator of its own, an instant written by each and the text read
// back, leniently and not, whole and cut or changed: a line each, for a JDK and the library
// to print alike. No region is named, and no text holds an E after a
// digit (a JDK's number format reads an exponent).
public class FormatFuzz {
    static long seed = 20261225L;

    static int next(int bound) {
        seed = seed * 6364136223846793005L + 1442695040888963407L;
        return (int) Long.remainderUnsigned(seed >>> 33, bound);
    }

    static final String[] PARTS = { "G", "y", "yy", "yyyy", "yyyyy", "Y", "YY", "YYYY", "Y", "YYYY", "M", "MM", "MMM", "MMMM", "L", "LLL", "LLLL", "w", "ww", "W", "D", "DDD", "d", "dd", "F",
            "E", "EEEE", "u", "a", "H", "HH", "k", "kk", "K", "KK", "h", "hh", "m", "mm", "s", "ss", "S", "SSS", "z", "zzzz", "Z", "X", "XX", "XXX" };

    static final String[] BETWEEN = { " ", "-", "/", ":", ".", ", ", "'T'", "' at '", "", "", "  ", "''" };

    static String read(SimpleDateFormat f, String text, boolean lenient) {
        f.setLenient(lenient);
        ParsePosition pos = new ParsePosition(0);
        String zone = f.getTimeZone().getID();
        try {
            Date date = f.parse(text, pos);
            String now = f.getTimeZone().getID();
            f.setTimeZone(TimeZone.getTimeZone(zone));
            return (date == null ? "null" : String.valueOf(date.getTime())) + "@" + pos.getIndex() + "/" + pos.getErrorIndex()
                    + (now.equals(zone) || now.endsWith("UTC") && zone.endsWith("UTC") ? "" : ">" + now);
        }
        catch (RuntimeException e) {
            f.setTimeZone(TimeZone.getTimeZone(zone));
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        Locale[] locales = { Locale.US, Locale.UK, Locale.ROOT, Locale.CANADA, Locale.ENGLISH };
        String[] zones = { "UTC", "GMT", "GMT+05:30", "GMT-08:00", "Etc/GMT+5" };
        for (int round = 0; round < 8000; round++) {
            seed = 20270102L + round * 1000003L;
            next(2);
            StringBuilder pattern = new StringBuilder();
            int count = 1 + next(6);
            for (int i = 0; i < count; i++) {
                if (i > 0) {
                    pattern.append(BETWEEN[next(BETWEEN.length)]);
                }
                pattern.append(PARTS[next(PARTS.length)]);
            }
            Locale locale = locales[next(locales.length)];
            String zone = zones[next(zones.length)];
            // an instant of the years 1900 to 2100, now and then of the first centuries or before them
            long instant = next(12) == 0 ? -62135769600000L + (next(4000) - 1000) * 86400000L * 30 + next(86400000)
                    : -2208988800000L + next(73050) * 86400000L + next(86400000);
            String line;
            try {
                SimpleDateFormat f = new SimpleDateFormat(pattern.toString(), locale);
                f.setTimeZone(TimeZone.getTimeZone(zone));
                f.set2DigitYearStart(new Date(-631152000000L + next(3000) * 86400000L));
                String text = f.format(new Date(instant));
                String changed = text;
                int how = next(6);
                if (how == 0 && text.length() > 1) {
                    changed = text.substring(0, next(text.length()));
                }
                else if (how == 1 && text.length() > 0) {
                    int at = next(text.length());
                    char c = "0 9-:x/.,7+a1".charAt(next(13));
                    changed = text.substring(0, at) + c + text.substring(at + 1);
                }
                else if (how == 2) {
                    changed = text.toLowerCase(Locale.ROOT);
                }
                else if (how == 3 && text.length() > 0) {
                    int at = next(text.length());
                    changed = text.substring(0, at) + " " + text.substring(at);
                }
                if (changed.matches("(?s).*[0-9][Ee].*")) {
                    changed = text;
                }
                line = "[" + text + "] " + read(f, text, true) + " " + read(f, text, false) + " [" + changed + "] " + read(f, changed, true) + " "
                        + read(f, changed, false);
            }
            catch (RuntimeException e) {
                line = e.getClass().getSimpleName() + ": " + e.getMessage();
            }
            System.out.println(round + " " + (locale == Locale.ROOT ? "root" : locale) + " " + zone + " [" + pattern + "] " + line);
        }
    }
}
