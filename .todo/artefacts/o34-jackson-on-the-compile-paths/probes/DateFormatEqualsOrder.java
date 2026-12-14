// The order DateFormat's equality asks its questions in, told by a calendar whose zone
// is null (Calendar.setTimeZone(null) keeps it): a question answered before the zone's
// ends in false, the zone's in a NullPointerException.
import java.text.DateFormat;
import java.text.FieldPosition;
import java.text.NumberFormat;
import java.text.ParsePosition;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.TimeZone;

public class DateFormatEqualsOrder {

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

    static GregorianCalendar utc() {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        c.setTimeInMillis(0);
        return c;
    }

    static GregorianCalendar noZone() {
        return noZone(utc());
    }

    static GregorianCalendar noZone(GregorianCalendar c) {
        c.setTimeZone(null);
        return c;
    }

    static void ask(String what, Fmt mine, Fmt theirs) {
        try {
            System.out.println(what + ": " + mine.equals(theirs));
        }
        catch (NullPointerException ex) {
            System.out.println(what + ": " + ex);
        }
    }

    public static void main(String[] args) {
        NumberFormat numbers = NumberFormat.getInstance();
        GregorianCalendar c = utc();
        c.setFirstDayOfWeek(Calendar.MONDAY);
        ask("first day differs", new Fmt(noZone(), numbers), new Fmt(noZone(c), numbers));
        c = utc();
        c.setMinimalDaysInFirstWeek(4);
        ask("minimal days differ", new Fmt(noZone(), numbers), new Fmt(noZone(c), numbers));
        c = utc();
        c.setLenient(false);
        ask("lenient differs", new Fmt(noZone(), numbers), new Fmt(noZone(c), numbers));
        ask("number format differs", new Fmt(noZone(), numbers), new Fmt(noZone(), NumberFormat.getIntegerInstance()));
        ask("all the same", new Fmt(noZone(), numbers), new Fmt(noZone(), numbers));
    }

}
