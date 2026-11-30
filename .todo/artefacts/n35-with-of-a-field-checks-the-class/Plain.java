import java.time.*;
import java.time.temporal.*;
public class Plain {
    public static void main(String[] a) {
        LocalDateTime t = LocalDateTime.of(2026, 3, 7, 12, 0);
        System.out.println(t.with(ChronoField.YEAR, 2000));
        System.out.println(t.atZone(ZoneOffset.UTC).with(ChronoField.HOUR_OF_DAY, 3));
        System.out.println(t.atOffset(ZoneOffset.UTC).with(ChronoField.HOUR_OF_DAY, 3));
        System.out.println(t.toLocalDate().with(ChronoField.YEAR, 2000));
        System.out.println(t.toLocalTime().with(ChronoField.HOUR_OF_DAY, 3));
        System.out.println(Year.of(2000).with(ChronoField.YEAR, 2001));
        System.out.println(YearMonth.of(2000, 1).with(ChronoField.YEAR, 2001));
        System.out.println(Instant.EPOCH.with(ChronoField.NANO_OF_SECOND, 5));
        System.out.println(t.toLocalTime().atOffset(ZoneOffset.UTC).with(ChronoField.HOUR_OF_DAY, 3));
        System.out.println(t.with(TemporalAdjusters.firstDayOfMonth()));
        System.out.println(t.toLocalDate().with(TemporalAdjusters.lastDayOfMonth()));
    }
}
