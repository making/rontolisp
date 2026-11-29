import java.time.*;
import java.time.format.*;
import java.time.temporal.*;
import java.util.*;

public class Period3 {
    static void attempt(String what, DateTimeFormatter f, String text) {
        try {
            System.out.println(what + " '" + text + "': " + f.parse(text));
        } catch (RuntimeException e) {
            System.out.println(what + " '" + text + "': " + e.getMessage());
        }
    }
    // a field of the program's own that resolves to the time of day its value names in minutes
    enum Minutes implements TemporalField {
        INSTANCE;
        public TemporalUnit getBaseUnit() { return ChronoUnit.MINUTES; }
        public TemporalUnit getRangeUnit() { return ChronoUnit.DAYS; }
        public ValueRange range() { return ValueRange.of(0, 1439); }
        public boolean isDateBased() { return false; }
        public boolean isTimeBased() { return false; }
        public boolean isSupportedBy(TemporalAccessor temporal) { return false; }
        public ValueRange rangeRefinedBy(TemporalAccessor temporal) { return range(); }
        public long getFrom(TemporalAccessor temporal) { throw new UnsupportedTemporalTypeException("no"); }
        public <R extends Temporal> R adjustInto(R temporal, long value) { throw new UnsupportedTemporalTypeException("no"); }
        public TemporalAccessor resolve(Map<TemporalField, Long> fields, TemporalAccessor partial, ResolverStyle style) {
            long minutes = fields.remove(this);
            return LocalTime.of((int) (minutes / 60), (int) (minutes % 60));
        }
        public String toString() { return "Minutes"; }
    }
    public static void main(String[] args) {
        for (ResolverStyle style : ResolverStyle.values()) {
            DateTimeFormatter f = new DateTimeFormatterBuilder().appendPattern("B ").appendValue(Minutes.INSTANCE).toFormatter(Locale.US).withResolverStyle(style);
            attempt(style + " B own", f, "in the evening 675");
            DateTimeFormatter g = new DateTimeFormatterBuilder().appendPattern("B H ").appendValue(Minutes.INSTANCE).toFormatter(Locale.US).withResolverStyle(style);
            attempt(style + " B H own", g, "in the evening 11 675");
            DateTimeFormatter h = new DateTimeFormatterBuilder().appendPattern("h B ").appendValue(Minutes.INSTANCE).toFormatter(Locale.US).withResolverStyle(style);
            attempt(style + " h B own", h, "11 in the evening 675");
            DateTimeFormatter a = new DateTimeFormatterBuilder().appendPattern("a ").appendValue(Minutes.INSTANCE).toFormatter(Locale.US).withResolverStyle(style);
            attempt(style + " a own", a, "PM 675");
            attempt(style + " h B own", h, "8 in the evening 675");
            DateTimeFormatter ampmWeeks = new DateTimeFormatterBuilder().appendValue(ChronoField.AMPM_OF_DAY).appendPattern(" YYYY ww e").toFormatter(Locale.US).withResolverStyle(style);
            attempt(style + " AMPM weeks", ampmWeeks, "5 2026 99 1");
            DateTimeFormatter hourWeeks = new DateTimeFormatterBuilder().appendValue(ChronoField.HOUR_OF_AMPM).appendPattern(" YYYY ww e").toFormatter(Locale.US).withResolverStyle(style);
            attempt(style + " HourOfAmPm weeks", hourWeeks, "13 2026 99 1");
            DateTimeFormatter minuteWeeks = new DateTimeFormatterBuilder().appendValue(ChronoField.MINUTE_OF_HOUR).appendPattern(" YYYY ww e").toFormatter(Locale.US).withResolverStyle(style);
            attempt(style + " MinuteOfHour weeks", minuteWeeks, "75 2026 99 1");
            DateTimeFormatter hb = new DateTimeFormatterBuilder().appendPattern("B ").appendValue(ChronoField.HOUR_OF_DAY).appendPattern(" YYYY ww e").toFormatter(Locale.US).withResolverStyle(style);
            attempt(style + " B H weeks", hb, "in the evening 11 2026 99 1");
            DateTimeFormatter k = DateTimeFormatter.ofPattern("K B", Locale.US).withResolverStyle(style);
            attempt(style + " K B", k, "13 in the evening");
            attempt(style + " K B", k, "0 at night");
            attempt(style + " K B", k, "-1 at night");
        }
    }
}
