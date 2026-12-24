import java.util.*;

@SuppressWarnings("deprecation")
public class Old {

    static String all(Date d) {
        return d.getYear() + " " + d.getMonth() + " " + d.getDate() + " " + d.getDay() + " " + d.getHours() + " " + d.getMinutes() + " " + d.getSeconds() + " "
                + d.getTimezoneOffset() + " " + d.getTime();
    }

    public static void main(String[] args) {
        for (String zone : new String[] {"Europe/London", "Asia/Tokyo", "America/New_York", "Africa/Monrovia", "Asia/Kolkata"}) {
            TimeZone.setDefault(TimeZone.getTimeZone(zone));
            System.out.println("-- " + zone);
            int[][] dates = {{124, 0, 1}, {124, 1, 30}, {123, 13, -4}, {-318, 9, 4}, {-318, 9, 10}, {-318, 9, 15}, {-400, 1, 29}, {0, 0, 1}, {70, 0, 1}, {-1900, 0, 1}, {-2000, 5, 5}, {124, 2, 31}, {124, 9, 27},
                    {224, 11, 31}, {71, 11, 31}, {72, 0, 7}};
            for (int[] d : dates) {
                System.out.println(all(new Date(d[0], d[1], d[2])));
                System.out.println(all(new Date(d[0], d[1], d[2], 1, 30)));
                System.out.println(all(new Date(d[0], d[1], d[2], 25, -61, 3601)));
                System.out.println(Date.UTC(d[0], d[1], d[2], 25, -61, 3601));
            }
            Random random = new Random(7);
            Date d = new Date(1735000000123L);
            for (int i = 0; i < 60; i++) {
                int what = random.nextInt(6);
                int value = random.nextInt(5) == 0 ? random.nextInt(400) - 200 : random.nextInt(24);
                switch (what) {
                    case 0 -> d.setYear(value + 100);
                    case 1 -> d.setMonth(value);
                    case 2 -> d.setDate(value);
                    case 3 -> d.setHours(value);
                    case 4 -> d.setMinutes(value);
                    default -> d.setSeconds(value);
                }
                System.out.println(what + " " + value + " " + all(d));
            }
            for (int i = 0; i < 40; i++) {
                d = new Date(random.nextLong() >> 12 + random.nextInt(20));
                System.out.println(all(d));
            }
        }
        java.sql.Date date = java.sql.Date.valueOf("2024-02-29");
        System.out.println(date.getYear() + " " + date.getMonth() + " " + date.getDate() + " " + date.getDay() + " " + date.getTimezoneOffset());
        java.sql.Time time = java.sql.Time.valueOf("12:34:56");
        System.out.println(time.getHours() + " " + time.getMinutes() + " " + time.getSeconds());
        Runnable[] asks = {date::getHours, date::getMinutes, date::getSeconds, () -> date.setHours(1), () -> date.setMinutes(1), () -> date.setSeconds(1),
                time::getYear, time::getMonth, time::getDay, time::getDate, () -> time.setYear(1), () -> time.setMonth(1), () -> time.setDate(1)};
        for (Runnable ask : asks) {
            try {
                ask.run();
                System.out.println("answered");
            }
            catch (RuntimeException e) {
                System.out.println(e);
            }
        }
        System.out.println(new java.sql.Date(124, 1, 30) + " " + new java.sql.Time(25, 61, 61) + " " + new java.sql.Timestamp(124, 1, 30, 25, 61, 61, 123456789));
        try {
            new java.sql.Timestamp(124, 1, 30, 25, 61, 61, 1000000000);
        }
        catch (IllegalArgumentException e) {
            System.out.println(e);
        }
        for (String tag : new String[] {"en-US", "th", "th-TH", "ja-JP", "ja-JP-u-ca-japanese", "en-US-u-ca-buddhist", "en-u-ca-gregory", "de", "fr-CA"}) {
            Locale locale = Locale.forLanguageTag(tag);
            if (tag.equals("th-TH") || tag.endsWith("japanese") || tag.endsWith("buddhist")) {
                continue;
            }
            Calendar c = Calendar.getInstance(locale);
            System.out.println(tag + " " + (c.getClass() == GregorianCalendar.class) + " " + c.getFirstDayOfWeek() + " " + c.getMinimalDaysInFirstWeek());
        }
        Calendar c = Calendar.getInstance(TimeZone.getTimeZone("Asia/Tokyo"), Locale.GERMANY);
        c.setTimeInMillis(0);
        System.out.println(c.isSet(0) + " " + c.isSet(16) + " " + c.toInstant() + " " + c.getTimeZone().getID() + " " + c.getFirstDayOfWeek());
    }
}
