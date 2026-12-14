// What two DateFormats' equality asks of their calendars: the calendars differing in one
// property each, the same number format.
import java.text.DateFormat;
import java.text.FieldPosition;
import java.text.NumberFormat;
import java.text.ParsePosition;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Locale;
import java.util.TimeZone;

public class DateFormatEquals {

    static class Fmt extends DateFormat {

        Fmt(Calendar calendar, NumberFormat numberFormat) {
            this.calendar = calendar;
            this.numberFormat = numberFormat;
        }

        @Override
        public StringBuffer format(Date date, StringBuffer toAppendTo, FieldPosition fieldPosition) {
            return toAppendTo;
        }

        @Override
        public Date parse(String source, ParsePosition pos) {
            return null;
        }

    }

    static class Other extends Fmt {

        Other(Calendar calendar, NumberFormat numberFormat) {
            super(calendar, numberFormat);
        }

    }

    static GregorianCalendar utc() {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        c.setTimeInMillis(0);
        return c;
    }

    public static void main(String[] args) {
        NumberFormat numbers = NumberFormat.getInstance();
        Fmt base = new Fmt(utc(), numbers);
        GregorianCalendar c;
        c = utc();
        c.setLenient(false);
        System.out.println("lenient differs: " + base.equals(new Fmt(c, numbers)));
        c = utc();
        c.setFirstDayOfWeek(Calendar.MONDAY);
        System.out.println("first day differs: " + base.equals(new Fmt(c, numbers)));
        c = utc();
        c.setMinimalDaysInFirstWeek(4);
        System.out.println("minimal days differ: " + base.equals(new Fmt(c, numbers)));
        c = utc();
        c.setGregorianChange(new Date(0));
        System.out.println("gregorian change differs: " + base.equals(new Fmt(c, numbers)));
        c = utc();
        c.set(Calendar.YEAR, 1999);
        System.out.println("a field set: " + base.equals(new Fmt(c, numbers)));
        System.out.println("UTC and GMT: " + base.equals(new Fmt(new GregorianCalendar(TimeZone.getTimeZone("GMT")), numbers)));
        System.out.println("locale UK calendar: "
                + base.equals(new Fmt(new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.UK), numbers)));
        System.out.println("number format copy: " + base.equals(new Fmt(utc(), (NumberFormat) numbers.clone())));
        System.out.println("another subclass: " + base.equals(new Other(utc(), numbers)));
        System.out.println("subclass the other way: " + new Other(utc(), numbers).equals(base));
        System.out.println("hash of another subclass: " + (base.hashCode() == new Other(utc(), numbers).hashCode()));
        Calendar japanese = new Calendar.Builder().setCalendarType("japanese").build();
        japanese.setTimeZone(TimeZone.getTimeZone("UTC"));
        System.out.println("japanese calendar: " + base.equals(new Fmt(japanese, numbers)));
        try {
            System.out.println("null calendar here: " + new Fmt(null, numbers).equals(base));
        }
        catch (NullPointerException ex) {
            System.out.println("null calendar here: " + ex);
        }
        try {
            System.out.println("null calendar there: " + base.equals(new Fmt(null, numbers)));
        }
        catch (NullPointerException ex) {
            System.out.println("null calendar there: " + ex);
        }
        try {
            System.out.println("null number format there: " + base.equals(new Fmt(utc(), null)));
        }
        catch (NullPointerException ex) {
            System.out.println("null number format there: " + ex);
        }
        try {
            System.out.println("null number format here: " + new Fmt(utc(), null).equals(base));
        }
        catch (NullPointerException ex) {
            System.out.println("null number format here: " + ex);
        }
        try {
            System.out.println("another number format, null calendar there: "
                    + base.equals(new Fmt(null, NumberFormat.getIntegerInstance())));
        }
        catch (NullPointerException ex) {
            System.out.println("another number format, null calendar there: " + ex);
        }
        System.out.println("equals(null): " + base.equals(null));
        try {
            System.out.println("no fields, equals(null): " + new Fmt(null, null).equals(null));
        }
        catch (NullPointerException ex) {
            System.out.println("no fields, equals(null): " + ex);
        }
    }

}
