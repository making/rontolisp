// A calendar made for a zone and a locale: its week against java.time's WeekFields of the
// locale, its class, and the refusals of a missing zone or locale.
import java.time.DayOfWeek;
import java.time.temporal.WeekFields;
import java.util.Calendar;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

public class CalendarLocales {

    static String week(Calendar c) {
        return c.getFirstDayOfWeek() + "/" + c.getMinimalDaysInFirstWeek();
    }

    static String fields(Locale locale) {
        WeekFields w = WeekFields.of(locale);
        return (w.getFirstDayOfWeek().getValue() % 7 + 1) + "/" + w.getMinimalDaysInFirstWeek();
    }

    static void tryIt(String what, java.util.concurrent.Callable<Object> body) {
        try {
            System.out.println(what + ": " + body.call());
        }
        catch (Exception ex) {
            System.out.println(what + ": " + ex);
        }
    }

    public static void main(String[] args) {
        TimeZone utc = TimeZone.getTimeZone("UTC");
        for (Locale locale : new Locale[] { Locale.US, Locale.UK, Locale.GERMANY, Locale.FRANCE, Locale.JAPAN,
                Locale.ROOT, Locale.ENGLISH, Locale.CANADA, Locale.forLanguageTag("ar-SA"),
                Locale.forLanguageTag("en-001"), Locale.forLanguageTag("ja-JP-u-ca-japanese"),
                Locale.forLanguageTag("th-TH"), Locale.forLanguageTag("en-US-u-fw-mon"),
                Locale.forLanguageTag("en-US-u-rg-gbzzzz") }) {
            GregorianCalendar made = new GregorianCalendar(utc, locale);
            Calendar asked = Calendar.getInstance(utc, locale);
            System.out.println(locale.toLanguageTag() + ": made " + week(made) + ", WeekFields " + fields(locale)
                    + ", getInstance " + asked.getClass().getName() + " " + week(asked) + " "
                    + asked.getCalendarType());
        }
        GregorianCalendar plain = new GregorianCalendar(utc);
        System.out.println("zone only: " + week(plain) + " default " + Locale.getDefault().toLanguageTag()
                + " format " + Locale.getDefault(Locale.Category.FORMAT).toLanguageTag());
        Calendar byZone = Calendar.getInstance(utc);
        System.out.println("getInstance(zone): " + byZone.getClass().getName() + " " + week(byZone) + " "
                + byZone.getTimeZone().getID());
        Calendar byLocale = Calendar.getInstance(Locale.UK);
        System.out.println("getInstance(locale): " + byLocale.getClass().getName() + " " + week(byLocale) + " "
                + byLocale.getTimeZone().getID().equals(TimeZone.getDefault().getID()));
        tryIt("made(null zone)", () -> week(new GregorianCalendar(null, Locale.US)));
        tryIt("made(null locale)", () -> week(new GregorianCalendar(utc, null)));
        tryIt("getInstance(null zone)", () -> week(Calendar.getInstance((TimeZone) null)));
        tryIt("getInstance(null locale)", () -> week(Calendar.getInstance((Locale) null)));
        tryIt("getInstance(null, null)", () -> week(Calendar.getInstance(null, null)));
        tryIt("made(locale) only", () -> week(new GregorianCalendar(Locale.UK)));
        long before = System.currentTimeMillis();
        long at = new GregorianCalendar(utc, Locale.UK).getTimeInMillis();
        System.out.println("now: " + (at >= before && at - before < 1000));
        GregorianCalendar uk = new GregorianCalendar(utc, Locale.UK);
        GregorianCalendar us = new GregorianCalendar(utc, Locale.US);
        us.setTimeInMillis(uk.getTimeInMillis());
        System.out.println("equals across week: " + uk.equals(us));
        us.setFirstDayOfWeek(Calendar.MONDAY);
        us.setMinimalDaysInFirstWeek(4);
        System.out.println("equals once the week is set: " + uk.equals(us));
    }

}
