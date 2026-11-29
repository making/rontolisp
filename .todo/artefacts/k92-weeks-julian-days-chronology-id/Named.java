import java.time.*;
import java.time.chrono.*;
import java.time.format.*;
import java.time.temporal.*;
import java.util.*;
public class Named {
    static final class Thin extends AbstractChronology {
        public String getId() { return "Thin"; }
        public String getCalendarType() { return "thin"; }
        public String getDisplayName(TextStyle style, Locale locale) { return "Named " + style + " " + locale; }
        public ChronoLocalDate date(int y, int m, int d) { return LocalDate.of(y, m, d); }
        public ChronoLocalDate dateYearDay(int y, int d) { return LocalDate.ofYearDay(y, d); }
        public ChronoLocalDate dateEpochDay(long e) { return LocalDate.ofEpochDay(e); }
        public ChronoLocalDate date(TemporalAccessor t) { return LocalDate.from(t); }
        public boolean isLeapYear(long y) { return Year.isLeap(y); }
        public int prolepticYear(Era era, int yoe) { return yoe; }
        public Era eraOf(int v) { return IsoEra.of(v); }
        public List<Era> eras() { return List.of(IsoEra.BCE, IsoEra.CE); }
        public ValueRange range(ChronoField f) { return f.range(); }
    }
    public static void main(String[] a) {
        Thin t = new Thin();
        for (TextStyle s : new TextStyle[] {TextStyle.FULL, TextStyle.SHORT, TextStyle.NARROW_STANDALONE}) {
            DateTimeFormatter f = new DateTimeFormatterBuilder().appendChronologyText(s).toFormatter(Locale.UK).withChronology(t);
            try { System.out.println(f.format(LocalDate.of(2026, 3, 7))); } catch (RuntimeException e) { System.out.println(e); }
        }
        DateTimeFormatter id = new DateTimeFormatterBuilder().appendChronologyId().toFormatter().withChronology(t);
        System.out.println(id.format(LocalDate.of(2026, 3, 7)));
        try { System.out.println(id.parse("ISO")); } catch (RuntimeException e) { System.out.println(e); }
        try { System.out.println(id.parse("ISO", LocalDate::from)); } catch (RuntimeException e) { System.out.println(e); }
        DateTimeFormatter both = new DateTimeFormatterBuilder().appendChronologyId().appendLiteral(' ').append(DateTimeFormatter.ISO_LOCAL_DATE).toFormatter();
        try { System.out.println(both.parse("ISO 2026-03-07").query(TemporalQueries.chronology())); } catch (RuntimeException e) { System.out.println(e); }
        try { System.out.println(both.withChronology(t).parse("ISO 2026-03-07")); } catch (RuntimeException e) { System.out.println(e); }
        try { System.out.println(both.withChronology(t).parse("ISO 2026-03-07", LocalDate::from)); } catch (RuntimeException e) { System.out.println(e); }
        try { System.out.println(both.parse("ISO 2026-13-07")); } catch (RuntimeException e) { System.out.println(e); }
        DateTimeFormatter optional = new DateTimeFormatterBuilder().optionalStart().appendChronologyId().optionalEnd().appendValue(ChronoField.YEAR, 4).toFormatter();
        try { System.out.println(optional.parse("2026") + " " + optional.parse("ISO2026")); } catch (RuntimeException e) { System.out.println(e); }
        for (Locale l : new Locale[] {Locale.JAPANESE, Locale.FRENCH, Locale.GERMAN, Locale.JAPAN}) {
            System.out.println(l + " " + IsoChronology.INSTANCE.getDisplayName(TextStyle.FULL, l) + " " + IsoChronology.INSTANCE.getDisplayName(TextStyle.SHORT, l)
                + " " + new DateTimeFormatterBuilder().appendChronologyText(TextStyle.FULL).toFormatter(l).format(LocalDate.of(2026, 3, 7)));
        }
    }
}
