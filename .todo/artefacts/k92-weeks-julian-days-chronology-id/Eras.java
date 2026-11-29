import java.time.*;
import java.time.chrono.*;
import java.time.format.*;
import java.time.temporal.*;
import java.util.*;
public class Eras {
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
        for (String type : new String[] {"iso8601", "gregory", "buddhist", "japanese", "roc", "islamic-umalqura", "islamic", "islamic-civil", "islamic-tbla", "islamic-rgsa", "hebrew", "chinese", "persian", "coptic", "ethiopic", "indian", "dangi", "thin"}) {
            Typed t = new Typed(type);
            for (Locale l : new Locale[] {Locale.US, Locale.ROOT}) {
                DateTimeFormatter f = DateTimeFormatter.ofPattern("G|GGGG|GGGGG|MMM|MMMM|MMMMM|LLL|LLLL|EEE", l).withChronology(t);
                StringBuilder s = new StringBuilder(type + " " + l + ":");
                for (LocalDate d : new LocalDate[] {LocalDate.of(2026, 1, 7), LocalDate.of(-5, 9, 1)}) {
                    try { s.append(" [").append(f.format(d)).append("]"); } catch (RuntimeException e) { s.append(" [").append(e).append("]"); }
                }
                System.out.println(s);
            }
        }
    }
}
