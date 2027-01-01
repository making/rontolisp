import java.text.*;
import java.util.*;

// MessageFormat's date and time types: the format each style makes, the pattern written
// back, what is written of a date, a number, a text and null, the refusals; a date given
// to an argument of no type, by the locale and the default zone of which moment.
public class MessageDates {
    static String s(Object text) {
        if (text == null) {
            return "null";
        }
        StringBuilder out = new StringBuilder("\"");
        for (char ch : text.toString().toCharArray()) {
            out.append(ch < 0x20 || ch > 0x7e ? String.format("\\u%04X", (int) ch) : String.valueOf(ch));
        }
        return out.append('"').toString();
    }

    static String attempt(java.util.concurrent.Callable<Object> action) {
        try {
            return s(action.call());
        }
        catch (Exception e) {
            return "! " + e.getClass().getName() + ": " + s(e.getMessage()) + (e.getCause() == null ? "" : " by " + e.getCause().getClass().getName());
        }
    }

    static String describe(Format f) {
        return f == null ? "null" : f instanceof SimpleDateFormat d ? d.getClass().getSimpleName() + "(" + s(d.toPattern()) + ")" : f.getClass().getSimpleName();
    }

    static class Own extends DateFormat {
        Own() {
            calendar = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
            numberFormat = NumberFormat.getInstance(Locale.US);
        }

        public StringBuffer format(Date date, StringBuffer out, FieldPosition pos) {
            return out.append("own ").append(date.getTime());
        }

        public Date parse(String text, ParsePosition pos) {
            return null;
        }
    }

    static class Plain extends SimpleDateFormat {
        Plain(String pattern) {
            super(pattern, Locale.US);
        }
    }

    public static void main(String[] args) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        Date date = new Date(1720960245678L);
        String[] styles = { null, "", " ", "short", "medium", "long", "full", "default", "SHORT", " Short ", "\tlong\n", "yyyy-MM-dd", " yyyy", "HH:mm:ss.SSS", "EEE, d MMM yyyy HH:mm:ss Z",
                "yyyy'T'HH", "'{'yyyy'}'", "{yyyy}", "h 'o''clock' a", "foo", "yyyy'", "integer", "M/d/yy", "MMM d, y", "h:mm\u202fa", "zzzz", "YYYY-'W'ww", "medium,short", "d, MMM" };
        Locale[] locales = { Locale.US, Locale.UK, Locale.ROOT, Locale.CANADA };
        for (Locale locale : locales) {
            for (String type : new String[] { "date", "time" }) {
                for (String style : styles) {
                    if (locale != Locale.US && style != null && style.length() > 7) {
                        continue;
                    }
                    String pattern = "{0," + type + (style == null ? "" : "," + style) + "}";
                    System.out.println((locale == Locale.ROOT ? "root" : locale) + " " + s(pattern) + ": " + attempt(() -> {
                        MessageFormat m = new MessageFormat(pattern, locale);
                        return describe(m.getFormats()[0]) + " | " + m.toPattern() + " | " + m.format(new Object[] { date }) + " | " + m.format(new Object[] { 0L }) + " | "
                                + m.format(new Object[] { null }) + " | " + m.format(new Object[0]);
                    }));
                }
            }
        }
        for (String type : new String[] { " date ", "DATE", "Time", "dates", "date time" }) {
            System.out.println(s(type) + ": " + attempt(() -> new MessageFormat("{0," + type + "}", Locale.US).toPattern()));
        }
        for (Object value : new Object[] { "text", 1.5, 1720960245678L, new java.math.BigDecimal("1720960245678.9"), Calendar.getInstance(), java.time.Instant.EPOCH, new java.sql.Timestamp(0), new StringBuilder("x") }) {
            System.out.println("date of " + value.getClass().getSimpleName() + ": " + attempt(() -> new MessageFormat("{0,date}", Locale.US).format(new Object[] { value })));
        }
        // a date given to an argument of no type
        for (Locale locale : new Locale[] { Locale.US, Locale.UK, Locale.ROOT, Locale.CANADA, null }) {
            System.out.println("untyped " + (locale == Locale.ROOT ? "root" : locale) + ": " + attempt(() -> {
                MessageFormat m = new MessageFormat("{0} {1}", locale);
                return m.format(new Object[] { date, "x" }) + " | " + m.toPattern() + " | " + describe(m.getFormats()[0]);
            }));
        }
        for (Object value : new Object[] { new java.sql.Timestamp(1720960245678L), new java.sql.Date(1720960245678L), new java.sql.Time(1720960245678L), new GregorianCalendar(2024, 6, 14) {
            public String toString() {
                return "calendar";
            }
        } }) {
            System.out.println("untyped " + value.getClass().getSuperclass().getSimpleName() + ": " + attempt(() -> new MessageFormat("{0}", Locale.US).format(new Object[] { value })) + " "
                    + attempt(() -> new MessageFormat("{0,time,HH:mm:ss}", Locale.US).format(new Object[] { value })));
        }
        System.out.println("static: " + attempt(() -> MessageFormat.format("at {0} on {0,date,d MMM} {1}", date, 1234)));
        Locale.setDefault(Locale.UK);
        System.out.println("static UK: " + attempt(() -> MessageFormat.format("at {0} on {0,date} {0,time,short}", date)));
        Locale.setDefault(Locale.US);
        // a choice's text holding a date
        System.out.println("choice: " + attempt(() -> new MessageFormat("{0,choice,0#none|1#at {1}|2#{1,date,yyyy} {2}}", Locale.UK).format(new Object[] { 1, date, 2 })) + " "
                + attempt(() -> new MessageFormat("{0,choice,0#none|1#at {1}|2#{1,date,yyyy} {2}}", Locale.UK).format(new Object[] { 2, date, date })));
        // the zone: of the moment the pattern was read, or of the writing
        MessageFormat typed = new MessageFormat("{0,date,HH} {0}", Locale.US);
        TimeZone.setDefault(TimeZone.getTimeZone("GMT+09:00"));
        System.out.println("zone: " + attempt(() -> typed.format(new Object[] { date })) + " " + attempt(() -> ((DateFormat) typed.getFormats()[0]).getTimeZone().getID()));
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        // the formats set, and the pattern of each written back
        Format[] formats = { DateFormat.getDateInstance(DateFormat.SHORT, Locale.US), DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.US), DateFormat.getDateInstance(DateFormat.LONG, Locale.US),
                DateFormat.getDateInstance(DateFormat.FULL, Locale.US), DateFormat.getTimeInstance(DateFormat.SHORT, Locale.US), DateFormat.getTimeInstance(DateFormat.MEDIUM, Locale.US),
                DateFormat.getTimeInstance(DateFormat.LONG, Locale.US), DateFormat.getTimeInstance(DateFormat.FULL, Locale.US), DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Locale.US),
                DateFormat.getDateInstance(DateFormat.SHORT, Locale.UK), DateFormat.getTimeInstance(DateFormat.SHORT, Locale.UK), new SimpleDateFormat("yyyy", Locale.US), new SimpleDateFormat("'{'yyyy'}'{", Locale.US),
                new Own(), new Plain("yyyy"), new Plain("MMM d, y") };
        for (Format format : formats) {
            System.out.println("set " + describe(format) + ": " + attempt(() -> {
                MessageFormat m = new MessageFormat("{0} {1}", Locale.US);
                m.setFormat(0, format);
                return m.toPattern() + " | " + m.format(new Object[] { date, 1 });
            }));
        }
        // a style's format changed: its leniency and its zone
        MessageFormat changed = new MessageFormat("{0,date,short} {1,time}", Locale.US);
        ((DateFormat) changed.getFormats()[0]).setLenient(false);
        ((DateFormat) changed.getFormats()[1]).setTimeZone(TimeZone.getTimeZone("GMT+01:00"));
        System.out.println("changed: " + s(changed.toPattern()) + " " + s(changed.format(new Object[] { date, date })));
        MessageFormat copy = (MessageFormat) changed.clone();
        System.out.println("copy: " + copy.equals(changed) + " " + s(copy.toPattern()) + " " + (copy.getFormats()[0] == changed.getFormats()[0]) + " " + copy.hashCode() + " " + s(changed.toString()));
        // the locale set after the pattern
        MessageFormat later = new MessageFormat("{0,date} {0}", Locale.US);
        later.setLocale(Locale.UK);
        System.out.println("later: " + s(later.toPattern()) + " " + s(later.format(new Object[] { date })));
        later.applyPattern("{0,date} {0}");
        System.out.println("applied: " + s(later.toPattern()) + " " + s(later.format(new Object[] { date })));
        later.setLocale(null);
        System.out.println("no locale: " + attempt(() -> later.toPattern()) + " " + attempt(() -> later.format(new Object[] { date })));
        System.out.println("no locale made: " + attempt(() -> new MessageFormat("{0,date}", null).toPattern()) + " " + attempt(() -> new MessageFormat("{0,date,yyyy}", null).toPattern()));
        System.out.println("logged: " + attempt(() -> {
            java.util.logging.LogRecord r = new java.util.logging.LogRecord(java.util.logging.Level.INFO, "at {0} {1,date}");
            r.setParameters(new Object[] { date, date });
            return new java.util.logging.SimpleFormatter().formatMessage(r);
        }));
    }
}
