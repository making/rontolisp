import java.time.*;
import java.time.format.*;
import java.time.temporal.*;
import java.util.*;

public class PeriodProbe {
    static void attempt(String what, DateTimeFormatter f, String text) {
        try {
            System.out.println(what + " '" + text + "': " + f.parse(text));
        } catch (RuntimeException e) {
            System.out.println(what + " '" + text + "': " + e.getMessage());
        }
    }
    public static void main(String[] args) {
        ZoneId paris = ZoneId.of("Europe/Paris");
        for (ResolverStyle style : ResolverStyle.values()) {
            DateTimeFormatter hm = DateTimeFormatter.ofPattern("HH:mm B", Locale.US).withResolverStyle(style);
            attempt(style + " HH:mm B", hm, "11:15 in the evening");
            DateTimeFormatter sod = new DateTimeFormatterBuilder().appendValue(ChronoField.SECOND_OF_DAY).appendLiteral(' ').appendPattern("B").toFormatter(Locale.US).withResolverStyle(style);
            attempt(style + " SOD B", sod, "40530 in the evening");
            DateTimeFormatter hsod = new DateTimeFormatterBuilder().appendPattern("h B ").appendValue(ChronoField.SECOND_OF_DAY).toFormatter(Locale.US).withResolverStyle(style);
            attempt(style + " h B SOD", hsod, "11 in the evening 40530");
            attempt(style + " h B SOD", hsod, "11 in the evening 83730");
            DateTimeFormatter kb = DateTimeFormatter.ofPattern("k B", Locale.US).withResolverStyle(style);
            attempt(style + " k B", kb, "11 in the evening");
            DateTimeFormatter mb = DateTimeFormatter.ofPattern("A B", Locale.US).withResolverStyle(style);
            attempt(style + " A B", mb, "40530000 in the evening");
            DateTimeFormatter ib = new DateTimeFormatterBuilder().appendInstant().appendPattern(" HH:mm B").toFormatter(Locale.US).withResolverStyle(style).withZone(paris);
            attempt(style + " instant HH:mm B", ib, "2026-03-07T10:15:30Z 11:15 in the evening");
            DateTimeFormatter ihb = new DateTimeFormatterBuilder().appendInstant().appendPattern(" h:mm B").toFormatter(Locale.US).withResolverStyle(style).withZone(paris);
            attempt(style + " instant h:mm B", ihb, "2026-03-07T10:15:30Z 11:15 in the evening");
            attempt(style + " instant h:mm B", ihb, "2026-03-07T10:15:30Z 11:15 in the morning");
            attempt(style + " instant h:mm B late", ihb, "2026-03-07T22:15:30Z 11:15 in the evening");
            attempt(style + " instant h:mm B late", ihb, "2026-03-07T22:15:30Z 11:15 at night");
            attempt(style + " instant h:mm B late", ihb, "2026-03-07T22:15:30Z 10:15 at night");
            DateTimeFormatter iB = new DateTimeFormatterBuilder().appendInstant().appendPattern(" B").toFormatter(Locale.US).withResolverStyle(style).withZone(paris);
            attempt(style + " instant B late", iB, "2026-03-07T22:15:30Z in the morning");
        }
    }
}
