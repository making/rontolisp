import java.time.*;
import java.time.chrono.*;
import java.time.format.*;
import java.time.temporal.*;
import java.util.*;

// How a formatter that writes a zone shows a value with no zone in its refusal, by the
// formatter's calendar (none, ISO's) and the value's: run under a JDK (java ZoneRefusalProbe.java).
// No calendar of the program's own is made here.
public class ZoneRefusalProbe {
    static void attempt(String what, DateTimeFormatter formatter, TemporalAccessor value) {
        try {
            System.out.println(what + ": " + formatter.format(value));
        }
        catch (RuntimeException e) {
            System.out.println(what + ": " + e.getMessage());
        }
    }

    // a value of no calendar: it answers no question of one
    static final class Bare implements TemporalAccessor {
        public boolean isSupported(TemporalField field) { return false; }
        public long getLong(TemporalField field) { throw new UnsupportedTemporalTypeException("Unsupported field: " + field); }
        public String toString() { return "Bare"; }
    }

    // a value whose calendar is ISO's and that has no field of a date
    static final class IsoBare implements TemporalAccessor {
        public boolean isSupported(TemporalField field) { return false; }
        public long getLong(TemporalField field) { throw new UnsupportedTemporalTypeException("Unsupported field: " + field); }
        @SuppressWarnings("unchecked")
        public <R> R query(TemporalQuery<R> query) {
            return query == TemporalQueries.chronology() ? (R) IsoChronology.INSTANCE : TemporalAccessor.super.query(query);
        }
        public String toString() { return "IsoBare"; }
    }

    public static void main(String[] args) {
        TemporalAccessor[] values = {YearMonth.of(2026, 3), Year.of(2026), MonthDay.of(3, 7), LocalDate.of(2026, 3, 7),
            LocalTime.of(10, 15), LocalDateTime.of(2026, 3, 7, 10, 15), OffsetTime.of(10, 15, 0, 0, ZoneOffset.ofHours(1)),
            DayOfWeek.SATURDAY, Month.MARCH, ZoneOffset.ofHours(1), new Bare(), new IsoBare()};
        for (String pattern : new String[] {"VV", "zzzz", "z"}) {
            DateTimeFormatter plain = DateTimeFormatter.ofPattern(pattern, Locale.US);
            DateTimeFormatter iso = plain.withChronology(IsoChronology.INSTANCE);
            for (TemporalAccessor value : values) {
                attempt(pattern + " " + value.getClass().getSimpleName(), plain, value);
                attempt(pattern + " ISO " + value.getClass().getSimpleName(), iso, value);
            }
        }
        attempt("ISO_ZONED_DATE_TIME LocalDateTime", DateTimeFormatter.ISO_ZONED_DATE_TIME, LocalDateTime.of(2026, 3, 7, 10, 15));
        attempt("ISO_ZONED_DATE_TIME OffsetDateTime", DateTimeFormatter.ISO_ZONED_DATE_TIME.withZone(null),
            OffsetDateTime.of(2026, 3, 7, 10, 15, 0, 0, ZoneOffset.ofHours(1)));
        attempt("RFC_1123 LocalDateTime", DateTimeFormatter.RFC_1123_DATE_TIME, LocalDateTime.of(2026, 3, 7, 10, 15));
        System.out.println(DateTimeFormatter.ISO_ZONED_DATE_TIME.getChronology() + " " + DateTimeFormatter.ofPattern("VV").getChronology());
    }
}
