import java.time.*;
import java.time.chrono.*;
import java.time.format.*;
import java.time.temporal.*;
import java.util.*;
import java.util.function.Supplier;

// What a formatter reading an instant (appendInstant) beside a date, a time, an offset or a
// zone resolves to, and in which words it refuses: run under a JDK (java InstantProbe.java).
public class InstantProbe {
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

    static void attempt(String what, Supplier<Object> made) {
        try {
            System.out.println(what + ": " + shown(made.get()));
        }
        catch (DateTimeParseException e) {
            System.out.println(what + ": " + shown(e.getMessage()) + " @" + e.getErrorIndex());
        }
        catch (RuntimeException e) {
            System.out.println(what + ": " + shown(e));
        }
    }

    static DateTimeFormatter formatter(String pattern, ZoneId zone, ResolverStyle style, Chronology chronology) {
        DateTimeFormatterBuilder builder = new DateTimeFormatterBuilder().appendInstant();
        if (!pattern.isEmpty()) {
            builder.appendLiteral(' ').appendPattern(pattern);
        }
        DateTimeFormatter formatter = builder.toFormatter(Locale.US).withResolverStyle(style);
        if (chronology != null) {
            formatter = formatter.withChronology(chronology);
        }
        return zone == null ? formatter : formatter.withZone(zone);
    }

    static String answers(TemporalAccessor parsed) {
        String instant;
        try {
            instant = String.valueOf(Instant.from(parsed));
        }
        catch (RuntimeException e) {
            instant = "-";
        }
        return parsed + " | " + parsed.query(TemporalQueries.localDate()) + " " + parsed.query(TemporalQueries.localTime())
            + " " + parsed.query(TemporalQueries.zone()) + " " + parsed.query(TemporalQueries.offset()) + " " + instant;
    }

    static final ZoneId PARIS = ZoneId.of("Europe/Paris");

    static final ResolverStyle[] STYLES = ResolverStyle.values();

    static void row(String instant, String pattern, String text, ZoneId zone) {
        row(instant, pattern, text, zone, null);
    }

    static void row(String instant, String pattern, String text, ZoneId zone, Chronology chronology) {
        String whole = pattern.isEmpty() ? instant : instant + " " + text;
        for (ResolverStyle style : STYLES) {
            DateTimeFormatter formatter = formatter(pattern, zone, style, chronology);
            attempt(style + " [" + pattern + "] '" + whole + "' " + zone + (chronology == null ? "" : " " + chronology),
                () -> answers(formatter.parse(whole)));
        }
    }

    public static void main(String[] args) {
        String at = "2026-03-07T10:15:30Z"; // 2026-03-07T11:15:30+01:00 in Paris
        String late = "2026-03-07T23:15:30Z"; // 2026-03-08T00:15:30+01:00 in Paris
        String fraction = "2026-03-07T10:15:30.123456789Z";
        // the instant alone, with a zone, and with none
        row(at, "", "", PARIS);
        row(at, "", "", null);
        row(at, "", "", ZoneOffset.ofHours(9));
        // a date beside it
        row(at, "uuuu-MM-dd", "2026-03-07", PARIS);
        row(at, "uuuu-MM-dd", "2026-03-08", PARIS);
        row(at, "uuuu-MM-dd", "2026-03-08", null);
        row(late, "uuuu-MM-dd", "2026-03-07", PARIS);
        row(late, "uuuu-MM-dd", "2026-03-08", PARIS);
        row(at, "uuuu-MM-dd", "2026-02-30", PARIS);
        row(at, "uuuu-MM-dd", "2026-13-07", PARIS);
        row(at, "uuuu", "2025", PARIS);
        row(at, "uuuu", "2026", PARIS);
        row(at, "MM", "04", PARIS);
        row(at, "dd", "08", PARIS);
        row(at, "E", "Sun", PARIS);
        row(at, "E", "Sat", PARIS);
        row(at, "D", "67", PARIS);
        row(at, "uuuu-MM", "2026-04", PARIS);
        row(at, "uuuu-DDD", "2026-067", PARIS);
        row(at, "uuuu-DDD", "2026-066", PARIS);
        row(at, "yyyy", "2025", PARIS);
        row(at, "G yyyy-MM-dd", "AD 2026-03-08", PARIS);
        // a time beside it
        row(at, "HH:mm", "11:15", PARIS);
        row(at, "HH:mm", "10:15", PARIS);
        row(at, "HH:mm", "11:16", PARIS);
        row(at, "HH:mm:ss", "11:15:31", PARIS);
        row(at, "HH", "10", PARIS);
        row(at, "mm", "16", PARIS);
        row(at, "ss", "31", PARIS);
        row(at, "a", "PM", PARIS);
        row(at, "hh a", "11 PM", PARIS);
        row(at, "hh", "10", PARIS);
        row(at, "K", "10", PARIS);
        row(at, "k", "10", PARIS);
        row(at, "A", "40530000", PARIS);
        row(at, "A", "40530001", PARIS);
        row(at, "N", "40530000000000", PARIS);
        row(fraction, "HH:mm:ss.SSS", "11:15:30.123", PARIS);
        row(fraction, "HH:mm:ss.SSS", "11:15:30.124", PARIS);
        row(fraction, "n", "123456789", PARIS);
        row(fraction, "n", "123456780", PARIS);
        row(at, "HH:mm", "25:15", PARIS);
        row(at, "HH:mm", "11:75", PARIS);
        // a day a time passes
        row("2026-03-07T23:00:00Z", "uuuu-MM-dd HH:mm", "2026-03-07 24:00", PARIS);
        row("2026-03-07T23:00:00Z", "uuuu-MM-dd HH:mm", "2026-03-08 24:00", PARIS);
        row("2026-03-07T23:00:00Z", "HH:mm", "24:00", PARIS);
        row("2026-03-08T00:15:00Z", "uuuu-MM-dd HH:mm", "2026-03-07 25:15", PARIS);
        // a date and a time, both wrong
        row(at, "uuuu-MM-dd HH:mm", "2026-03-07 11:15", PARIS);
        row(at, "uuuu-MM-dd HH:mm", "2026-03-08 10:15", PARIS);
        row(at, "HH:mm uuuu-MM-dd", "10:15 2026-03-08", PARIS);
        row(at, "uuuu-MM-dd HH:mm", "2026-03-08 25:15", PARIS);
        row(at, "uuuu-MM-dd HH:mm", "2026-13-07 10:15", PARIS);
        // an offset or a zone in the text
        row(at, "xxx", "+01:00", PARIS);
        row(at, "xxx", "+02:00", PARIS);
        row(at, "xxx", "+09:00", null);
        row(at, "xxx uuuu-MM-dd HH:mm", "+09:00 2026-03-07 19:15", null);
        row(at, "xxx uuuu-MM-dd HH:mm", "+09:00 2026-03-07 11:15", null);
        row(at, "xxx uuuu-MM-dd HH:mm", "+09:00 2026-03-07 11:15", PARIS);
        row(at, "VV HH:mm", "Asia/Tokyo 19:15", PARIS);
        row(at, "VV HH:mm", "Asia/Tokyo 11:15", PARIS);
        row(at, "VV xxx HH:mm", "Asia/Tokyo +01:00 11:15", null);
        row(at, "HH:mm xxx", "11:15 +02:00", PARIS);
        // an overlap: the earlier and the later instant of Paris's 02:30
        row("2026-10-25T00:30:00Z", "HH:mm", "02:30", PARIS);
        row("2026-10-25T01:30:00Z", "HH:mm", "02:30", PARIS);
        row("2026-10-25T01:30:00Z", "uuuu-MM-dd HH:mm xxx", "2026-10-25 02:30 +02:00", PARIS);
        // which refusal comes first: the offset, the date, the time
        row(at, "xxx uuuu-MM-dd HH:mm", "+02:00 2026-03-08 10:15", PARIS);
        row(at, "uuuu-MM-dd HH:mm xxx", "2026-03-08 10:15 +02:00", PARIS);
        row(at, "xxx uuuu-MM-dd", "+02:00 2026-13-07", PARIS);
        row(at, "xxx HH:mm", "+02:00 25:15", PARIS);
        row(at, "xxx HH:mm", "+02:00 10:15", PARIS);
        row(at, "A", "40531000", PARIS);
        row(at, "N", "40531000000000", PARIS);
        row(at, "QQQ", "Q2", PARIS);
        row(at, "QQQ", "Q1", PARIS);
        row(at, "YYYY ww e", "2026 10 7", PARIS);
        row(at, "YYYY ww e", "2026 10 1", PARIS);
        row(at, "YYYY ww e HH:mm", "2026 10 1 10:15", PARIS);
        for (ResolverStyle style : STYLES) {
            DateTimeFormatter days = new DateTimeFormatterBuilder().appendInstant().appendLiteral(' ').appendValue(ChronoField.EPOCH_DAY)
                .toFormatter().withResolverStyle(style).withZone(PARIS);
            attempt(style + " epoch day 20520", () -> answers(days.parse(at + " 20520")));
            attempt(style + " epoch day 20519", () -> answers(days.parse(at + " 20519")));
        }
        DateTimeFormatter instantOnly = formatter("", PARIS, ResolverStyle.SMART, null).withResolverFields(ChronoField.INSTANT_SECONDS);
        attempt("the nano filtered", () -> answers(instantOnly.parse(fraction)));
        attempt("the nano kept", () -> answers(formatter("", PARIS, ResolverStyle.SMART, null).parse(fraction)));
        // the fields that are no ChronoField beside the time: with no instant, and with one
        for (ResolverStyle style : STYLES) {
            for (String[] read : new String[][] {{"YYYY ww e k H", "2026 99 1 10 11"}, {"YYYY ww e k H", "2026 10 1 10 11"},
                {"YYYY ww e uuuu-MM-dd", "2026 10 1 2026-03-07"}, {"YYYY ww e HH:mm", "2026 99 1 25:15"}}) {
                DateTimeFormatter weeks = DateTimeFormatter.ofPattern(read[0], Locale.US).withResolverStyle(style);
                attempt(style + " no instant [" + read[0] + "] '" + read[1] + "'", () -> answers(weeks.parse(read[1])));
            }
        }
        row(at, "YYYY ww e mm", "2026 10 1 16", PARIS);
        row(at, "YYYY ww e k H", "2026 10 1 10 10", PARIS);
        row(at, "YYYY ww e k H", "2026 10 1 11 11", PARIS);
        row(at, "YYYY ww e ss", "2026 10 1 30", PARIS);
        row(at, "YYYY ww e ss", "2026 10 7 31", PARIS);
        // a period of the day, and a second of the day read
        row(at, "B", "in the morning", PARIS);
        row(at, "B", "in the evening", PARIS);
        row(at, "h B", "11 in the evening", PARIS);
        for (ResolverStyle style : STYLES) {
            DateTimeFormatter seconds = new DateTimeFormatterBuilder().appendInstant().appendLiteral(' ').appendValue(ChronoField.SECOND_OF_DAY)
                .appendLiteral(' ').appendPattern("uuuu-MM-dd").toFormatter().withResolverStyle(style).withZone(PARIS);
            attempt(style + " second of day 40531", () -> answers(seconds.parse(at + " 40531 2026-03-07")));
            attempt(style + " second of day 40531, another date", () -> answers(seconds.parse(at + " 40531 2026-03-08")));
            attempt(style + " second of day 40530", () -> answers(seconds.parse(at + " 40530 2026-03-07")));
        }
        // what the classes make of it
        DateTimeFormatter read = formatter("uuuu-MM-dd", PARIS, ResolverStyle.SMART, null);
        attempt("ZonedDateTime", () -> ZonedDateTime.parse(at + " 2026-03-07", read));
        attempt("LocalDateTime", () -> LocalDateTime.parse(at + " 2026-03-07", read));
        attempt("OffsetDateTime", () -> OffsetDateTime.parse(at + " 2026-03-07", read));
        attempt("Instant", () -> read.parse(at + " 2026-03-07", Instant::from));
        attempt("unresolved", () -> read.parseUnresolved(at + " 2026-03-08", new java.text.ParsePosition(0)));
        // the resolver's fields
        attempt("resolver fields, no instant", () -> answers(read.withResolverFields(ChronoField.YEAR, ChronoField.MONTH_OF_YEAR,
            ChronoField.DAY_OF_MONTH).parse(at + " 2026-03-08")));
        attempt("resolver fields, the instant", () -> answers(read.withResolverFields(ChronoField.INSTANT_SECONDS).parse(at + " 2026-03-08")));
        // in a calendar of the program's own
        row(at, "uuuu-MM-dd", "2126-03-07", PARIS, Shifted.INSTANCE);
        row(at, "uuuu-MM-dd", "2126-03-08", PARIS, Shifted.INSTANCE);
        row(late, "uuuu-MM-dd", "2126-03-08", PARIS, Shifted.INSTANCE);
        row(at, "HH:mm", "10:15", PARIS, Shifted.INSTANCE);
        row(at, "uuuu-MM-dd HH:mm", "2126-03-08 10:15", PARIS, Shifted.INSTANCE);
        row("2026-03-07T23:00:00Z", "uuuu-MM-dd HH:mm", "2126-03-07 24:00", PARIS, Shifted.INSTANCE);
        row(at, "uuuu-MM-dd", "2026-03-07", PARIS, new Thin());
        row(at, "", "", PARIS, Shifted.INSTANCE);
        row(at, "", "", PARIS, new Thin());
        row(at, "uuuu-MM-dd", "2026-03-07", null, new Thin());
        row(at, "uuuu-MM-dd", "2126-03-08", null, Shifted.INSTANCE);
    }

    static final class Thin extends AbstractChronology {
        public String getId() { return "Thin"; }
        public String getCalendarType() { return "thin"; }
        public ChronoLocalDate date(int prolepticYear, int month, int dayOfMonth) { return LocalDate.of(prolepticYear, month, dayOfMonth); }
        public ChronoLocalDate dateYearDay(int prolepticYear, int dayOfYear) { return LocalDate.ofYearDay(prolepticYear, dayOfYear); }
        public ChronoLocalDate dateEpochDay(long epochDay) { return LocalDate.ofEpochDay(epochDay); }
        public ChronoLocalDate date(TemporalAccessor temporal) { return LocalDate.from(temporal); }
        public boolean isLeapYear(long prolepticYear) { return Year.isLeap(prolepticYear); }
        public int prolepticYear(Era era, int yearOfEra) { return era == IsoEra.CE ? yearOfEra : 1 - yearOfEra; }
        public Era eraOf(int eraValue) { return IsoEra.of(eraValue); }
        public List<Era> eras() { return List.of(IsoEra.BCE, IsoEra.CE); }
        public ValueRange range(ChronoField field) { return field.range(); }
    }

    // a calendar whose years are ISO's a hundred later, with dates of its own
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
}
