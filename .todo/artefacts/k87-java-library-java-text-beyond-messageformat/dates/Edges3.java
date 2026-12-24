import java.text.*;
import java.util.*;

// Which of a pattern's refusals is the one reported; spaces before a zone; a week year
// read and what a calendar of no week dates makes of Y; the changed week-year formula.
public class Edges3 {
    static String attempt(String pattern) {
        try {
            return "[" + new SimpleDateFormat(pattern, Locale.US).toPattern() + "]";
        } catch (Exception e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    static String read(String pattern, String text) {
        SimpleDateFormat f = new SimpleDateFormat(pattern, Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        ParsePosition pos = new ParsePosition(0);
        Date date = f.parse(text, pos);
        return "[" + pattern + "] [" + text + "] = " + (date == null ? "null" : date.getTime()) + " @" + pos.getIndex() + "/" + pos.getErrorIndex();
    }

    public static void main(String[] args) {
        for (String pattern : new String[] {"b'", "'b", "XXXX'", "XXXXb", "bXXXX", "''b", "yyyy'", "b c", "XXXX XXXXX", "'XXXX'", "XXX'XXXX", "é", "yé"}) {
            System.out.println("pattern [" + pattern + "]: " + attempt(pattern));
        }
        SimpleDateFormat f = new SimpleDateFormat("yyyy", Locale.US);
        try {
            f.applyPattern("b");
        } catch (Exception e) {
            System.out.println("applyPattern: " + e.getMessage() + ", kept [" + f.toPattern() + "]");
        }
        try {
            f.applyLocalizedPattern("b");
        } catch (Exception e) {
            System.out.println("applyLocalizedPattern: " + e.getMessage() + ", kept [" + f.toPattern() + "]");
        }
        for (String[] r : new String[][] {{"z", " GMT"}, {"z", "\tGMT+09:00"}, {"z", " UTC"}, {"Z", " +0900"}, {"X", " +09"}, {"X", " Z"}, {"HH z", "12  GMT"},
                {"HH Z", "12  +0900"}, {"HH X", "12  +09"}, {"HH z", "12  UTC"}, {"a", " PM"}, {"G", " AD"}, {"E", " Sun"}, {"z", "GMT"}, {"z", "GMTx"},
                {"z", "GMT+"}, {"z", "GMT-"}, {"z", "GMT+x"}, {"z", "+"}, {"z", "-"}, {"Z", "+"}, {"X", "+"}, {"X", "-"}, {"XX", "+0"}, {"XXX", "+09:"},
                {"XXX", "+09:3"}, {"XXX", "+09:60"}, {"XXX", "+24:00"}, {"XX", "+2400"}, {"XX", "+2360"}, {"X", "+24"}, {"X", "+23"}, {"X", "+\u0660\u0669"},
                {"Z", "+\u0660\u0669\u0660\u0660"}, {"z", "GMT+\u0660\u0669:\u0660\u0660"}, {"z", "UTCx"}, {"z", "UT"}, {"z", "U"}, {"z", ""},
                {"yyyyMMddz", "20240714GMT"}, {"yyyyMMddZ", "20240714+0900"}, {"HHmmX", "1230+09"}, {"HHmmX", "1230Z"}, {"dMMM", "14Jul"}, {"dMMMy", "14Jul2024"},
                {"MMMd", "Jul14"}, {"yyyyMMM", "2024Jul"}, {"yyyyMMMdd", "2024Jul14"}, {"MMdd", "0714"}, {"MMMMdd", "July14"}, {"Hmmss", "93045"},
                {"hmma", "930PM"}, {"hhmma", "0930PM"}, {"yyyyG", "2024AD"}, {"yyyyE", "2024Sun"}, {"ddE", "14Sun"}, {"HHa", "09PM"}, {"yyyyu", "20247"},
                {"yyyyDDD", "2024196"}, {"yyyyww", "202429"}, {"SSSss", "67845"}, {"ssSSS", "45678"}, {"sS", "45678"}}) {
            System.out.println(read(r[0], r[1]));
        }
        // a week year read: alone, with a week, with a day; what stands beside it
        for (String[] r : new String[][] {{"YYYY", "2024"}, {"YY", "24"}, {"YYYY ww", "2024 29"}, {"YYYY ww u", "2024 29 7"}, {"YYYY-MM-dd", "2024-07-14"},
                {"yyyy YYYY", "2023 2024"}, {"YYYY yyyy", "2024 2023"}, {"YYYY ww", "2024 54"}, {"YYYY ww", "2024 0"}, {"YYYY", "-5"}, {"YY", "5"}}) {
            System.out.println("week year " + read(r[0], r[1]));
            SimpleDateFormat strict = new SimpleDateFormat(r[0], Locale.US);
            strict.setTimeZone(TimeZone.getTimeZone("UTC"));
            strict.setLenient(false);
            ParsePosition pos = new ParsePosition(0);
            Date date = strict.parse(r[1], pos);
            System.out.println("  strict = " + (date == null ? "null" : date.getTime()) + " @" + pos.getIndex() + "/" + pos.getErrorIndex());
        }
        int checked = 0;
        int differ = 0;
        for (int[] pair : new int[][] {{1, 1}, {2, 4}, {7, 7}, {4, 3}, {1, 7}, {2, 1}, {5, 4}, {3, 2}, {6, 6}, {7, 1}, {1, 4}}) {
            GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
            c.setFirstDayOfWeek(pair[0]);
            c.setMinimalDaysInFirstWeek(pair[1]);
            for (long day = -719162; day <= 2932896; day++) { // 0001-01-01 .. 9999-12-31
                c.setTimeInMillis(day * 86400000L);
                int year = c.get(Calendar.YEAR);
                int week = c.get(Calendar.WEEK_OF_YEAR);
                int month = c.get(Calendar.MONTH);
                int expected = week == 1 && month == Calendar.DECEMBER ? year + 1 : week > 6 && month == Calendar.JANUARY ? year - 1 : year;
                checked++;
                if (c.get(Calendar.ERA) != GregorianCalendar.AD || expected != c.getWeekYear()) {
                    if (differ++ < 20) {
                        System.out.println("week year differs at day " + day + " pair " + pair[0] + "/" + pair[1] + ": " + c.getWeekYear() + " not " + expected
                                + " (year " + year + " month " + month + " week " + week + ")");
                    }
                }
            }
        }
        System.out.println("week years of the years 1 to 9999 checked " + checked + ", differ " + differ);
    }
}
