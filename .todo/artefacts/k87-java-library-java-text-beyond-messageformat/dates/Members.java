import java.text.*;
import java.util.*;

// DateFormatSymbols, the factories of DateFormat and the members of SimpleDateFormat that
// write and read nothing: what each answers in the five locales, equality, hash codes,
// copies, the refusals' words, a FieldPosition's ends.
public class Members {
    static final Locale[] LOCALES = {Locale.ROOT, Locale.ENGLISH, Locale.US, Locale.UK, Locale.CANADA};

    static String name(Locale locale) {
        return locale == Locale.ROOT ? "root" : locale.toString();
    }

    interface Step {
        Object run() throws Exception;
    }

    static void attempt(String what, Step step) {
        try {
            Object value = step.run();
            System.out.println(what + ": " + (value instanceof Object[] array ? Arrays.deepToString(array) : String.valueOf(value)));
        } catch (Exception e) {
            System.out.println(what + ": " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) throws Exception {
        TimeZone utc = TimeZone.getTimeZone("UTC");
        Date date = new Date(1720960245678L); // 2024-07-14T12:30:45.678Z
        for (Locale locale : LOCALES) {
            DateFormatSymbols s = DateFormatSymbols.getInstance(locale);
            String l = name(locale);
            System.out.println(l + " eras " + Arrays.toString(s.getEras()));
            System.out.println(l + " months " + Arrays.toString(s.getMonths()));
            System.out.println(l + " shortMonths " + Arrays.toString(s.getShortMonths()));
            System.out.println(l + " weekdays " + Arrays.toString(s.getWeekdays()));
            System.out.println(l + " shortWeekdays " + Arrays.toString(s.getShortWeekdays()));
            System.out.println(l + " amPm " + Arrays.toString(s.getAmPmStrings()));
            System.out.println(l + " patternChars " + s.getLocalPatternChars());
            String[][] zones = s.getZoneStrings();
            System.out.println(l + " zoneStrings " + zones.length + " rows of " + zones[0].length + ", first " + Arrays.toString(zones[0]));
            System.out.println(l + " same as new " + s.equals(new DateFormatSymbols(locale)) + ", hash same "
                    + (s.hashCode() == new DateFormatSymbols(locale).hashCode()) + ", instances apart " + (s != DateFormatSymbols.getInstance(locale)));
            // the styles of a date, a time and both
            for (int style = 0; style <= 3; style++) {
                SimpleDateFormat d = (SimpleDateFormat) DateFormat.getDateInstance(style, locale);
                SimpleDateFormat t = (SimpleDateFormat) DateFormat.getTimeInstance(style, locale);
                d.setTimeZone(utc);
                t.setTimeZone(utc);
                System.out.println(l + " date " + style + " [" + d.toPattern() + "] [" + d.format(date) + "]");
                System.out.println(l + " time " + style + " [" + t.toPattern() + "] [" + t.format(date) + "]");
                for (int time = 0; time <= 3; time++) {
                    SimpleDateFormat both = (SimpleDateFormat) DateFormat.getDateTimeInstance(style, time, locale);
                    both.setTimeZone(utc);
                    System.out.println(l + " both " + style + " " + time + " [" + both.toPattern() + "] [" + both.format(date) + "]");
                }
            }
        }
        // the factories of no locale and of no style, their classes, the styles outside
        attempt("getInstance", () -> ((SimpleDateFormat) DateFormat.getInstance()).toPattern());
        attempt("getDateInstance()", () -> ((SimpleDateFormat) DateFormat.getDateInstance()).toPattern());
        attempt("getTimeInstance()", () -> ((SimpleDateFormat) DateFormat.getTimeInstance()).toPattern());
        attempt("getDateTimeInstance()", () -> ((SimpleDateFormat) DateFormat.getDateTimeInstance()).toPattern());
        attempt("getDateInstance(2)", () -> ((SimpleDateFormat) DateFormat.getDateInstance(2)).toPattern());
        attempt("getTimeInstance(3)", () -> ((SimpleDateFormat) DateFormat.getTimeInstance(3)).toPattern());
        attempt("getDateTimeInstance(0, 3)", () -> ((SimpleDateFormat) DateFormat.getDateTimeInstance(0, 3)).toPattern());
        attempt("new SimpleDateFormat()", () -> new SimpleDateFormat().toPattern());
        attempt("class", () -> DateFormat.getDateInstance(1, Locale.US).getClass().getName());
        for (int style : new int[] {-1, 4, 5, 100}) {
            attempt("getDateInstance(" + style + ")", () -> DateFormat.getDateInstance(style, Locale.US));
            attempt("getTimeInstance(" + style + ")", () -> DateFormat.getTimeInstance(style, Locale.US));
            attempt("getDateTimeInstance(" + style + ", 0)", () -> DateFormat.getDateTimeInstance(style, 0, Locale.US));
            attempt("getDateTimeInstance(0, " + style + ")", () -> DateFormat.getDateTimeInstance(0, style, Locale.US));
        }
        attempt("getDateInstance(0, null)", () -> DateFormat.getDateInstance(0, null));
        attempt("available locales", () -> DateFormat.getAvailableLocales().length > 100);
        attempt("available symbols", () -> DateFormatSymbols.getAvailableLocales().length > 100);

        // a format's settings as made
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        attempt("calendar", () -> f.getCalendar().getClass().getName() + " lenient " + f.getCalendar().isLenient() + " week "
                + f.getCalendar().getFirstDayOfWeek() + "/" + f.getCalendar().getMinimalDaysInFirstWeek());
        attempt("calendar of UK", () -> {
            Calendar c = new SimpleDateFormat("yyyy", Locale.UK).getCalendar();
            return c.getFirstDayOfWeek() + "/" + c.getMinimalDaysInFirstWeek();
        });
        attempt("number format", () -> {
            NumberFormat n = f.getNumberFormat();
            return n.getClass().getName() + " [" + ((DecimalFormat) n).toPattern() + "] grouping " + n.isGroupingUsed() + " integer "
                    + n.isParseIntegerOnly() + " digits " + n.getMinimumIntegerDigits() + ".." + n.getMaximumIntegerDigits() + " fraction "
                    + n.getMinimumFractionDigits() + ".." + n.getMaximumFractionDigits();
        });
        attempt("number format the same each time", () -> f.getNumberFormat() == f.getNumberFormat());
        attempt("lenient", () -> f.isLenient());
        attempt("zone is the default's", () -> f.getTimeZone().equals(TimeZone.getDefault()));
        attempt("symbols", () -> f.getDateFormatSymbols().equals(DateFormatSymbols.getInstance(Locale.US)) + " apart "
                + (f.getDateFormatSymbols() != f.getDateFormatSymbols()));
        attempt("century start within a day of 80 years ago", () -> {
            Calendar c = Calendar.getInstance();
            c.add(Calendar.YEAR, -80);
            return Math.abs(f.get2DigitYearStart().getTime() - c.getTimeInMillis()) < 86400000L;
        });
        attempt("toString is Object's", () -> f.toString().startsWith("java.text.SimpleDateFormat@"));
        attempt("hash is the pattern's", () -> f.hashCode() == "yyyy-MM-dd".hashCode());
        attempt("hash of a DateFormat factory's", () -> DateFormat.getDateInstance(1, Locale.US).hashCode()
                == ((SimpleDateFormat) DateFormat.getDateInstance(1, Locale.US)).toPattern().hashCode());

        // equality: the pattern, the symbols, the century, the calendar's parameters, the number format
        SimpleDateFormat a = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        attempt("equal to one made the same", () -> a.equals(new SimpleDateFormat("yyyy-MM-dd", Locale.US)));
        attempt("equal to its copy", () -> a.equals(a.clone()) + " " + (a.clone() != a) + " " + a.clone().getClass().getName());
        attempt("another pattern", () -> a.equals(new SimpleDateFormat("yyyy-MM-d", Locale.US)));
        attempt("of ENGLISH", () -> a.equals(new SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH)));
        attempt("of UK", () -> a.equals(new SimpleDateFormat("yyyy-MM-dd", Locale.UK)));
        attempt("of CANADA", () -> a.equals(new SimpleDateFormat("yyyy-MM-dd", Locale.CANADA)));
        attempt("of ROOT", () -> a.equals(new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)));
        attempt("ENGLISH and ROOT", () -> new SimpleDateFormat("yyyy", Locale.ENGLISH).equals(new SimpleDateFormat("yyyy", Locale.ROOT)));
        attempt("symbols of US and ENGLISH", () -> DateFormatSymbols.getInstance(Locale.US).equals(DateFormatSymbols.getInstance(Locale.ENGLISH)));
        attempt("symbols of US and CANADA", () -> DateFormatSymbols.getInstance(Locale.US).equals(DateFormatSymbols.getInstance(Locale.CANADA)));
        attempt("symbols of US and UK", () -> DateFormatSymbols.getInstance(Locale.US).equals(DateFormatSymbols.getInstance(Locale.UK)));
        attempt("symbols of ROOT and ENGLISH", () -> DateFormatSymbols.getInstance(Locale.ROOT).equals(DateFormatSymbols.getInstance(Locale.ENGLISH)));
        attempt("number formats of US and ENGLISH", () -> new SimpleDateFormat("y", Locale.US).getNumberFormat()
                .equals(new SimpleDateFormat("y", Locale.ENGLISH).getNumberFormat()));
        attempt("number formats of US and UK", () -> new SimpleDateFormat("y", Locale.US).getNumberFormat()
                .equals(new SimpleDateFormat("y", Locale.UK).getNumberFormat()));
        attempt("number formats of US and ROOT", () -> new SimpleDateFormat("y", Locale.US).getNumberFormat()
                .equals(new SimpleDateFormat("y", Locale.ROOT).getNumberFormat()));
        attempt("another zone", () -> {
            SimpleDateFormat b = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            b.setTimeZone(TimeZone.getTimeZone("GMT+09:00"));
            SimpleDateFormat c = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            c.setTimeZone(TimeZone.getTimeZone("GMT+01:00"));
            return b.equals(c);
        });
        attempt("not lenient", () -> {
            SimpleDateFormat b = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            b.setLenient(false);
            return a.equals(b);
        });
        attempt("another century", () -> {
            SimpleDateFormat b = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            b.set2DigitYearStart(new Date(0));
            SimpleDateFormat c = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            c.set2DigitYearStart(new Date(0));
            return a.equals(b) + " " + b.equals(c) + " " + b.get2DigitYearStart().getTime();
        });
        attempt("after writing a date", () -> {
            SimpleDateFormat b = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            b.format(new Date(0));
            return a.equals(b);
        });
        attempt("other symbols", () -> {
            DateFormatSymbols s = DateFormatSymbols.getInstance(Locale.US);
            s.setAmPmStrings(new String[] {"am", "pm"});
            return a.equals(new SimpleDateFormat("yyyy-MM-dd", s)) + " " + new SimpleDateFormat("h a", s).format(new Date(0));
        });
        attempt("equal to null and a text", () -> a.equals(null) + " " + a.equals("yyyy-MM-dd"));
        attempt("a DateFormat factory's equal", () -> DateFormat.getDateInstance(1, Locale.US).equals(DateFormat.getDateInstance(1, Locale.US)));
        attempt("a copy's calendar and symbols apart", () -> {
            SimpleDateFormat b = (SimpleDateFormat) a.clone();
            return (b.getCalendar() != a.getCalendar()) + " " + b.getCalendar().equals(a.getCalendar());
        });

        // the symbols a format holds are copies both ways
        DateFormatSymbols symbols = DateFormatSymbols.getInstance(Locale.US);
        String[] months = symbols.getMonths();
        months[0] = "Changed";
        attempt("months got are a copy", () -> symbols.getMonths()[0]);
        String[] halves = {"x", "y"};
        symbols.setAmPmStrings(halves);
        halves[0] = "z";
        attempt("halves set are a copy", () -> symbols.getAmPmStrings()[0]);
        SimpleDateFormat held = new SimpleDateFormat("h a MMMM", symbols);
        held.setTimeZone(utc);
        symbols.setAmPmStrings(new String[] {"later", "later"});
        attempt("a format's symbols are a copy", () -> held.format(date));
        held.getDateFormatSymbols().setAmPmStrings(new String[] {"got", "got"});
        attempt("the symbols got are a copy", () -> held.format(date));
        DateFormatSymbols set = DateFormatSymbols.getInstance(Locale.US);
        set.setMonths(new String[] {"m1", "m2", "m3", "m4", "m5", "m6", "m7", "m8", "m9", "m10", "m11", "m12", ""});
        set.setShortMonths(new String[] {"s1", "s2", "s3", "s4", "s5", "s6", "s7", "s8", "s9", "s10", "s11", "s12", ""});
        set.setWeekdays(new String[] {"", "w1", "w2", "w3", "w4", "w5", "w6", "w7"});
        set.setShortWeekdays(new String[] {"", "d1", "d2", "d3", "d4", "d5", "d6", "d7"});
        set.setEras(new String[] {"before", "after"});
        held.setDateFormatSymbols(set);
        held.applyPattern("G yyyy MMMM MMM EEEE EEE a LLLL LLL");
        attempt("symbols set", () -> held.format(date));
        attempt("symbols set read", () -> {
            ParsePosition pos = new ParsePosition(0);
            Date read = held.parse("after 2024 m7 s7 w1 d1 got m7 s7", pos);
            return (read == null ? "null" : read.getTime()) + " @" + pos.getIndex() + "/" + pos.getErrorIndex();
        });
        attempt("short arrays", () -> {
            DateFormatSymbols s = DateFormatSymbols.getInstance(Locale.US);
            s.setMonths(new String[] {"only"});
            s.setAmPmStrings(new String[] {});
            s.setEras(new String[] {});
            SimpleDateFormat g = new SimpleDateFormat("MMMM", s);
            g.setTimeZone(utc);
            return g.format(new Date(0)) + "|" + g.format(date);
        });
        attempt("no halves", () -> {
            DateFormatSymbols s = DateFormatSymbols.getInstance(Locale.US);
            s.setAmPmStrings(new String[] {});
            SimpleDateFormat g = new SimpleDateFormat("a", s);
            return g.format(date);
        });
        attempt("no eras", () -> {
            DateFormatSymbols s = DateFormatSymbols.getInstance(Locale.US);
            s.setEras(new String[] {});
            SimpleDateFormat g = new SimpleDateFormat("G", s);
            return "[" + g.format(date) + "]";
        });
        attempt("setLocalPatternChars", () -> {
            DateFormatSymbols s = DateFormatSymbols.getInstance(Locale.US);
            s.setLocalPatternChars("abc");
            return s.getLocalPatternChars();
        });
        attempt("localized pattern", () -> {
            SimpleDateFormat g = new SimpleDateFormat("yyyy-MM-dd HH:mm z", Locale.US);
            g.applyLocalizedPattern("yyyy/MM/dd");
            return g.toLocalizedPattern() + " " + g.toPattern();
        });

        // nulls and the other objects
        attempt("new SimpleDateFormat(null)", () -> new SimpleDateFormat((String) null));
        attempt("new SimpleDateFormat(p, (Locale) null)", () -> new SimpleDateFormat("y", (Locale) null));
        attempt("new SimpleDateFormat(p, (DateFormatSymbols) null)", () -> new SimpleDateFormat("y", (DateFormatSymbols) null));
        attempt("applyPattern(null)", () -> {
            f.applyPattern(null);
            return f.toPattern();
        });
        attempt("setDateFormatSymbols(null)", () -> {
            new SimpleDateFormat("y", Locale.US).setDateFormatSymbols(null);
            return "set";
        });
        attempt("set2DigitYearStart(null)", () -> {
            new SimpleDateFormat("y", Locale.US).set2DigitYearStart(null);
            return "set";
        });
        attempt("format((Date) null)", () -> a.format((Date) null));
        attempt("format((Object) null)", () -> a.format((Object) null));
        attempt("format(text)", () -> a.format("text"));
        attempt("format(Long)", () -> {
            SimpleDateFormat g = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US);
            g.setTimeZone(utc);
            return g.format(Long.valueOf(1720960245678L)) + " " + g.format(Double.valueOf(1.5e12)) + " " + g.format((Object) date);
        });
        attempt("getDateFormatSymbols of symbols(null)", () -> new DateFormatSymbols((Locale) null));
        attempt("getInstance(null)", () -> DateFormatSymbols.getInstance(null));
        attempt("setEras(null)", () -> {
            DateFormatSymbols.getInstance(Locale.US).setEras(null);
            return "set";
        });
        attempt("setMonths(null)", () -> {
            DateFormatSymbols.getInstance(Locale.US).setMonths(null);
            return "set";
        });

        // where a FieldPosition says a field is
        SimpleDateFormat whole = new SimpleDateFormat("G yyyy-MM-dd EEE HH:mm:ss.SSS a hh kk KK D F w W z Z", Locale.US);
        whole.setTimeZone(utc);
        String text = whole.format(date);
        System.out.println("text [" + text + "]");
        for (int field = 0; field <= 17; field++) {
            FieldPosition pos = new FieldPosition(field);
            whole.format(date, new StringBuffer(), pos);
            System.out.println("field " + field + ": " + pos.getBeginIndex() + ".." + pos.getEndIndex());
        }
        SimpleDateFormat twice = new SimpleDateFormat("yyyy yy MM MMM", Locale.US);
        twice.setTimeZone(utc);
        for (int field : new int[] {DateFormat.YEAR_FIELD, DateFormat.MONTH_FIELD, DateFormat.ERA_FIELD}) {
            FieldPosition pos = new FieldPosition(field);
            StringBuffer buffer = new StringBuffer("ab");
            twice.format(date, buffer, pos);
            System.out.println("twice " + field + ": [" + buffer + "] " + pos.getBeginIndex() + ".." + pos.getEndIndex());
        }
        for (DateFormat.Field field : new DateFormat.Field[] {DateFormat.Field.YEAR, DateFormat.Field.MONTH, DateFormat.Field.TIME_ZONE,
                DateFormat.Field.HOUR0, DateFormat.Field.HOUR_OF_DAY0, DateFormat.Field.AM_PM}) {
            FieldPosition pos = new FieldPosition(field);
            whole.format(date, new StringBuffer(), pos);
            System.out.println("attribute " + field + " (" + field.getCalendarField() + "): " + pos.getBeginIndex() + ".." + pos.getEndIndex());
        }
        attempt("format(date, null, pos)", () -> whole.format(date, null, new FieldPosition(0)));
        attempt("format(date, buffer, null)", () -> whole.format(date, new StringBuffer(), null));
    }
}
