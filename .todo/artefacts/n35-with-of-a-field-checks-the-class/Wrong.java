import java.time.*;
import java.time.temporal.*;
public class Wrong {
    public static void main(String[] a) {
        LocalDateTime t = LocalDateTime.of(2026, 3, 7, 12, 0);
        TemporalField f = WeekFields.ISO.weekBasedYear();
        TemporalField g = new TemporalField() {
            public TemporalUnit getBaseUnit() { return ChronoUnit.DAYS; }
            public TemporalUnit getRangeUnit() { return ChronoUnit.FOREVER; }
            public ValueRange range() { return ValueRange.of(0, 9); }
            public boolean isDateBased() { return true; }
            public boolean isTimeBased() { return false; }
            public boolean isSupportedBy(TemporalAccessor x) { return true; }
            public ValueRange rangeRefinedBy(TemporalAccessor x) { return range(); }
            public long getFrom(TemporalAccessor x) { return 0; }
            @SuppressWarnings("unchecked")
            public <R extends Temporal> R adjustInto(R x, long v) { return (R) LocalDate.of(2020, 1, 1); }
        };
        try { System.out.println(t.with(g, 1)); } catch (RuntimeException e) { System.out.println(e); }
        try { System.out.println(t.atZone(ZoneOffset.UTC).with(g, 1)); } catch (RuntimeException e) { System.out.println(e); }
        try { Object o = t.with(g, 1); System.out.println(o.getClass()); } catch (RuntimeException e) { System.out.println(e); }
    }
}
