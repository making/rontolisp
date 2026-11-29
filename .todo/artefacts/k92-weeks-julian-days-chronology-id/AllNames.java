import java.time.*;
import java.time.chrono.*;
import java.time.format.*;
import java.util.*;
public class AllNames {
    static final class Thin extends AbstractChronology {
        public String getId() { return "Thin"; }
        public String getCalendarType() { return "thin"; }
        public ChronoLocalDate date(int y, int m, int d) { return LocalDate.of(y, m, d); }
        public ChronoLocalDate dateYearDay(int y, int d) { return LocalDate.ofYearDay(y, d); }
        public ChronoLocalDate dateEpochDay(long e) { return LocalDate.ofEpochDay(e); }
        public ChronoLocalDate date(java.time.temporal.TemporalAccessor t) { return LocalDate.from(t); }
        public boolean isLeapYear(long y) { return Year.isLeap(y); }
        public int prolepticYear(Era era, int yoe) { return yoe; }
        public Era eraOf(int v) { return IsoEra.of(v); }
        public List<Era> eras() { return List.of(IsoEra.BCE, IsoEra.CE); }
        public java.time.temporal.ValueRange range(java.time.temporal.ChronoField f) { return f.range(); }
    }
    public static void main(String[] a) {
        Map<String, Integer> seen = new TreeMap<>();
        int n = 0;
        for (Locale l : Locale.getAvailableLocales()) {
            n++;
            for (TextStyle s : TextStyle.values()) {
                String w = new DateTimeFormatterBuilder().appendChronologyText(s).toFormatter(l).format(LocalDate.of(2026, 3, 7));
                String d = IsoChronology.INSTANCE.getDisplayName(s, l) + " " + new Thin().getDisplayName(s, l) + " "
                    + new DateTimeFormatterBuilder().appendChronologyText(s).toFormatter(l).withChronology(new Thin()).format(LocalDate.of(2026, 3, 7));
                seen.merge(w + " / " + d, 1, Integer::sum);
                String p = null;
                try { p = String.valueOf(new DateTimeFormatterBuilder().appendChronologyText(s).toFormatter(l).parse(w).query(java.time.temporal.TemporalQueries.chronology())); } catch (RuntimeException e) { p = e.toString(); }
                seen.merge("read " + p, 1, Integer::sum);
            }
        }
        System.out.println(n + " locales: " + seen);
    }
}
