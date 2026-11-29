import java.time.*;
import java.time.chrono.*;
import java.time.format.*;
import java.time.temporal.*;
import java.util.*;
import java.util.function.Supplier;

// Weeks and Julian days read in a calendar of the program's own (Weeks.java's Thirteen).
public class Resolve {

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

    static String shown(Object value) {
        String text = String.valueOf(value);
        StringBuilder sorted = new StringBuilder();
        int at = 0;
        while (true) {
            int open = text.indexOf('{', at);
            int close = open < 0 ? -1 : text.indexOf('}', open + 1);
            if (close < 0) {
                return sorted.append(text.substring(at)).toString();
            }
            String[] fields = text.substring(open + 1, close).split(", ");
            Arrays.sort(fields);
            sorted.append(text, at, open + 1).append(String.join(", ", fields)).append('}');
            at = close + 1;
        }
    }

    static String attempt(Supplier<Object> made) {
        try {
            return shown(made.get());
        }
        catch (DateTimeParseException e) {
            return shown(e.getMessage()) + " @" + e.getErrorIndex() + (e.getCause() == null ? "" : " cause " + e.getCause().getClass().getSimpleName());
        }
        catch (RuntimeException e) {
            return e.getClass().getSimpleName() + ": " + shown(e.getMessage());
        }
    }

    static void read(String what, DateTimeFormatter f, String... texts) {
        for (ResolverStyle style : ResolverStyle.values()) {
            DateTimeFormatter g = f.withResolverStyle(style);
            StringBuilder line = new StringBuilder(what + " " + style + ":");
            for (String text : texts) {
                line.append(" [").append(text).append(" ").append(attempt(() -> g.parse(text))).append("]");
            }
            System.out.println(line);
        }
    }

    static final WeekFields[] WEEKS = {WeekFields.ISO, WeekFields.SUNDAY_START, WeekFields.of(DayOfWeek.WEDNESDAY, 3)};

    public static void main(String[] args) {
        Thirteen t = Thirteen.INSTANCE;
        for (WeekFields w : WEEKS) {
            System.out.println("== " + w);
            DateTimeFormatter based = new DateTimeFormatterBuilder().appendValue(w.weekBasedYear()).appendLiteral('/')
                .appendValue(w.weekOfWeekBasedYear()).appendLiteral('/').appendValue(w.dayOfWeek()).toFormatter().withChronology(t);
            read("based", based, "2026/1/1", "2026/52/7", "2026/53/1", "2026/53/7", "2027/53/1", "2026/54/1", "2026/0/1",
                "2026/1/8", "2026/1/0", "2026/60/3", "2024/1/1", "2025/1/1", "2028/1/1", "2029/53/4", "-999999999/1/1");
            DateTimeFormatter years = new DateTimeFormatterBuilder().appendValue(ChronoField.YEAR).appendLiteral('/')
                .appendValue(w.weekOfYear()).appendLiteral('/').appendValue(w.dayOfWeek()).toFormatter().withChronology(t);
            read("year", years, "2026/1/1", "2026/0/1", "2026/0/7", "2026/53/1", "2026/53/7", "2026/54/1", "2026/60/1",
                "2027/1/1", "2027/53/7", "2028/0/2", "2026/1/9");
            DateTimeFormatter months = new DateTimeFormatterBuilder().appendValue(ChronoField.YEAR).appendLiteral('/')
                .appendValue(ChronoField.MONTH_OF_YEAR).appendLiteral('/').appendValue(w.weekOfMonth()).appendLiteral('/')
                .appendValue(w.dayOfWeek()).toFormatter().withChronology(t);
            read("month", months, "2026/1/1/1", "2026/1/0/1", "2026/1/5/7", "2026/1/6/1", "2026/12/5/7", "2026/13/0/1",
                "2026/13/1/7", "2026/13/2/1", "2027/13/1/1", "2026/14/1/1", "2026/0/1/1", "2026/13/7/1");
            // the date the week fields make beside the calendar's year, month and day
            DateTimeFormatter both = new DateTimeFormatterBuilder().appendValue(ChronoField.YEAR).appendLiteral('-')
                .appendValue(ChronoField.MONTH_OF_YEAR).appendLiteral('-').appendValue(ChronoField.DAY_OF_MONTH).appendLiteral(' ')
                .appendValue(w.weekBasedYear()).appendLiteral('/').appendValue(w.weekOfWeekBasedYear()).appendLiteral('/')
                .appendValue(w.dayOfWeek()).toFormatter().withChronology(t);
            read("both", both, "2026-1-1 2026/1/4", "2026-1-1 2026/1/5", "2026-13-3 2027/1/1");
            // written: a date of the calendar by the same formatters
            TDate d = t.date(2026, 13, 3);
            System.out.println(attempt(() -> based.format(d)) + " " + attempt(() -> years.format(d)) + " "
                + attempt(() -> months.format(d)) + " " + attempt(() -> both.format(d)));
        }
        // the localized letters of a pattern, in the calendar
        for (Locale locale : new Locale[] {Locale.US, Locale.UK}) {
            DateTimeFormatter letters = DateTimeFormatter.ofPattern("YYYY-ww-e", locale).withChronology(t);
            read("letters " + locale, letters, "2026-01-1", "2026-52-7", "2027-01-3");
            System.out.println(attempt(() -> letters.format(t.date(2026, 1, 1))) + " " + attempt(() -> letters.format(t.date(2026, 13, 4)))
                + " " + attempt(() -> letters.parse("2026-01-1", t::date)) + " " + attempt(() -> letters.withChronology(null).parse("2026-01-1", LocalDate::from)));
            DateTimeFormatter month = DateTimeFormatter.ofPattern("yyyy-MM-W-e", locale).withChronology(t);
            read("letters month " + locale, month, "2026-13-1-1", "2026-01-0-7", "2026-13-2-1");
        }
        // the Julian days
        for (TemporalField f : new TemporalField[] {JulianFields.JULIAN_DAY, JulianFields.MODIFIED_JULIAN_DAY, JulianFields.RATA_DIE}) {
            TDate d = t.date(2026, 13, 3);
            long v = d.getLong(f);
            System.out.println(f + " " + v + " " + attempt(() -> d.with(f, v + 10)) + " " + attempt(() -> d.range(f))
                + " " + attempt(() -> d.atTime(LocalTime.NOON).with(f, v + 1)));
            DateTimeFormatter j = new DateTimeFormatterBuilder().appendValue(f).toFormatter().withChronology(t);
            read("julian " + f, j, String.valueOf(v), "0", "99999999999999");
            System.out.println(attempt(() -> j.format(d)));
            DateTimeFormatter jy = new DateTimeFormatterBuilder().appendValue(f).appendLiteral(' ').appendValue(ChronoField.YEAR)
                .toFormatter().withChronology(t);
            read("julian+year " + f, jy, v + " 2026", v + " 2027");
            DateTimeFormatter iso = new DateTimeFormatterBuilder().appendValue(f).toFormatter();
            read("julian iso " + f, iso, String.valueOf(v));
        }
    }
}
