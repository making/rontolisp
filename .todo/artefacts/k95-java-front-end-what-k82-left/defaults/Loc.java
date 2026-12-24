import java.text.*;
import java.time.*;
import java.time.format.*;
import java.util.*;

public class Loc {

    static void show(String title) {
        System.out.println("== " + title + ": " + Locale.getDefault() + " " + Locale.getDefault(Locale.Category.DISPLAY) + " "
                + Locale.getDefault(Locale.Category.FORMAT));
        LocalDateTime t = LocalDateTime.of(2020, 9, 6, 15, 4, 5);
        line("format", () -> String.format("%,d %.2f %tB %<tb %<tp", 1234567, 1.5, t));
        line("formatted", () -> "%,.1f %tb".formatted(12345.67, t));
        line("printf", () -> { System.out.printf("%tb %tp ", t, t); return ""; });
        line("formatter", () -> { Formatter f = new Formatter(); f.format("%tb", t); return f.locale() + " " + f; });
        line("pattern", () -> DateTimeFormatter.ofPattern("d MMM uuuu a").format(t));
        line("pattern locale", () -> DateTimeFormatter.ofPattern("d").getLocale());
        line("localized", () -> DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).format(t));
        line("iso locale", () -> DateTimeFormatter.ISO_LOCAL_DATE.getLocale());
        line("builder", () -> new DateTimeFormatterBuilder().appendPattern("MMM").toFormatter().getLocale());
        line("calendar", () -> { Calendar c = Calendar.getInstance(TimeZone.getTimeZone("UTC")); return c.getFirstDayOfWeek() + " " + c.getMinimalDaysInFirstWeek(); });
        line("scanner", () -> new Scanner("x").locale());
        line("message", () -> new MessageFormat("{0,number}").getLocale());
        line("number", () -> NumberFormat.getInstance().format(1234.5) + " " + NumberFormat.getCurrencyInstance().format(1234.5));
        line("decimal", () -> new DecimalFormat("#,##0.00").format(1234.5) + " " + new DecimalFormatSymbols().getLocale());
        line("lower", () -> "TITLE I".toLowerCase() + " " + "title i".toUpperCase());
    }

    interface Act { Object run() throws Exception; }

    static void line(String name, Act act) {
        String text;
        try {
            text = String.valueOf(act.run());
        }
        catch (Exception e) {
            text = e.toString();
        }
        System.out.println(name + ": " + text);
    }

    public static void main(String[] args) {
        show("start");
        Locale.setDefault(Locale.UK);
        show("UK");
        System.out.println(Locale.getDefault() == Locale.UK);
        Locale.setDefault(Locale.Category.FORMAT, Locale.CANADA);
        show("format CANADA");
        Locale.setDefault(Locale.Category.DISPLAY, Locale.ENGLISH);
        show("display ENGLISH");
        Locale.setDefault(Locale.ROOT);
        show("ROOT");
        line("null", () -> { Locale.setDefault(null); return "?"; });
        line("null category", () -> { Locale.setDefault(null, Locale.US); return "?"; });
        line("null of category", () -> { Locale.setDefault(Locale.Category.FORMAT, null); return "?"; });
        line("after", () -> Locale.getDefault() + " " + Locale.getDefault(Locale.Category.FORMAT));
        Locale.setDefault(Locale.forLanguageTag("tr"));
        line("tr", () -> "TITLE I".toLowerCase() + " " + "title i".toUpperCase() + " " + "i".equalsIgnoreCase("I"));
        Locale.setDefault(Locale.Category.FORMAT, Locale.US);
        line("tr display", () -> "TITLE I".toLowerCase() + " " + "title i".toUpperCase() + " " + String.format("%S %d", "i", 5));
        Locale.setDefault(Locale.US);
        show("US");
    }
}
