import java.time.*;
import java.time.format.*;
import java.time.temporal.*;
import java.util.*;

public class Order {
    public static void main(String[] args) {
        DateTimeFormatter f = new DateTimeFormatterBuilder().appendInstant().appendLiteral(' ').appendValue(ChronoField.SECOND_OF_DAY)
            .appendPattern(" xxx").toFormatter().withZone(ZoneId.of("Europe/Paris"));
        try { System.out.println(f.parse("2026-03-07T10:15:30Z 40531 +02:00")); } catch (RuntimeException e) { System.out.println(e.getMessage()); }
        DateTimeFormatter g = new DateTimeFormatterBuilder().appendPattern("xxx ").appendValue(ChronoField.SECOND_OF_DAY).appendLiteral(' ').appendInstant()
            .toFormatter().withZone(ZoneId.of("Europe/Paris"));
        try { System.out.println(g.parse("+02:00 40531 2026-03-07T10:15:30Z")); } catch (RuntimeException e) { System.out.println(e.getMessage()); }
    }
}
