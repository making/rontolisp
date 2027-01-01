import java.text.*;
import java.util.*;

// The instant a new format's calendar is at.
public class CalendarOfFormat {
    public static void main(String[] args) {
        for (String pattern : new String[] {"yyyy-MM-dd", "yy", "HH:mm"}) {
            SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
            Calendar c = f.getCalendar();
            long now = System.currentTimeMillis();
            Calendar was = new GregorianCalendar();
            was.setTimeInMillis(now);
            was.add(Calendar.YEAR, -80);
            System.out.println(pattern + ": " + (Math.abs(c.getTimeInMillis() - was.getTimeInMillis()) < 10000 ? "eighty years before now" : Math.abs(c.getTimeInMillis() - now) < 10000 ? "now" : "" + c.getTimeInMillis())
                    + " " + (Math.abs(f.get2DigitYearStart().getTime() - was.getTimeInMillis()) < 10000));
        }
    }
}
