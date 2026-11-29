import java.time.*;
import java.time.format.*;
import java.time.temporal.*;
import java.util.*;

public class Period2 {
    static String sorted(Object o) {
        String text = String.valueOf(o);
        int open = text.indexOf('{'), close = text.indexOf('}');
        if (open < 0 || close < 0) return text;
        String[] f = text.substring(open + 1, close).split(", ");
        Arrays.sort(f);
        return text.substring(0, open + 1) + String.join(", ", f) + text.substring(close);
    }
    static void attempt(String what, DateTimeFormatter f, String text) {
        try {
            System.out.println(what + " '" + text + "': " + sorted(f.parse(text)));
        } catch (RuntimeException e) {
            System.out.println(what + " '" + text + "': " + e.getMessage());
        }
    }
    static DateTimeFormatter b(String pattern, TemporalField field, ResolverStyle style) {
        DateTimeFormatterBuilder builder = new DateTimeFormatterBuilder().appendPattern(pattern);
        if (field != null) builder.appendLiteral(' ').appendValue(field);
        return builder.toFormatter(Locale.US).withResolverStyle(style);
    }
    public static void main(String[] args) {
        for (ResolverStyle style : ResolverStyle.values()) {
            attempt(style + " h B H", b("h B H", null, style), "11 in the evening 12");
            attempt(style + " h B H", b("h B H", null, style), "11 in the evening 11");
            attempt(style + " h B", b("h B", null, style), "11 in the evening");
            attempt(style + " h B", b("h B", null, style), "8 in the evening");
            attempt(style + " h B a", b("h B a", null, style), "11 in the evening PM");
            attempt(style + " h B a", b("h B a", null, style), "8 in the evening AM");
            attempt(style + " h B k", b("h B k", null, style), "8 in the evening 21");
            attempt(style + " h B k", b("h B k", null, style), "8 in the evening 20");
            attempt(style + " h B K a", b("h B K a", null, style), "8 in the evening 8 AM");
            attempt(style + " h B MOD", b("h B", ChronoField.MINUTE_OF_DAY, style), "8 in the evening 1395");
            attempt(style + " h B SOD", b("h B", ChronoField.SECOND_OF_DAY, style), "8 in the evening 83730");
            attempt(style + " h B MillisOD", b("h B", ChronoField.MILLI_OF_DAY, style), "8 in the evening 83730000");
            attempt(style + " h B NOD", b("h B", ChronoField.NANO_OF_DAY, style), "8 in the evening 83730000000000");
            attempt(style + " h B H SOD", b("h B H", ChronoField.SECOND_OF_DAY, style), "8 in the evening 21 83730");
            attempt(style + " h B H SOD", b("h B H", ChronoField.SECOND_OF_DAY, style), "8 in the evening 20 83730");
            attempt(style + " B H SOD", b("B H", ChronoField.SECOND_OF_DAY, style), "in the evening 23 83730");
            attempt(style + " B SOD", b("B", ChronoField.SECOND_OF_DAY, style), "in the evening 83730");
            attempt(style + " h B 13", b("h B", null, style), "13 in the evening");
            attempt(style + " h:mm B", b("h:mm B", null, style), "9:30 at night");
            attempt(style + " h:mm B", b("h:mm B", null, style), "5:30 at night");
            attempt(style + " h B MOD", b("h B", ChronoField.MINUTE_OF_DAY, style), "5 at night 330");
            attempt(style + " h B a H", b("h B a H", null, style), "8 in the evening PM 21");
        }
    }
}
