import java.text.*;
import java.util.*;

// A year of two digits after an ambiguous one; an era in full read with symbols given;
// number formats of the locales beside each other; a format's number format set.
public class Edges5 {
    static StringBuilder log = new StringBuilder();

    static class Noting extends GregorianCalendar {
        Noting(TimeZone zone, Locale locale) {
            super(zone, locale);
        }

        @Override
        public void set(int field, int value) {
            log.append(" set(").append(field).append(',').append(value).append(')');
            super.set(field, value);
        }
    }

    interface Step {
        Object run() throws Exception;
    }

    static void attempt(String what, Step step) {
        try {
            System.out.println(what + ": " + step.run());
        } catch (Exception e) {
            System.out.println(what + ": " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        Date start = new Date(-615513600000L + 3723004L); // 1950-07-01T01:02:03.004Z
        for (String[] r : new String[][] {{"yy yy yyyy", "50 51 0049"}, {"yy yy", "50 49"}, {"yy yy", "51 50"}, {"yy yyyy yy", "50 0049 51"},
                {"yyyy yy", "0049 50"}, {"yy y", "50 0049"}, {"yy y", "51 50"}}) {
            SimpleDateFormat f = new SimpleDateFormat(r[0], Locale.US);
            f.setCalendar(new Noting(TimeZone.getTimeZone("UTC"), Locale.US));
            f.set2DigitYearStart(start);
            log.setLength(0);
            ParsePosition pos = new ParsePosition(0);
            Date date = f.parse(r[1], pos);
            System.out.println("[" + r[0] + "] [" + r[1] + "] = " + (date == null ? "null" : date.getTime()) + " @" + pos.getIndex() + "/" + pos.getErrorIndex()
                    + ":" + log);
        }
        for (String text : new String[] {"AD", "BC", "Anno Domini", "Before Christ", "after", "before", "AFTER"}) {
            attempt("era of symbols given [" + text + "]", () -> {
                DateFormatSymbols s = DateFormatSymbols.getInstance(Locale.US);
                s.setEras(new String[] {"before", "after"});
                SimpleDateFormat f = new SimpleDateFormat("G", s);
                ParsePosition pos = new ParsePosition(0);
                Date date = f.parse(text, pos);
                return (date == null ? "null" : "read") + " @" + pos.getIndex() + "/" + pos.getErrorIndex();
            });
            attempt("era of the locale's symbols given [" + text + "]", () -> {
                SimpleDateFormat f = new SimpleDateFormat("G", DateFormatSymbols.getInstance(Locale.US));
                ParsePosition pos = new ParsePosition(0);
                Date date = f.parse(text, pos);
                return (date == null ? "null" : "read") + " @" + pos.getIndex() + "/" + pos.getErrorIndex();
            });
            attempt("era of symbols set [" + text + "]", () -> {
                SimpleDateFormat f = new SimpleDateFormat("G", Locale.US);
                f.setDateFormatSymbols(DateFormatSymbols.getInstance(Locale.US));
                ParsePosition pos = new ParsePosition(0);
                Date date = f.parse(text, pos);
                return (date == null ? "null" : "read") + " @" + pos.getIndex() + "/" + pos.getErrorIndex();
            });
        }
        Locale[] locales = {Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA, Locale.forLanguageTag("xx"), Locale.forLanguageTag("en-AU")};
        for (Locale a : locales) {
            StringBuilder line = new StringBuilder((a == Locale.ROOT ? "root" : a.toString()) + ":");
            for (Locale b : locales) {
                boolean numbers = new SimpleDateFormat("y", a).getNumberFormat().equals(new SimpleDateFormat("y", b).getNumberFormat());
                boolean symbols = DateFormatSymbols.getInstance(a).equals(DateFormatSymbols.getInstance(b));
                boolean formats = new SimpleDateFormat("y", a).equals(new SimpleDateFormat("y", b));
                line.append(' ').append(numbers ? 'n' : '-').append(symbols ? 's' : '-').append(formats ? 'f' : '-');
            }
            System.out.println("equal " + line);
        }
        attempt("a number format set", () -> {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            NumberFormat n = NumberFormat.getInstance(Locale.US);
            f.setNumberFormat(n);
            return f.format(new Date(1720960245678L)) + " same " + (f.getNumberFormat() == n);
        });
        attempt("the number format got changed", () -> {
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            f.getNumberFormat().setGroupingUsed(true);
            f.getNumberFormat().setMinimumIntegerDigits(6);
            return f.format(new Date(1720960245678L));
        });
        attempt("a number format of null", () -> {
            SimpleDateFormat f = new SimpleDateFormat("yyyy", Locale.US);
            f.setNumberFormat(null);
            return f.format(new Date(0));
        });
        attempt("a calendar of null", () -> {
            SimpleDateFormat f = new SimpleDateFormat("yyyy", Locale.US);
            f.setCalendar(null);
            return f.format(new Date(0));
        });
        attempt("a copy's number format apart", () -> {
            SimpleDateFormat f = new SimpleDateFormat("yyyy", Locale.US);
            SimpleDateFormat g = (SimpleDateFormat) f.clone();
            return (f.getNumberFormat() != g.getNumberFormat()) + " " + f.getNumberFormat().equals(g.getNumberFormat());
        });
    }
}
