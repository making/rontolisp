import java.text.*;
import java.util.*;

// GMT and UTC read as names (after a space) in each locale, in a format of every id of
// the two families and of an offset: the zone the format is left in.
public class Edges7 {
    public static void main(String[] args) {
        String[] zones = {"UTC", "UCT", "Universal", "Zulu", "Etc/UTC", "Etc/UCT", "Etc/Universal", "Etc/Zulu", "GMT", "GMT0", "Greenwich", "Etc/GMT",
                "Etc/GMT0", "Etc/GMT+0", "Etc/GMT-0", "Etc/Greenwich", "Etc/GMT+5", "Etc/GMT-14", "GMT+09:00", "GMT-00:30"};
        for (Locale locale : new Locale[] {Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA}) {
            for (String text : new String[] {" GMT", " UTC", " Greenwich Mean Time", " Coordinated Universal Time", "UTC", "Greenwich Mean Time",
                    "Coordinated Universal Time"}) {
                StringBuilder line = new StringBuilder((locale == Locale.ROOT ? "root" : locale) + " [" + text + "]:");
                for (String zone : zones) {
                    SimpleDateFormat f = new SimpleDateFormat("z", locale);
                    f.setTimeZone(TimeZone.getTimeZone(zone));
                    ParsePosition pos = new ParsePosition(0);
                    Date date = f.parse(text, pos);
                    String after = f.getTimeZone().getID();
                    line.append(' ').append(date == null ? "null" : after.equals(zone) ? "own" : after).append(date == null ? "" : "=" + date.getTime());
                }
                System.out.println(line);
            }
        }
    }
}
