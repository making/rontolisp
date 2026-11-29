import java.time.*;
import java.time.chrono.*;
import java.time.format.*;
import java.time.temporal.*;
import java.util.*;
import java.util.function.Supplier;

// The weeks of a calendar of the program's own whose dates leave range to the interface
// (java-spec's Shifted: ISO's years a hundred later): which length of a year a JDK takes.
public class ShiftedWeeks {

    // a calendar of the program's own whose years are ISO's a hundred later, with dates of its own
    static final class Shifted extends AbstractChronology {
        static final Shifted INSTANCE = new Shifted();
        public String getId() { return "Shifted"; }
        public String getCalendarType() { return "shifted"; }
        public ShiftedDate date(int prolepticYear, int month, int dayOfMonth) { return new ShiftedDate(LocalDate.of(prolepticYear - 100, month, dayOfMonth)); }
        public ShiftedDate dateYearDay(int prolepticYear, int dayOfYear) { return new ShiftedDate(LocalDate.ofYearDay(prolepticYear - 100, dayOfYear)); }
        public ShiftedDate dateEpochDay(long epochDay) { return new ShiftedDate(LocalDate.ofEpochDay(epochDay)); }
        public ShiftedDate date(TemporalAccessor temporal) { return new ShiftedDate(LocalDate.ofEpochDay(temporal.getLong(ChronoField.EPOCH_DAY))); }
        public boolean isLeapYear(long prolepticYear) { return Year.isLeap(prolepticYear - 100); }
        public int prolepticYear(Era era, int yearOfEra) { return era == IsoEra.CE ? yearOfEra : 1 - yearOfEra; }
        public Era eraOf(int eraValue) { return IsoEra.of(eraValue); }
        public List<Era> eras() { return List.of(IsoEra.BCE, IsoEra.CE); }
        public ValueRange range(ChronoField field) { return field.range(); }
    }

    static final class ShiftedDate implements ChronoLocalDate {
        final LocalDate iso;
        ShiftedDate(LocalDate iso) { this.iso = iso; }
        public Chronology getChronology() { return Shifted.INSTANCE; }
        public int lengthOfMonth() { return iso.lengthOfMonth(); }
        public long getLong(TemporalField field) {
            long year = iso.getYear() + 100L;
            if (field == ChronoField.YEAR || field == ChronoField.YEAR_OF_ERA) { return field == ChronoField.YEAR || year >= 1 ? year : 1 - year; }
            if (field == ChronoField.ERA) { return year >= 1 ? 1 : 0; }
            if (field == ChronoField.PROLEPTIC_MONTH) { return year * 12 + iso.getMonthValue() - 1; }
            return field instanceof ChronoField ? iso.getLong(field) : field.getFrom(this);
        }
        public ShiftedDate with(TemporalField field, long value) {
            if (field == ChronoField.YEAR) { return new ShiftedDate(iso.withYear((int) value - 100)); }
            return field instanceof ChronoField ? new ShiftedDate(iso.with(field, value)) : (ShiftedDate) ChronoLocalDate.super.with(field, value);
        }
        public ShiftedDate plus(long amount, TemporalUnit unit) {
            return unit instanceof ChronoUnit ? new ShiftedDate(iso.plus(amount, unit)) : (ShiftedDate) ChronoLocalDate.super.plus(amount, unit);
        }
        public long until(Temporal end, TemporalUnit unit) { return iso.until(Shifted.INSTANCE.date(end).iso, unit); }
        public ChronoPeriod until(ChronoLocalDate end) {
            Period period = iso.until(Shifted.INSTANCE.date(end).iso);
            return Shifted.INSTANCE.period(period.getYears(), period.getMonths(), period.getDays());
        }
        public boolean equals(Object other) { return other instanceof ShiftedDate date && date.iso.equals(iso); }
        public int hashCode() { return iso.hashCode() ^ 7; }
        public String toString() { return "Shifted " + getLong(ChronoField.YEAR) + "-" + iso.getMonthValue() + "-" + iso.getDayOfMonth(); }
    }

    static String attempt(Supplier<Object> made) {
        try {
            return String.valueOf(made.get());
        }
        catch (RuntimeException e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    public static void main(String[] args) {
        Shifted t = Shifted.INSTANCE;
        for (WeekFields w : new WeekFields[] {WeekFields.ISO, WeekFields.SUNDAY_START, WeekFields.of(DayOfWeek.WEDNESDAY, 3)}) {
            System.out.println("== " + w);
            for (int y = 2098; y <= 2106; y++) {
                for (ShiftedDate d : new ShiftedDate[] {t.date(y, 1, 1), t.date(y, 1, 5), t.date(y, 1, 9), t.date(y, 12, 24), t.date(y, 12, 28), t.date(y, 12, 31)}) {
                    System.out.println(d + " " + DayOfWeek.from(d) + ": " + attempt(() -> d.get(w.weekBasedYear()) + "/" + d.get(w.weekOfWeekBasedYear()) + " "
                        + d.range(w.weekOfWeekBasedYear()) + " " + d.get(w.weekOfYear()) + " " + d.range(w.weekOfYear()) + " " + d.get(w.weekOfMonth()) + " "
                        + d.range(w.weekOfMonth())) + " | " + attempt(() -> d.with(w.weekBasedYear(), 2102)) + " " + attempt(() -> d.with(w.weekOfWeekBasedYear(), 53))
                        + " " + attempt(() -> d.with(w.weekOfYear(), 0)));
                }
            }
        }
    }
}
