import java.text.*;
import java.util.*;

// A week year read beside a day of the week past the seven, and which of two years of two
// digits moves by a century.
public class WeekYearEdges {
    static StringBuilder log = new StringBuilder();

    static class Noting extends GregorianCalendar {
        boolean quiet;

        Noting(TimeZone zone, Locale locale) {
            super(zone, locale);
        }

        @Override
        public void set(int field, int value) {
            if (!quiet) {
                log.append(" set(").append(field).append(',').append(value).append(')');
            }
            super.set(field, value);
        }

        @Override
        public void setWeekDate(int year, int week, int day) {
            log.append(" setWeekDate(").append(year).append(',').append(week).append(',').append(day).append(')');
            quiet = true;
            try {
                super.setWeekDate(year, week, day);
            } finally {
                quiet = false;
            }
        }
    }

    static void read(String pattern, String text, Locale locale, boolean lenient) {
        SimpleDateFormat f = new SimpleDateFormat(pattern, locale);
        f.setCalendar(new Noting(TimeZone.getTimeZone("UTC"), locale));
        f.setLenient(lenient);
        f.set2DigitYearStart(new Date(-724000000000L)); // 1947-01-22T08:53:20Z
        log.setLength(0);
        ParsePosition pos = new ParsePosition(0);
        String read;
        try {
            Date date = f.parse(text, pos);
            read = date == null ? "null" : String.valueOf(date.getTime());
        } catch (RuntimeException e) {
            read = e.toString();
        }
        System.out.println("[" + pattern + "] [" + text + "] " + locale + (lenient ? "" : " strict") + " = " + read + " @" + pos.getIndex() + "/" + pos.getErrorIndex() + ":" + log);
    }

    public static void main(String[] args) {
        for (Locale locale : new Locale[] {Locale.US, Locale.UK}) {
            for (int day = -22; day <= 30; day++) {
                read("YYYY ww u", "2024 29 " + day, locale, true);
            }
            read("YYYY u", "2024 9", locale, true);
            read("YYYY u", "2024 0", locale, true);
        }
        for (String[] r : new String[][] {{"yy YY", "47 48"}, {"yy YY", "48 47"}, {"yy YY", "47 30"}, {"yy YY", "30 47"}, {"YY yy", "47 48"}, {"YY yy", "48 47"},
                {"YY yy", "47 30"}, {"YY yyyy", "47 1940"}, {"yyyy YY", "1940 47"}, {"yy YYYY", "47 1940"}, {"YYYY yy", "1940 47"}, {"YY YYYY", "47 1940"},
                {"YYYY YY", "1940 47"}, {"yy yyyy", "47 1940"}, {"yyyy yy", "1940 47"}, {"YY ww u HH z", "47 04 3 08 UTC"}, {"YY ww u HH z", "47 04 3 09 UTC"},
                {"YY ww u HH", "47 04 3 08"}, {"YY ww u HH", "47 04 3 09"}, {"YY YY", "47 48"}, {"YY YY", "48 47"}}) {
            read(r[0], r[1], Locale.US, true);
            read(r[0], r[1], Locale.US, false);
        }
    }
}
