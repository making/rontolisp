import java.text.*;
import java.util.*;

// The hours 0 as k and h write them, the localized pattern's letters, a null given to
// the symbols' setters, the era and the half of a day past the symbols.
public class Edges4 {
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
        TimeZone utc = TimeZone.getTimeZone("UTC");
        for (String pattern : new String[] {"k kk K KK h hh H HH a"}) {
            SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
            f.setTimeZone(utc);
            for (long hour = 0; hour < 24; hour += 1) {
                System.out.println("hour " + hour + ": " + f.format(new Date(hour * 3600000L)));
            }
        }
        for (String pattern : new String[] {"yyyy", "YYYY", "u", "XXX", "LLL", "GyMdkHmsSEDFwWahKzZ", "b", "'x", "XXXX", "A"}) {
            attempt("applyLocalizedPattern " + pattern, () -> {
                SimpleDateFormat f = new SimpleDateFormat("d", Locale.US);
                f.applyLocalizedPattern(pattern);
                return f.toPattern() + " | " + f.toLocalizedPattern();
            });
        }
        for (String pattern : new String[] {"yyyy-MM-dd", "YYYY u XXX LLL", "'q' ''"}) {
            attempt("toLocalizedPattern " + pattern, () -> new SimpleDateFormat(pattern, Locale.US).toLocalizedPattern());
        }
        attempt("other pattern chars", () -> {
            DateFormatSymbols s = DateFormatSymbols.getInstance(Locale.US);
            s.setLocalPatternChars("ABCDEFGHIJKLMNOPQRS");
            SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm z", s);
            String localized = f.toLocalizedPattern();
            f.applyLocalizedPattern("BBBB CC");
            return localized + " | " + f.toPattern();
        });
        attempt("short pattern chars", () -> {
            DateFormatSymbols s = DateFormatSymbols.getInstance(Locale.US);
            s.setLocalPatternChars("AB");
            SimpleDateFormat f = new SimpleDateFormat("G yyyy MM", s);
            return f.toLocalizedPattern();
        });
        attempt("setLocalPatternChars(null)", () -> {
            DateFormatSymbols.getInstance(Locale.US).setLocalPatternChars(null);
            return "set";
        });
        attempt("setAmPmStrings(null)", () -> {
            DateFormatSymbols.getInstance(Locale.US).setAmPmStrings(null);
            return "set";
        });
        attempt("an era past the symbols", () -> {
            DateFormatSymbols s = DateFormatSymbols.getInstance(Locale.US);
            s.setEras(new String[] {"only"});
            SimpleDateFormat f = new SimpleDateFormat("G", s);
            return "[" + f.format(new Date(0)) + "]";
        });
        attempt("symbols of a null element", () -> {
            DateFormatSymbols s = DateFormatSymbols.getInstance(Locale.US);
            s.setAmPmStrings(new String[] {null, null});
            SimpleDateFormat f = new SimpleDateFormat("a", s);
            return "[" + f.format(new Date(0)) + "]";
        });
        attempt("getDateFormatSymbols after a set array", () -> {
            DateFormatSymbols s = DateFormatSymbols.getInstance(Locale.US);
            String[] halves = {"x", "y"};
            s.setAmPmStrings(halves);
            return s.getAmPmStrings() != halves;
        });
        attempt("hash codes of equal symbols", () -> DateFormatSymbols.getInstance(Locale.US).hashCode() == DateFormatSymbols.getInstance(Locale.ENGLISH).hashCode());
        attempt("symbols equal after the same set", () -> {
            DateFormatSymbols a = DateFormatSymbols.getInstance(Locale.US);
            DateFormatSymbols b = DateFormatSymbols.getInstance(Locale.UK);
            b.setAmPmStrings(a.getAmPmStrings());
            b.setShortMonths(a.getShortMonths());
            return a.equals(b);
        });
        attempt("symbols equal with other pattern chars", () -> {
            DateFormatSymbols a = DateFormatSymbols.getInstance(Locale.US);
            DateFormatSymbols b = DateFormatSymbols.getInstance(Locale.US);
            b.setLocalPatternChars("ABCDEFGHIJKLMNOPQRS");
            return a.equals(b);
        });
        attempt("a copy of symbols", () -> {
            DateFormatSymbols a = DateFormatSymbols.getInstance(Locale.US);
            DateFormatSymbols b = (DateFormatSymbols) a.clone();
            b.setAmPmStrings(new String[] {"x", "y"});
            return a.equals(b) + " " + a.getAmPmStrings()[0] + " " + b.getClass().getName();
        });
    }
}
