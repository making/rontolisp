import java.time.*;
import java.time.format.*;
import java.time.temporal.*;
import java.util.*;

public class Others {
    static void attempt(String what, DateTimeFormatter f, String text) {
        try {
            System.out.println(what + " '" + text + "': " + f.parse(text));
        } catch (RuntimeException e) {
            System.out.println(what + " '" + text + "': " + e.getMessage());
        }
    }
    // a field of the program's own that puts its value in another field
    record Into(TemporalField into) implements TemporalField {
        public TemporalUnit getBaseUnit() { return ChronoUnit.MINUTES; }
        public TemporalUnit getRangeUnit() { return ChronoUnit.DAYS; }
        public ValueRange range() { return ValueRange.of(0, 100000); }
        public boolean isDateBased() { return false; }
        public boolean isTimeBased() { return false; }
        public boolean isSupportedBy(TemporalAccessor temporal) { return false; }
        public ValueRange rangeRefinedBy(TemporalAccessor temporal) { return range(); }
        public long getFrom(TemporalAccessor temporal) { throw new UnsupportedTemporalTypeException("no"); }
        public <R extends Temporal> R adjustInto(R temporal, long value) { throw new UnsupportedTemporalTypeException("no"); }
        public TemporalAccessor resolve(Map<TemporalField, Long> fields, TemporalAccessor partial, ResolverStyle style) {
            fields.put(into, fields.remove(this));
            return null;
        }
        public String toString() { return "Into" + into; }
    }
    public static void main(String[] args) {
        for (ResolverStyle style : ResolverStyle.values()) {
            for (ChronoField into : new ChronoField[] {ChronoField.CLOCK_HOUR_OF_DAY, ChronoField.MINUTE_OF_DAY, ChronoField.HOUR_OF_DAY, ChronoField.SECOND_OF_DAY, ChronoField.HOUR_OF_AMPM, ChronoField.AMPM_OF_DAY}) {
                DateTimeFormatter f = new DateTimeFormatterBuilder().appendValue(new Into(into)).toFormatter(Locale.US).withResolverStyle(style);
                attempt(style + " into " + into, f, "24");
                DateTimeFormatter g = new DateTimeFormatterBuilder().appendPattern("a ").appendValue(new Into(into)).toFormatter(Locale.US).withResolverStyle(style);
                attempt(style + " a into " + into, g, "PM 1");
            }
        }
    }
}
