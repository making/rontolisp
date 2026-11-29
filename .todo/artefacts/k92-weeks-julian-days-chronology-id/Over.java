import java.time.*;
import java.time.chrono.*;
import java.time.format.*;
import java.time.temporal.*;
import java.util.*;
public class Over {
    static void p(DateTimeFormatter f, TemporalAccessor t) {
        try { System.out.println(f.format(t)); } catch (RuntimeException e) { System.out.println(e); }
    }
    public static void main(String[] a) {
        DateTimeFormatter id = new DateTimeFormatterBuilder().appendChronologyId().toFormatter();
        p(id.withChronology(IsoChronology.INSTANCE), LocalTime.NOON);
        p(id.withChronology(IsoChronology.INSTANCE), Instant.EPOCH);
        p(id.withZone(ZoneOffset.UTC), Instant.EPOCH);
        p(id.withChronology(IsoChronology.INSTANCE).withZone(ZoneOffset.UTC), Instant.EPOCH);
        p(id.withChronology(IsoChronology.INSTANCE), DayOfWeek.MONDAY);
        p(id.withChronology(IsoChronology.INSTANCE), ZoneOffset.UTC);
        DateTimeFormatter opt = new DateTimeFormatterBuilder().appendLiteral('<').optionalStart().appendChronologyId().optionalEnd().appendLiteral('>').toFormatter();
        p(opt, LocalTime.NOON);
        p(opt, LocalDate.of(2026, 3, 7));
        DateTimeFormatter pad = new DateTimeFormatterBuilder().padNext(6, '*').appendChronologyId().toFormatter();
        p(pad, LocalDate.of(2026, 3, 7));
        try { System.out.println(pad.parse("***ISO")); } catch (RuntimeException e) { System.out.println(e); }
        try { System.out.println(opt.parse("<>") + " " + opt.parse("<ISO>") + " " + opt.parseUnresolved("<IS>", new java.text.ParsePosition(0))); } catch (RuntimeException e) { System.out.println(e); }
        try { System.out.println(id.parse("ISO").query(TemporalQueries.chronology()) + " " + id.parseUnresolved("ISO", new java.text.ParsePosition(0)).query(TemporalQueries.chronology())
            + " " + DateTimeFormatter.ISO_LOCAL_DATE.parseUnresolved("2026-03-07", new java.text.ParsePosition(0)).query(TemporalQueries.chronology())); } catch (RuntimeException e) { System.out.println(e); }
        DateTimeFormatter two = new DateTimeFormatterBuilder().appendChronologyId().appendLiteral(' ').appendChronologyText(TextStyle.SHORT).toFormatter();
        try { System.out.println(two.parse("ISO ISO") + " " + two.format(LocalDate.of(2026, 3, 7))); } catch (RuntimeException e) { System.out.println(e); }
        DateTimeFormatter lenient = new DateTimeFormatterBuilder().parseLenient().appendChronologyId().toFormatter();
        try { System.out.println(lenient.parse("ISO")); } catch (RuntimeException e) { System.out.println(e); }
        try { System.out.println(id.parse("ISO", new java.text.ParsePosition(0))); } catch (RuntimeException e) { System.out.println(e); }
        java.text.ParsePosition pos = new java.text.ParsePosition(2);
        System.out.println(id.parseUnresolved("xxISOyy", pos) + " " + pos);
        java.text.ParsePosition bad = new java.text.ParsePosition(2);
        System.out.println(id.parseUnresolved("xxIS", bad) + " " + bad);
    }
}
