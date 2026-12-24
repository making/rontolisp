import java.text.*;
import java.util.*;

// What a SimpleDateFormat reads of a text, leniently and not: the instant or null, the
// index and the error index; the words of parse(String)'s refusal.
public class Parse {
    static final SimpleDateFormat ISO = new SimpleDateFormat("G yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US);

    static String shown(Date date) {
        return date == null ? "null" : ISO.format(date);
    }

    static String read(String pattern, String text, Locale locale, boolean lenient, String zone) {
        try {
            SimpleDateFormat f = new SimpleDateFormat(pattern, locale);
            f.setTimeZone(TimeZone.getTimeZone(zone));
            f.setLenient(lenient);
            f.set2DigitYearStart(new Date(-631152000000L)); // 1950-01-01T00:00Z
            ParsePosition pos = new ParsePosition(0);
            Date date = f.parse(text, pos);
            return shown(date) + " @" + pos.getIndex() + "/" + pos.getErrorIndex()
                    + (f.getTimeZone().getID().equals(zone) ? "" : " zone " + f.getTimeZone().getID());
        } catch (RuntimeException e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    static void both(String pattern, String text) {
        both(pattern, text, Locale.US);
    }

    static void both(String pattern, String text, Locale locale) {
        String lenient = read(pattern, text, locale, true, "UTC");
        String strict = read(pattern, text, locale, false, "UTC");
        System.out.println("[" + pattern + "] [" + text + "]" + (locale == Locale.US ? "" : " " + (locale == Locale.ROOT ? "root" : locale)) + " = "
                + lenient + (strict.equals(lenient) ? "" : " | strict " + strict));
    }

    public static void main(String[] args) throws Exception {
        ISO.setTimeZone(TimeZone.getTimeZone("UTC"));
        // numbers: digits, signs, spaces, how many are taken
        for (String text : new String[] {"7", "07", "007", " 7", "  7", "7 ", "+7", "-7", "- 7", "x7", "", " ", "7x", "12", "13", "0", "00", "99",
                "1234567890", "12345678901", "99999999999999999999", "\u0667", "\uff17", "1\u0662", "1,2", "1.5", "0x7"}) {
            both("M", text);
            both("d", text);
            both("y", text);
            both("H", text);
        }
        for (String text : new String[] {"20240714", "2024714", "202407141", "0020240714", "2024-07-14", "20240714123045", "2024071412304",
                "24714", "240714", "1", "12", "123", "1234", "12345", "123456", "1234567", "-20240714", "+20240714", " 20240714", "2024 0714",
                "2024\u00a00714", "20240714 ", "2024\t07\t14"}) {
            both("yyyyMMdd", text);
            both("yyMMdd", text);
            both("yMd", text);
            both("yyyyMMddHHmmss", text);
            both("HHmm", text);
            both("Hmm", text);
            both("HHmmss", text);
            both("yyyy'x'MMdd", text);
        }
        // the year of two digits and of more
        for (String pattern : new String[] {"yy", "y", "yyy", "yyyy", "yyyyy", "yy-MM-dd", "MM/dd/yy", "MM/dd/yyyy", "dd.MM.yy G", "G yy"}) {
            for (String text : new String[] {"49", "50", "51", "00", "99", "5", "05", "005", "123", "2024", "12345", "-1", "-50", "+50", "0",
                    "49-12-31", "50-01-01", "50-06-15", "01/11/12", "05/04/64", "01/02/3", "01/02/003", "01/02/-3", "14.07.24 AD", "14.07.24 BC",
                    "AD 24", "BC 24", "BC 5", "AD 0", "BC 0", "\u0662\u0664", "4\u0669", " 49", "49 "}) {
                both(pattern, text);
            }
        }
        // texts: months, days of the week, the halves of the day, the eras
        for (Locale locale : new Locale[] {Locale.US, Locale.ROOT, Locale.UK, Locale.CANADA}) {
            for (String pattern : new String[] {"M", "MM", "MMM", "MMMM", "MMMMM", "L", "LLL", "LLLL"}) {
                for (String text : new String[] {"Jul", "July", "jul", "JULY", "Ju", "J", "Julyx", "July4", "Sep", "Sept", "September", "Septem",
                        "Ma", "Mar", "May", "Marc", "March", "7", "07", "13", "0", "Juni", " Jul", "Jul "}) {
                    both(pattern, text, locale);
                }
            }
            for (String pattern : new String[] {"E", "EEE", "EEEE", "u"}) {
                for (String text : new String[] {"Sun", "Sunday", "sun", "SUNDAY", "Su", "S", "Sund", "Sundayx", "Mon", "Tue", "Tues", "Tuesday", "Thu",
                        "Thursday", "1", "7", "0", "8", "07", "-1"}) {
                    both(pattern, text, locale);
                }
            }
            for (String pattern : new String[] {"a", "aaaa", "h a", "ha", "K a", "H a", "k a", "a h"}) {
                for (String text : new String[] {"AM", "PM", "am", "pm", "a.m.", "p.m.", "A", "P", "A.M.", "P.M.", "a", "p", "12 AM", "12 PM",
                        "0 AM", "0 PM", "11 PM", "13 PM", "1 pm", "1 p.m.", "1PM", "1 P", "PM 1", "pm 12", "12AM", "7 xm"}) {
                    both(pattern, text, locale);
                }
            }
            for (String pattern : new String[] {"G", "GGGG", "y G", "G y"}) {
                for (String text : new String[] {"AD", "BC", "ad", "bc", "CE", "BCE", "Anno Domini", "Before Christ", "A", "B", "44 BC", "44 AD",
                        "BC 44", "AD 44", "44 BCE", "44 CE", "44 Before Christ", "44 anno domini", "44 A.D.", "44"}) {
                    both(pattern, text, locale);
                }
            }
        }
        // what stands between the fields, and quoted
        String[][] literals = {{"yyyy-MM-dd", "2024-07-14"}, {"yyyy-MM-dd", "2024/07/14"}, {"yyyy-MM-dd", "2024-07-14 rest"}, {"yyyy-MM-dd", "2024-07"},
                {"yyyy-MM-dd", "2024-07-"}, {"yyyy-MM-dd", "2024-07-x"}, {"yyyy-MM-dd", "2024--07-14"}, {"yyyy-MM-dd", "2024 -07-14"},
                {"yyyy-MM-dd", "2024- 07-14"}, {"yyyy MM dd", "2024 07 14"}, {"yyyy MM dd", "2024  07   14"}, {"yyyy MM dd", "20240714"},
                {"yyyy MM dd", "2024\t07\t14"}, {"yyyy MM dd", "2024\u00a007\u00a014"}, {"yyyy  MM", "2024 07"}, {"yyyy  MM", "2024  07"},
                {"yyyy  MM", "2024   07"}, {"yyyy 'a' MM", "2024 a 07"}, {"yyyy 'a' MM", "2024 A 07"}, {"yyyy 'a' MM", "2024  a  07"},
                {"yyyy'T'MM", "2024T07"}, {"yyyy'T'MM", "2024t07"}, {"yyyy'T'MM", "2024 T07"}, {"yyyy''MM", "2024'07"}, {"yyyy''MM", "202407"},
                {"'on' yyyy", "on 2024"}, {"'on' yyyy", "On 2024"}, {"'on' yyyy", "o 2024"}, {"'on' yyyy", "2024"}, {"yyyy 'end'", "2024 end"},
                {"yyyy 'end'", "2024 en"}, {"yyyy 'end'", "2024"}, {"yyyy 'end'", "2024 "}, {"yyyy ", "2024"}, {"yyyy ", "2024 "}, {"yyyy  ", "2024 "},
                {" yyyy", "2024"}, {" yyyy", " 2024"}, {" yyyy", "  2024"}, {"", ""}, {"", "x"}, {"'x'", "x"}, {"'x'", "y"}, {"'x'", ""},
                {"yyyy.MM.dd", "2024.07.14"}, {"yyyy.MM.dd", "2024.7.14"}, {"yyyy.MM.dd", "2024.007.014"}, {"HH:mm", "9:5"}, {"HH:mm", "09:05"},
                {"HH:mm", "9:05:30"}, {"HH:mm", "24:00"}, {"HH:mm", "23:60"}, {"HH:mm", "-1:00"}, {"HH:mm:ss.SSS", "12:30:45.5"},
                {"HH:mm:ss.SSS", "12:30:45.05"}, {"HH:mm:ss.SSS", "12:30:45.1234"}, {"HH:mm:ss.S", "12:30:45.678"}, {"HH:mm:ss.SSS", "12:30:45."},
                {"h:mm a", "12:30 PM"}, {"h:mm a", "12:30 AM"}, {"h:mm a", "0:30 PM"}, {"h:mm a", "13:30 PM"}, {"h:mm a", "13:30 AM"},
                {"h:mm a", "11:30"}, {"h:mm", "13:30"}, {"h:mm", "12:30"}, {"h:mm", "0:30"}, {"K:mm a", "0:30 PM"}, {"K:mm a", "12:30 PM"},
                {"K:mm a", "11:30 AM"}, {"k:mm", "24:30"}, {"k:mm", "0:30"}, {"k:mm", "25:30"}, {"k:mm", "12:30"}, {"H:mm a", "13:30 AM"},
                {"H:mm a", "1:30 PM"}, {"a H:mm", "PM 1:30"}, {"a h:mm", "PM 1:30"},
                {"yyyy-MM-dd", "2024-02-29"}, {"yyyy-MM-dd", "2023-02-29"}, {"yyyy-MM-dd", "2024-02-30"}, {"yyyy-MM-dd", "2024-04-31"},
                {"yyyy-MM-dd", "2024-12-32"}, {"yyyy-MM-dd", "2024-13-01"}, {"yyyy-MM-dd", "2024-00-10"}, {"yyyy-MM-dd", "2024-01-00"},
                {"yyyy-MM-dd", "0000-01-01"}, {"yyyy-MM-dd", "-0001-01-01"}, {"yyyy-MM-dd", "1582-10-04"}, {"yyyy-MM-dd", "1582-10-05"},
                {"yyyy-MM-dd", "1582-10-14"}, {"yyyy-MM-dd", "1582-10-15"}, {"yyyy-MM-dd HH:mm:ss", "2024-07-14 24:00:00"},
                {"yyyy-MM-dd HH:mm:ss", "2024-07-14 23:59:60"}, {"yyyy-MM-dd HH:mm:ss", "2024-07-14 12:30"},
                {"yyyy-DDD", "2024-196"}, {"yyyy-DDD", "2024-366"}, {"yyyy-DDD", "2023-366"}, {"yyyy-DDD", "2024-000"}, {"yyyy-DDD", "2024-1"},
                {"yyyy-MM-dd E", "2024-07-14 Sun"}, {"yyyy-MM-dd E", "2024-07-14 Mon"}, {"E yyyy-MM-dd", "Mon 2024-07-14"},
                {"EEE, d MMM yyyy", "Sun, 14 Jul 2024"}, {"EEE, d MMM yyyy", "Mon, 14 Jul 2024"}, {"EEE, d MMM yyyy", "sunday, 14 july 2024"},
                {"yyyy-MM-dd u", "2024-07-14 7"}, {"yyyy-MM-dd u", "2024-07-14 1"}, {"yyyy-MM-dd u", "2024-07-14 0"}, {"yyyy-MM-dd u", "2024-07-14 8"},
                {"yyyy MM F E", "2024 07 2 Sun"}, {"yyyy MM F E", "2024 07 5 Sun"}, {"yyyy MM W E", "2024 07 3 Sun"}, {"yyyy w E", "2024 29 Sun"},
                {"yyyy w", "2024 29"}, {"yyyy w", "2024 54"}, {"yyyy W", "2024 3"}, {"yyyy F", "2024 2"}, {"yyyy D d", "2024 196 14"},
                {"yyyy MM dd DDD", "2024 07 14 005"}, {"DDD yyyy MM dd", "005 2024 07 14"}, {"M d", "7 14"}, {"d", "14"}, {"E", "Sun"},
                {"HH", "12"}, {"mm", "30"}, {"ss", "45"}, {"SSS", "678"}, {"S", "1234"}, {"s", "3600"}, {"m", "-5"}, {"D", "400"}, {"w", "60"}};
        for (String[] l : literals) {
            both(l[0], l[1]);
        }
        // zones
        for (String pattern : new String[] {"z", "zzzz", "Z", "X", "XX", "XXX", "yyyy-MM-dd HH:mm z", "yyyy-MM-dd HH:mm Z", "yyyy-MM-dd'T'HH:mmX",
                "yyyy-MM-dd'T'HH:mmXXX", "HH:mm zzz", "z HH:mm", "HHmmZ", "HH:mmZ"}) {
            for (String text : new String[] {"GMT", "UTC", "UT", "Z", "z", "gmt", "utc", "Gmt", "GMT+9", "GMT+09", "GMT+9:00", "GMT+09:00", "GMT-08:00",
                    "GMT+0900", "GMT+24:00", "GMT+23:59", "GMT+09:60", "GMT+9:5", "GMT +09:00", "GMT+ 09:00", "gmt+09:00", "UTC+09:00", "+0900",
                    "-0800", "+09:00", "+09", "+9", "+900", "+2400", "+2359", "+0960", "0900", "+09000", "PST", "PDT", "pst", "EST", "JST", "CET",
                    "Pacific Standard Time", "Pacific Daylight Time", "Japan Standard Time", "Coordinated Universal Time", "Greenwich Mean Time",
                    "America/Los_Angeles", "Asia/Tokyo", "GMT+09:00 rest", "+0900rest", "Zrest", "2024-07-14 12:30 GMT", "2024-07-14 12:30 +0900",
                    "2024-07-14 12:30 GMT+09:00", "2024-07-14 12:30 PST", "2024-07-14 12:30 JST", "2024-07-14 12:30 UTC", "2024-07-14 12:30 Z",
                    "2024-07-14T12:30Z", "2024-07-14T12:30+09", "2024-07-14T12:30+0900", "2024-07-14T12:30+09:00", "2024-07-14T12:30-08:00",
                    "2024-07-14T12:30", "12:30 GMT", "12:30 UTC", "GMT 12:30", "1230+0900", "12:30+0900", "12:30-08:00"}) {
                both(pattern, text);
            }
        }
        // the refusal of parse(String), parseObject and what a null is
        for (String[] l : new String[][] {{"yyyy-MM-dd", "2024-07-14"}, {"yyyy-MM-dd", "2024-07"}, {"yyyy-MM-dd", "x"}, {"yyyy-MM-dd", ""},
                {"yyyy-MM-dd", "2024-07-14 rest"}, {"HH:mm", "12:xx"}, {"'a'", "b"}}) {
            SimpleDateFormat f = new SimpleDateFormat(l[0], Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            try {
                System.out.println("parse [" + l[0] + "] [" + l[1] + "] = " + shown(f.parse(l[1])));
            } catch (ParseException e) {
                System.out.println("parse [" + l[0] + "] [" + l[1] + "] = " + e.getClass().getName() + ": " + e.getMessage() + " @" + e.getErrorOffset());
            }
            try {
                System.out.println("parseObject [" + l[0] + "] [" + l[1] + "] = " + shown((Date) f.parseObject(l[1])));
            } catch (ParseException e) {
                System.out.println("parseObject [" + l[0] + "] [" + l[1] + "] = " + e.getClass().getName() + ": " + e.getMessage() + " @" + e.getErrorOffset());
            }
        }
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        for (int from : new int[] {0, 2, 3, 10, 11, -1}) {
            ParsePosition pos = new ParsePosition(from);
            String ended;
            try {
                ended = shown(f.parse("at2024-07-14", pos));
            } catch (RuntimeException e) {
                ended = e.getClass().getName() + ": " + e.getMessage();
            }
            System.out.println("from " + from + ": " + ended + " @" + pos.getIndex() + "/" + pos.getErrorIndex());
        }
        try {
            f.parse(null);
        } catch (Exception e) {
            System.out.println("parse(null): " + e.getClass().getName());
        }
        try {
            f.parse(null, new ParsePosition(0));
        } catch (Exception e) {
            System.out.println("parse(null, pos): " + e.getClass().getName());
        }
        try {
            f.parse("2024-07-14", null);
        } catch (Exception e) {
            System.out.println("parse(text, null): " + e.getClass().getName());
        }
    }
}
