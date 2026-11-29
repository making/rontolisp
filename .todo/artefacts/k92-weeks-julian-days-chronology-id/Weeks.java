import java.time.*;
import java.time.chrono.*;
import java.time.format.*;
import java.time.temporal.*;
import java.util.*;
import java.util.function.Supplier;

// The weeks of a calendar of the program's own whose years do not fall on ISO's: twelve
// months of 30 days and a thirteenth of 5, or 6 in a year divisible by 3; its year 2026
// starts on ISO's 2026-03-01.
public class Weeks {

    static final class Thirteen extends AbstractChronology {
        static final Thirteen INSTANCE = new Thirteen();
        static final long BASE = LocalDate.of(2026, 3, 1).toEpochDay() - before(2026);
        static long before(long year) { return 365 * year + Math.floorDiv(year + 2, 3); }
        static long start(long year) { return BASE + before(year); }
        public String getId() { return "Thirteen"; }
        public String getCalendarType() { return "thirteen"; }
        public TDate date(int y, int m, int d) {
            if (m < 1 || m > 13) { throw new DateTimeException("Invalid month: " + m); }
            int length = m < 13 ? 30 : isLeapYear(y) ? 6 : 5;
            if (d < 1 || d > length) { throw new DateTimeException("Invalid day: " + y + "-" + m + "-" + d); }
            return new TDate(start(y) + (m - 1) * 30 + d - 1);
        }
        public TDate dateYearDay(int y, int doy) {
            if (doy < 1 || doy > (isLeapYear(y) ? 366 : 365)) { throw new DateTimeException("Invalid day of year: " + y + " " + doy); }
            return new TDate(start(y) + doy - 1);
        }
        public TDate dateEpochDay(long epochDay) { return new TDate(epochDay); }
        public TDate date(TemporalAccessor t) { return new TDate(t.getLong(ChronoField.EPOCH_DAY)); }
        public boolean isLeapYear(long y) { return Math.floorMod(y, 3) == 0; }
        public int prolepticYear(Era era, int yoe) { return era == IsoEra.CE ? yoe : 1 - yoe; }
        public Era eraOf(int v) { return IsoEra.of(v); }
        public List<Era> eras() { return List.of(IsoEra.BCE, IsoEra.CE); }
        public ValueRange range(ChronoField f) {
            switch (f) {
                case DAY_OF_MONTH: return ValueRange.of(1, 5, 30);
                case DAY_OF_YEAR: return ValueRange.of(1, 365, 366);
                case MONTH_OF_YEAR: return ValueRange.of(1, 13);
                case ALIGNED_WEEK_OF_MONTH: return ValueRange.of(1, 1, 5);
                case ALIGNED_WEEK_OF_YEAR: return ValueRange.of(1, 53);
                default: return f.range();
            }
        }
    }

    static final class TDate implements ChronoLocalDate {
        final long epochDay;
        final long year;
        final int dayOfYear;
        TDate(long epochDay) {
            this.epochDay = epochDay;
            long y = Math.floorDiv((epochDay - Thirteen.BASE) * 3, 1096);
            while (Thirteen.start(y + 1) <= epochDay) { y++; }
            while (Thirteen.start(y) > epochDay) { y--; }
            this.year = y;
            this.dayOfYear = (int) (epochDay - Thirteen.start(y)) + 1;
        }
        int month() { return Math.min((dayOfYear - 1) / 30 + 1, 13); }
        int day() { return dayOfYear - (month() - 1) * 30; }
        public Chronology getChronology() { return Thirteen.INSTANCE; }
        public int lengthOfMonth() { return month() < 13 ? 30 : isLeapYear() ? 6 : 5; }
        public int lengthOfYear() { return isLeapYear() ? 366 : 365; }
        public ValueRange range(TemporalField f) {
            if (f == ChronoField.DAY_OF_MONTH) { return ValueRange.of(1, lengthOfMonth()); }
            if (f == ChronoField.DAY_OF_YEAR) { return ValueRange.of(1, lengthOfYear()); }
            if (f == ChronoField.ALIGNED_WEEK_OF_MONTH) { return ValueRange.of(1, (lengthOfMonth() + 6) / 7); }
            if (f == ChronoField.ALIGNED_WEEK_OF_YEAR) { return ValueRange.of(1, (lengthOfYear() + 6) / 7); }
            return ChronoLocalDate.super.range(f);
        }
        public long getLong(TemporalField f) {
            if (!(f instanceof ChronoField)) { return f.getFrom(this); }
            switch ((ChronoField) f) {
                case DAY_OF_WEEK: return Math.floorMod(epochDay + 3, 7) + 1;
                case ALIGNED_DAY_OF_WEEK_IN_MONTH: return (day() - 1) % 7 + 1;
                case ALIGNED_DAY_OF_WEEK_IN_YEAR: return (dayOfYear - 1) % 7 + 1;
                case DAY_OF_MONTH: return day();
                case DAY_OF_YEAR: return dayOfYear;
                case EPOCH_DAY: return epochDay;
                case ALIGNED_WEEK_OF_MONTH: return (day() - 1) / 7 + 1;
                case ALIGNED_WEEK_OF_YEAR: return (dayOfYear - 1) / 7 + 1;
                case MONTH_OF_YEAR: return month();
                case PROLEPTIC_MONTH: return year * 13 + month() - 1;
                case YEAR_OF_ERA: return year >= 1 ? year : 1 - year;
                case YEAR: return year;
                case ERA: return year >= 1 ? 1 : 0;
                default: throw new UnsupportedTemporalTypeException("Unsupported field: " + f);
            }
        }
        public TDate with(TemporalField f, long v) {
            if (!(f instanceof ChronoField)) { return (TDate) ChronoLocalDate.super.with(f, v); }
            Thirteen c = Thirteen.INSTANCE;
            c.range((ChronoField) f).checkValidValue(v, f);
            switch ((ChronoField) f) {
                case DAY_OF_WEEK: return new TDate(epochDay + v - getLong(f));
                case DAY_OF_MONTH: return c.date((int) year, month(), (int) v);
                case DAY_OF_YEAR: return c.dateYearDay((int) year, (int) v);
                case EPOCH_DAY: return new TDate(v);
                case MONTH_OF_YEAR: return clamped(year, (int) v, day());
                case YEAR: return clamped(v, month(), day());
                default: throw new UnsupportedTemporalTypeException("Unsupported field: " + f);
            }
        }
        static TDate clamped(long y, int m, int d) {
            int length = m < 13 ? 30 : Thirteen.INSTANCE.isLeapYear(y) ? 6 : 5;
            return Thirteen.INSTANCE.date((int) y, m, Math.min(d, length));
        }
        public TDate plus(long a, TemporalUnit u) {
            if (!(u instanceof ChronoUnit)) { return (TDate) ChronoLocalDate.super.plus(a, u); }
            switch ((ChronoUnit) u) {
                case DAYS: return new TDate(epochDay + a);
                case WEEKS: return new TDate(epochDay + 7 * a);
                case MONTHS: {
                    long pm = year * 13 + month() - 1 + a;
                    return clamped(Math.floorDiv(pm, 13), (int) Math.floorMod(pm, 13) + 1, day());
                }
                case YEARS: return clamped(year + a, month(), day());
                default: throw new UnsupportedTemporalTypeException("Unsupported unit: " + u);
            }
        }
        public long until(Temporal end, TemporalUnit u) {
            TDate e = Thirteen.INSTANCE.date(end);
            if (u == ChronoUnit.DAYS) { return e.epochDay - epochDay; }
            if (u == ChronoUnit.WEEKS) { return (e.epochDay - epochDay) / 7; }
            throw new UnsupportedTemporalTypeException("Unsupported unit: " + u);
        }
        public ChronoPeriod until(ChronoLocalDate end) { return Thirteen.INSTANCE.period(0, 0, (int) until(end, ChronoUnit.DAYS)); }
        public boolean equals(Object o) { return o instanceof TDate d && d.epochDay == epochDay; }
        public int hashCode() { return Long.hashCode(epochDay); }
        public String toString() { return "Thirteen " + year + "-" + month() + "-" + day(); }
    }

    static String attempt(Supplier<Object> made) {
        try {
            return String.valueOf(made.get());
        }
        catch (DateTimeParseException e) {
            return e.getMessage() + " @" + e.getErrorIndex();
        }
        catch (RuntimeException e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    static final WeekFields[] WEEKS = {WeekFields.ISO, WeekFields.SUNDAY_START, WeekFields.of(DayOfWeek.WEDNESDAY, 3),
        WeekFields.of(DayOfWeek.SATURDAY, 7)};

    public static void main(String[] args) {
        Thirteen t = Thirteen.INSTANCE;
        List<TDate> dates = new ArrayList<>();
        for (int y = 2024; y <= 2029; y++) {
            TDate first = t.dateYearDay(y, 1);
            for (int i = -9; i <= 9; i++) {
                dates.add(new TDate(first.epochDay + i));
            }
            dates.add(t.date(y, 5, 17));
            dates.add(t.date(y, 13, 1));
        }
        for (WeekFields w : WEEKS) {
            TemporalField[] fields = {w.dayOfWeek(), w.weekOfMonth(), w.weekOfYear(), w.weekOfWeekBasedYear(), w.weekBasedYear()};
            System.out.println("== " + w);
            for (TDate d : dates) {
                StringBuilder line = new StringBuilder(d + " " + LocalDate.ofEpochDay(d.epochDay) + " " + DayOfWeek.from(d) + ":");
                for (TemporalField f : fields) {
                    line.append(' ').append(attempt(() -> d.get(f))).append('/').append(attempt(() -> d.range(f)));
                }
                System.out.println(line);
            }
            System.out.println("-- with");
            for (TDate d : dates) {
                StringBuilder line = new StringBuilder(d + ":");
                line.append(" wby-1 ").append(attempt(() -> d.with(w.weekBasedYear(), d.get(w.weekBasedYear()) - 1)));
                line.append(" wby+1 ").append(attempt(() -> d.with(w.weekBasedYear(), d.get(w.weekBasedYear()) + 1)));
                line.append(" wby2028 ").append(attempt(() -> d.with(w.weekBasedYear(), 2028)));
                line.append(" wwby1 ").append(attempt(() -> d.with(w.weekOfWeekBasedYear(), 1)));
                line.append(" wwby53 ").append(attempt(() -> d.with(w.weekOfWeekBasedYear(), 53)));
                line.append(" wwby54 ").append(attempt(() -> d.with(w.weekOfWeekBasedYear(), 54)));
                line.append(" woy0 ").append(attempt(() -> d.with(w.weekOfYear(), 0)));
                line.append(" woy53 ").append(attempt(() -> d.with(w.weekOfYear(), 53)));
                line.append(" wom0 ").append(attempt(() -> d.with(w.weekOfMonth(), 0)));
                line.append(" wom5 ").append(attempt(() -> d.with(w.weekOfMonth(), 5)));
                line.append(" dow1 ").append(attempt(() -> d.with(w.dayOfWeek(), 1)));
                line.append(" dow7 ").append(attempt(() -> d.with(w.dayOfWeek(), 7)));
                System.out.println(line);
            }
        }
        // the calendar's date-times and zoned date-times
        ChronoLocalDateTime<?> ldt = t.date(2026, 13, 3).atTime(LocalTime.NOON);
        ChronoZonedDateTime<?> zdt = ldt.atZone(ZoneOffset.UTC);
        for (WeekFields w : WEEKS) {
            System.out.println(w + " " + attempt(() -> ldt.get(w.weekBasedYear()) + " " + ldt.get(w.weekOfWeekBasedYear())) + " | "
                + attempt(() -> ldt.with(w.weekBasedYear(), 2028)) + " | " + attempt(() -> ldt.with(w.weekOfYear(), 1)) + " | "
                + attempt(() -> zdt.with(w.weekBasedYear(), 2028)) + " | " + attempt(() -> zdt.with(w.weekOfWeekBasedYear(), 2)) + " | "
                + attempt(() -> zdt.range(w.weekOfWeekBasedYear())));
        }
        // a week of ISO's date through a calendar of the program's own, for comparison
        System.out.println(attempt(() -> LocalDate.of(2026, 3, 1).get(WeekFields.ISO.weekBasedYear())));
        System.out.println(attempt(() -> IsoFields.WEEK_BASED_YEAR.isSupportedBy(t.date(2026, 1, 1))));
    }
}
