import java.time.*;
import java.time.temporal.*;
public class Adj {
    public static void main(String[] a) {
        LocalDateTime t = LocalDateTime.of(2026, 3, 7, 12, 0);
        TemporalAdjuster g = new TemporalAdjuster() {
            @SuppressWarnings("unchecked")
            public Temporal adjustInto(Temporal x) { return LocalDate.of(2020, 1, 1); }
        };
        try { System.out.println(t.with(g)); } catch (RuntimeException e) { System.out.println(e); }
        try { System.out.println(t.atZone(ZoneOffset.UTC).with(g)); } catch (RuntimeException e) { System.out.println(e); }
        try { System.out.println(t.atOffset(ZoneOffset.UTC).with(g)); } catch (RuntimeException e) { System.out.println(e); }
        try { System.out.println(t.toLocalTime().with(g)); } catch (RuntimeException e) { System.out.println(e); }
        try { System.out.println(t.toLocalDate().with(g)); } catch (RuntimeException e) { System.out.println(e); }
        try { System.out.println(Year.of(2000).with(g)); } catch (RuntimeException e) { System.out.println(e); }
        try { System.out.println(YearMonth.of(2000,1).with(g)); } catch (RuntimeException e) { System.out.println(e); }
        try { System.out.println(Instant.EPOCH.with(g)); } catch (RuntimeException e) { System.out.println(e); }
        try { System.out.println(t.toLocalTime().atOffset(ZoneOffset.UTC).with(g)); } catch (RuntimeException e) { System.out.println(e); }
    }
}
