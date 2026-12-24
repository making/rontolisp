import java.sql.Timestamp;
import java.time.*;
import java.util.*;

public class Tz2 {

    static void show(String title) {
        TimeZone zone = TimeZone.getDefault();
        System.out.println("== " + title + ": " + zone.getID() + " " + zone.getRawOffset() + " " + zone.useDaylightTime());
        line("system", () -> ZoneId.systemDefault() + " " + zone.toZoneId());
        line("date", () -> { String s = new Date(1600000000000L).toString(); return s.substring(0, 19) + s.substring(s.length() - 5); });
        line("format", () -> String.format("%tF %<tT %<tz", 1600000000000L));
        line("format date", () -> String.format("%tF %<tT %<tz", new Date(1600000000000L)));
        line("timestamp", () -> new Timestamp(1600000000000L) + " " + Timestamp.valueOf("2020-01-02 03:04:05").getTime() + " " + new Timestamp(1600000000000L).toLocalDateTime());
        line("calendar", () -> cal().getTimeInMillis() + " " + Calendar.getInstance().getTimeZone().getID());
        line("clock", () -> Clock.systemDefaultZone().getZone());
        line("atZone", () -> Instant.ofEpochSecond(1600000000L).atZone(ZoneId.systemDefault()).toLocalDateTime());
        line("now", () -> Math.abs(Duration.between(LocalDateTime.now(), LocalDateTime.now(ZoneId.systemDefault())).toMinutes()) < 2);
    }

    static Calendar cal() { Calendar c = Calendar.getInstance(); c.clear(); c.set(2020, 6, 1, 12, 0); return c; }

    interface Act { Object run() throws Exception; }

    static void line(String name, Act act) {
        String text;
        try {
            text = String.valueOf(act.run());
        }
        catch (Exception e) {
            text = e.toString();
        }
        System.out.println(name + ": " + text);
    }

    public static void main(String[] args) {
        show("start");
        for (String id : new String[] {"UTC", "Asia/Tokyo", "America/New_York", "GMT", "GMT+5:30", "JST", "Nowhere", "Etc/GMT+3", "EST", "Z"}) {
            TimeZone.setDefault(TimeZone.getTimeZone(id));
            show(id);
        }
        SimpleTimeZone own = new SimpleTimeZone(5400000, "Own");
        TimeZone.setDefault(own);
        show("own");
        own.setRawOffset(0);
        show("own changed");
        System.out.println(TimeZone.getDefault() == TimeZone.getDefault());
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneId.of("Europe/Paris")));
        show("paris");
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.ofHours(9)));
        show("offset");
        TimeZone.setDefault(null);
        show("null");
    }
}
