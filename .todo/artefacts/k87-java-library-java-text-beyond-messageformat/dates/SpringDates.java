import java.text.ParseException;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.datetime.DateFormatter;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.util.StdDateFormat;

public class SpringDates {
    public record Stamped(@com.fasterxml.jackson.annotation.JsonFormat(pattern = "yyyy/MM/dd HH:mm:ss.SSS Z", timezone = "GMT+09:00") Date at, Date plain) {
    }

    static String attempt(java.util.concurrent.Callable<Object> made) {
        try {
            return String.valueOf(made.call());
        }
        catch (Exception e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        }
    }

    public static void main(String[] args) throws Exception {
        TimeZone utc = TimeZone.getTimeZone("UTC");
        Date date = new Date(1720960245678L);
        // Spring's DateFormatter: a pattern, the styles, an ISO form, its fallback patterns; not lenient
        DateFormatter pattern = new DateFormatter("yyyy-MM-dd HH:mm:ss");
        pattern.setTimeZone(utc);
        System.out.println(pattern.print(date, Locale.US) + " | " + pattern.parse("2024-07-14 12:30:45", Locale.US).getTime() + " | "
                + attempt(() -> pattern.parse("2024-02-30 00:00:00", Locale.US)) + " | " + attempt(() -> pattern.parse("nothing", Locale.US)));
        for (String style : new String[] { "S-", "M-", "L-", "F-", "-S", "-M", "SS", "MM", "LM", "FS" }) {
            DateFormatter styled = new DateFormatter();
            styled.setStylePattern(style);
            styled.setTimeZone(utc);
            String printed = styled.print(date, Locale.US).replace('\u202f', '_');
            System.out.println(style + ": " + printed + " | " + styled.print(date, Locale.UK) + " | "
                    + attempt(() -> styled.parse(styled.print(date, Locale.US), Locale.US).getTime()));
        }
        DateFormatter plain = new DateFormatter();
        plain.setTimeZone(utc);
        System.out.println(plain.print(date, Locale.US) + " | " + plain.print(date, Locale.CANADA) + " | " + attempt(() -> plain.parse("Jul 14, 2024", Locale.US).getTime())
                + " | " + attempt(() -> plain.parse("Feb 30, 2024", Locale.US)));
        for (DateTimeFormat.ISO iso : new DateTimeFormat.ISO[] { DateTimeFormat.ISO.DATE, DateTimeFormat.ISO.TIME, DateTimeFormat.ISO.DATE_TIME }) {
            DateFormatter formatter = new DateFormatter();
            formatter.setIso(iso);
            String printed = formatter.print(date, Locale.US);
            System.out.println(iso + ": " + printed + " | " + attempt(() -> formatter.parse(printed, Locale.US).getTime()) + " | "
                    + attempt(() -> formatter.parse("2024-07-14T12:30:45.678+09:00", Locale.US).getTime()));
        }
        DateFormatter fallback = new DateFormatter("yyyy-MM-dd");
        fallback.setTimeZone(utc);
        fallback.setFallbackPatterns("M/d/yy", "yyyyMMdd");
        System.out.println(fallback.parse("7/14/24", Locale.US).getTime() + " " + fallback.parse("20240714", Locale.US).getTime() + " "
                + attempt(() -> fallback.parse("14 Jul", Locale.US)));
        // Jackson: a Date by a pattern, by its standard form, and the forms it reads
        ObjectMapper mapper = JsonMapper.builder().build();
        String json = mapper.writeValueAsString(new Stamped(date, date));
        System.out.println(json);
        Stamped read = mapper.readValue(json, Stamped.class);
        System.out.println(read.at().getTime() + " " + read.plain().getTime());
        for (String text : new String[] { "\"2024-07-14T12:30:45.678+09:00\"", "\"2024-07-14T12:30:45Z\"", "\"2024-07-14\"", "\"Sun, 14 Jul 2024 12:30:45 GMT\"",
                "\"Sun, 14 Jul 2024 12:30:45 +0900\"", "1720960245678", "\"14 Jul 2024\"" }) {
            System.out.println(text + " -> " + attempt(() -> mapper.readValue(text, Date.class).getTime()));
        }
        StdDateFormat standard = new StdDateFormat().withTimeZone(TimeZone.getTimeZone("GMT+09:00")).withColonInTimeZone(true);
        System.out.println(standard.format(date) + " " + standard.parse("Sun, 14 Jul 2024 12:30:45 GMT").getTime() + " " + attempt(() -> standard.parse("Sun, 14 Jul 2024")));
    }
}
