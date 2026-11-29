import java.time.*;
import java.time.chrono.*;
import java.time.format.*;
import java.time.temporal.*;
import java.util.*;
public class EraRead {
    static final class Typed extends AbstractChronology {
        final String type;
        Typed(String type) { this.type = type; }
        public String getId() { return "Typed-" + type; }
        public String getCalendarType() { return type; }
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
        Typed t = new Typed("japanese");
        DateTimeFormatter f = new DateTimeFormatterBuilder().appendChronologyId().appendLiteral(' ').appendPattern("G").toFormatter(Locale.US).withChronology(t);
        for (String text : new String[] {"ISO AD", "ISO Meiji", "ISO 1"}) {
            try { System.out.println(text + " " + f.parseUnresolved(text, new java.text.ParsePosition(0))); } catch (RuntimeException e) { System.out.println(e); }
        }
        DateTimeFormatter h = new DateTimeFormatterBuilder().optionalStart().appendChronologyId().appendLiteral('X').optionalEnd().appendLiteral("ISO ").appendPattern("G").toFormatter(Locale.US).withChronology(t);
        for (String text : new String[] {"ISO Meiji", "ISO AD", "ISOXISO AD", "ISOXISO Meiji"}) {
            try { System.out.println(text + " " + h.parseUnresolved(text, new java.text.ParsePosition(0))); } catch (RuntimeException e) { System.out.println(e); }
        }
        DateTimeFormatter k = new DateTimeFormatterBuilder().optionalStart().appendChronologyId().appendLiteral('X').optionalEnd().appendValue(ChronoField.YEAR).toFormatter(Locale.US);
        for (String text : new String[] {"ISOX2026", "2026"}) {
            try { System.out.println(text + " " + k.parseUnresolved(text, new java.text.ParsePosition(0))); } catch (RuntimeException e) { System.out.println(e); }
        }
    }
}
