import java.text.*;
import java.util.*;

// A zone's text after a space: GMT is then a name, of which zone in which locale; the
// styles' refusals when both are none; a text field after a space.
public class Edges6 {
    static StringBuilder log = new StringBuilder();

    static class Noting extends GregorianCalendar {
        Noting(TimeZone zone, Locale locale) {
            super(zone, locale);
        }

        @Override
        public void set(int field, int value) {
            log.append(" set(").append(field).append(',').append(value).append(')');
            super.set(field, value);
        }

        @Override
        public void setTimeZone(TimeZone zone) {
            log.append(" setTimeZone(").append(zone.getID()).append(')');
            super.setTimeZone(zone);
        }
    }

    public static void main(String[] args) {
        for (Locale locale : new Locale[] {Locale.ROOT, Locale.US, Locale.UK}) {
            for (String zone : new String[] {"UTC", "GMT", "GMT+09:00", "Etc/UTC", "Etc/GMT", "Etc/GMT+5", "Greenwich", "Zulu"}) {
                for (String text : new String[] {" GMT", " gmt", " UTC", " GMT+09:00", " GMT-05:00", "GMT", " Coordinated Universal Time", " Greenwich Mean Time",
                        " +0900", " Z", "Etc/UTC", "Zulu", "Greenwich", "Universal", "UCT"}) {
                    for (String letter : new String[] {"z", "Z"}) {
                        SimpleDateFormat f = new SimpleDateFormat(letter, locale);
                        f.setCalendar(new Noting(TimeZone.getTimeZone(zone), locale));
                        log.setLength(0);
                        ParsePosition pos = new ParsePosition(0);
                        Date date = f.parse(text, pos);
                        System.out.println((locale == Locale.ROOT ? "root" : locale) + " " + letter + " in " + zone + " [" + text + "] = "
                                + (date == null ? "null" : date.getTime()) + " @" + pos.getIndex() + "/" + pos.getErrorIndex() + " zone "
                                + f.getTimeZone().getID() + ":" + log);
                    }
                }
            }
        }
        for (int[] styles : new int[][] {{7, 8}, {-1, -1}, {4, -2}}) {
            try {
                DateFormat.getDateTimeInstance(styles[0], styles[1], Locale.US);
            } catch (Exception e) {
                System.out.println("styles " + styles[0] + ", " + styles[1] + ": " + e.getMessage());
            }
            try {
                DateFormat.getDateTimeInstance(styles[0], styles[1], null);
            } catch (Exception e) {
                System.out.println("styles " + styles[0] + ", " + styles[1] + " of no locale: " + e.getClass().getName() + ": " + e.getMessage());
            }
        }
    }
}
