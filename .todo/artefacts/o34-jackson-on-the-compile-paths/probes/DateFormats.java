// What java.text.DateFormat itself answers, through a subclass of the probe's own that
// formats and parses nothing of a calendar: the constants, the shared format and parse
// methods, the calendar's questions, equality, the hash code and a copy.
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.text.DateFormat;
import java.text.FieldPosition;
import java.text.NumberFormat;
import java.text.ParseException;
import java.text.ParsePosition;
import java.util.Calendar;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.TimeZone;

public class DateFormats {

    static class Fmt extends DateFormat {

        Fmt() {
        }

        Fmt(Calendar calendar, NumberFormat numberFormat) {
            this.calendar = calendar;
            this.numberFormat = numberFormat;
        }

        @Override
        public StringBuffer format(Date date, StringBuffer toAppendTo, FieldPosition fieldPosition) {
            fieldPosition.setBeginIndex(1);
            return toAppendTo.append("D").append(date.getTime());
        }

        @Override
        public Date parse(String source, ParsePosition pos) {
            if (source.startsWith("ok", pos.getIndex())) {
                pos.setIndex(pos.getIndex() + 2);
                return new Date(7);
            }
            pos.setErrorIndex(pos.getIndex() + 1);
            return null;
        }

    }

    static void show(String what, Object value) {
        System.out.println(what + ": " + value);
    }

    static void tryIt(String what, java.util.concurrent.Callable<Object> body) {
        try {
            show(what, body.call());
        }
        catch (ParseException ex) {
            show(what, ex + " offset " + ex.getErrorOffset());
        }
        catch (Exception ex) {
            show(what, ex);
        }
    }

    public static void main(String[] args) throws Exception {
        for (Field field : DateFormat.class.getDeclaredFields()) {
            int m = field.getModifiers();
            if (!Modifier.isPublic(m) && !Modifier.isProtected(m)) {
                continue;
            }
            show(Modifier.toString(m) + " " + field.getType().getName() + " " + field.getName(),
                    Modifier.isStatic(m) ? field.get(null) : "-");
        }
        Fmt bare = new Fmt();
        show("calendar", bare.getCalendar());
        show("numberFormat", bare.getNumberFormat());
        tryIt("format(Date)", () -> bare.format(new Date(5)));
        tryIt("format(Long)", () -> bare.format(Long.valueOf(5)));
        tryIt("format(Integer)", () -> bare.format(Integer.valueOf(6)));
        tryIt("format(Double)", () -> bare.format(Double.valueOf(6.9)));
        tryIt("format(String)", () -> bare.format("x"));
        tryIt("format(null)", () -> bare.format((Object) null));
        FieldPosition position = new FieldPosition(0);
        tryIt("format(Object,..)", () -> bare.format((Object) new Date(8), new StringBuffer("<"), position) + " "
                + position.getBeginIndex());
        tryIt("parse(ok)", () -> bare.parse("ok!").getTime());
        tryIt("parse(bad)", () -> bare.parse("bad"));
        tryIt("parse(null)", () -> bare.parse(null));
        ParsePosition at = new ParsePosition(1);
        tryIt("parseObject(xok)", () -> ((Date) bare.parseObject("xok", at)).getTime() + " " + at);
        tryIt("parseObject(String bad)", () -> bare.parseObject("nope"));
        tryIt("getTimeZone no calendar", () -> bare.getTimeZone());
        tryIt("isLenient no calendar", () -> bare.isLenient());
        tryIt("hashCode no number format", () -> bare.hashCode());
        tryIt("equals self no fields", () -> bare.equals(bare));
        tryIt("equals other no fields", () -> bare.equals(new Fmt()));
        tryIt("clone no fields", () -> bare.clone() != bare);
        Calendar utc = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        NumberFormat numbers = NumberFormat.getInstance();
        Fmt full = new Fmt(utc, numbers);
        show("hashCode == numberFormat's", full.hashCode() == numbers.hashCode());
        show("hashCode", full.hashCode());
        show("equals self", full.equals(full));
        show("equals same fields", full.equals(new Fmt(utc, numbers)));
        show("equals copies of the fields",
                full.equals(new Fmt((Calendar) utc.clone(), (NumberFormat) numbers.clone())));
        Calendar other = new GregorianCalendar(TimeZone.getTimeZone("UTC"));
        other.setTimeInMillis(utc.getTimeInMillis() + 1000);
        show("equals another instant", full.equals(new Fmt(other, numbers)));
        show("equals another zone",
                full.equals(new Fmt(new GregorianCalendar(TimeZone.getTimeZone("Asia/Tokyo")), numbers)));
        show("equals another number format", full.equals(new Fmt(utc, NumberFormat.getIntegerInstance())));
        show("equals a String", full.equals("x"));
        Fmt copy = (Fmt) full.clone();
        show("clone class", copy.getClass().getName());
        show("clone calendar same", copy.getCalendar() == full.getCalendar());
        show("clone calendar equal", copy.getCalendar().equals(full.getCalendar()));
        show("clone number format same", copy.getNumberFormat() == full.getNumberFormat());
        show("clone number format equal", copy.getNumberFormat().equals(full.getNumberFormat()));
        show("clone equal", copy.equals(full));
        full.setTimeZone(TimeZone.getTimeZone("Asia/Tokyo"));
        show("setTimeZone, calendar's", utc.getTimeZone().getID());
        show("getTimeZone", full.getTimeZone().getID());
        show("isLenient", full.isLenient());
        full.setLenient(false);
        show("setLenient(false), calendar's", utc.isLenient());
        show("isLenient", full.isLenient());
        full.setCalendar(other);
        show("setCalendar", full.getCalendar() == other);
        tryIt("setCalendar(null)", () -> {
            full.setCalendar(null);
            return full.getCalendar();
        });
        tryIt("setNumberFormat(null)", () -> {
            full.setNumberFormat(null);
            return full.getNumberFormat();
        });
        tryIt("setTimeZone(null)", () -> {
            Fmt f = new Fmt(new GregorianCalendar(TimeZone.getTimeZone("UTC")), numbers);
            f.setTimeZone(null);
            return f.getTimeZone();
        });
        show("toString is Object's", bare.toString().startsWith(Fmt.class.getName() + "@"));
        show("superclass", DateFormat.class.getSuperclass().getName());
        show("modifiers", Modifier.toString(DateFormat.class.getModifiers()));
    }

}
