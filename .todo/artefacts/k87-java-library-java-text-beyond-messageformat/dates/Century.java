import java.text.*;
import java.util.*;

// The century a format made now reads a year of two digits in: its first instant beside
// now, by the fields of a calendar (the same but the year, eighty less; the milliseconds
// are the moment the format was made).
public class Century {
    public static void main(String[] args) {
        for (String zone : new String[] {"UTC", "Asia/Tokyo", "America/Los_Angeles"}) {
            TimeZone.setDefault(TimeZone.getTimeZone(zone));
            Calendar now = Calendar.getInstance();
            SimpleDateFormat f = new SimpleDateFormat("yy", Locale.US);
            Calendar start = Calendar.getInstance();
            start.setTime(f.get2DigitYearStart());
            Calendar added = (Calendar) now.clone();
            added.add(Calendar.YEAR, -80);
            Calendar set = (Calendar) now.clone();
            set.set(Calendar.YEAR, now.get(Calendar.YEAR) - 80);
            System.out.println(zone + ": years " + (now.get(Calendar.YEAR) - start.get(Calendar.YEAR)) + ", the same month " + (now.get(Calendar.MONTH) == start.get(Calendar.MONTH))
                    + ", day " + (now.get(Calendar.DAY_OF_MONTH) == start.get(Calendar.DAY_OF_MONTH)) + ", hour " + (now.get(Calendar.HOUR_OF_DAY) == start.get(Calendar.HOUR_OF_DAY))
                    + ", minute " + (Math.abs(now.get(Calendar.MINUTE) - start.get(Calendar.MINUTE)) <= 1) + "; within a second of add " + (Math.abs(added.getTimeInMillis() - start.getTimeInMillis()) < 1000)
                    + " and of set " + (Math.abs(set.getTimeInMillis() - start.getTimeInMillis()) < 1000) + "; the format's own zone " + f.getTimeZone().getID());
        }
    }
}
