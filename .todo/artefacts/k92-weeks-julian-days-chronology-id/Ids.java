import java.time.*;
import java.time.chrono.*;
import java.time.format.*;
import java.time.temporal.*;
import java.util.*;
import java.util.function.Supplier;

// A calendar's id and name written and read by a formatter (appendChronologyId,
// appendChronologyText), and Chronology's names, in ISO's calendar and one of the program's own.
public class Ids {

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
            return shown(e.getMessage()) + " @" + e.getErrorIndex();
        }
        catch (RuntimeException e) {
            return e.getClass().getName() + ": " + shown(e.getMessage());
        }
    }

    public static void main(String[] args) {
        Thirteen t = Thirteen.INSTANCE;
        List<DateTimeFormatter> formatters = new ArrayList<>();
        List<String> names = new ArrayList<>();
        formatters.add(new DateTimeFormatterBuilder().appendChronologyId().toFormatter());
        names.add("id");
        for (TextStyle style : TextStyle.values()) {
            formatters.add(new DateTimeFormatterBuilder().appendChronologyText(style).toFormatter());
            names.add("text " + style);
        }
        Object[] values = {LocalDate.of(2026, 3, 7), LocalDateTime.of(2026, 3, 7, 10, 0), LocalTime.NOON, YearMonth.of(2026, 3),
            ZonedDateTime.of(2026, 3, 7, 10, 0, 0, 0, ZoneId.of("Europe/Paris")), Instant.EPOCH, t.date(2026, 13, 3),
            t.date(2026, 13, 3).atTime(LocalTime.NOON), DayOfWeek.MONDAY, ZoneOffset.UTC};
        for (int i = 0; i < formatters.size(); i++) {
            DateTimeFormatter f = formatters.get(i);
            System.out.println(names.get(i) + " " + f);
            for (Locale locale : new Locale[] {Locale.US, Locale.UK, Locale.ROOT, Locale.ENGLISH, Locale.CANADA}) {
                StringBuilder line = new StringBuilder("  " + locale + ":");
                for (Object value : values) {
                    line.append(" [").append(attempt(() -> f.withLocale(locale).format((TemporalAccessor) value))).append("]");
                }
                line.append(" with Thirteen [").append(attempt(() -> f.withLocale(locale).withChronology(t).format(LocalDate.of(2026, 3, 7)))).append("]");
                line.append(" with ISO [").append(attempt(() -> f.withLocale(locale).withChronology(IsoChronology.INSTANCE).format(t.date(2026, 1, 1)))).append("]");
                System.out.println(line);
            }
            StringBuilder line = new StringBuilder("  read:");
            for (String text : new String[] {"ISO", "iso", "Thirteen", "ISOx", "ISO ", "IS", "", "Japanese", "ThaiBuddhist", "Minguo",
                "Hijrah-umalqura", "ISO8601", "iso8601", "gregory", "Gregorian", "ISO Calendar", "Gregorian Calendar"}) {
                line.append(" [").append(text).append(" ").append(attempt(() -> f.parseUnresolved(text, new java.text.ParsePosition(0))))
                    .append(" ").append(attempt(() -> f.parse(text))).append(" ").append(attempt(() -> f.parse(text).query(TemporalQueries.chronology()))).append("]");
            }
            System.out.println(line);
            System.out.println("  insensitive: " + attempt(() -> new DateTimeFormatterBuilder().parseCaseInsensitive().append(f).toFormatter().parse("iso").query(TemporalQueries.chronology())));
            System.out.println("  then a date: " + attempt(() -> new DateTimeFormatterBuilder().append(f).appendLiteral(' ').append(DateTimeFormatter.ISO_LOCAL_DATE).toFormatter().parse("ISO 2026-03-07")));
        }
        for (TextStyle style : TextStyle.values()) {
            System.out.println(style + " " + IsoChronology.INSTANCE.getDisplayName(style, Locale.US) + " | " + t.getDisplayName(style, Locale.US)
                + " | " + IsoChronology.INSTANCE.getDisplayName(style, Locale.ROOT) + " | " + attempt(() -> t.getDisplayName(style, null)));
        }
        System.out.println(attempt(() -> new DateTimeFormatterBuilder().appendChronologyText(null)));
        System.out.println(attempt(() -> Chronology.of("Thirteen")) + " " + attempt(() -> Chronology.of("thirteen")) + " " + attempt(() -> Chronology.of("ISO"))
            + " " + attempt(() -> Chronology.of("iso8601")) + " " + attempt(() -> Chronology.of("x")));
        System.out.println(new DateTimeFormatterBuilder().appendChronologyId().appendChronologyText(TextStyle.SHORT).toFormatter());
    }
}
