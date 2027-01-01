import java.util.*;

// When a calendar asked for the weeks of its week year refuses its day of the week; when an
// instant set again keeps an offset the program set.
public class WeeksAsked {
    public static void main(String[] args) {
        Random r = new Random(5);
        TreeMap<String, Integer> seen = new TreeMap<>();
        TreeMap<String, String> first = new TreeMap<>();
        for (int i = 0; i < 400000; i++) {
            GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
            c.setFirstDayOfWeek(1 + r.nextInt(7));
            c.setMinimalDaysInFirstWeek(1 + r.nextInt(7));
            c.setTimeInMillis((r.nextInt(40000) - 10000) * 86400000L + r.nextInt(86400000));
            boolean cleared = r.nextInt(2) == 0;
            if (cleared) {
                c.clear();
            }
            StringBuilder said = new StringBuilder(cleared ? "cleared" : "");
            int sets = r.nextInt(5);
            for (int s = 0; s < sets; s++) {
                int field = 1 + r.nextInt(11);
                int value = field == 1 ? 1990 + r.nextInt(40) : r.nextInt(14) - 2;
                c.set(field, value);
                said.append(" set(").append(field).append(',').append(value).append(')');
            }
            boolean complete = r.nextInt(3) == 0;
            if (complete) {
                c.getTimeInMillis();
                said.append(" timed");
            }
            boolean got = r.nextInt(3) == 0;
            if (got) {
                c.get(Calendar.YEAR);
                said.append(" got");
            }
            GregorianCalendar raw = (GregorianCalendar) c.clone();
            boolean all = true;
            for (int f = 0; f < 17; f++) {
                all &= raw.isSet(f);
            }
            boolean dowSet = raw.isSet(Calendar.DAY_OF_WEEK);
            GregorianCalendar whole = (GregorianCalendar) c.clone();
            boolean same = whole.getWeekYear() == whole.get(Calendar.YEAR);
            boolean next = whole.getWeekYear() > whole.get(Calendar.YEAR);
            String answer;
            try {
                c.getWeeksInWeekYear();
                answer = "a number";
            } catch (IllegalArgumentException e) {
                answer = "refused";
            }
            String key = (same ? "week year = year" : next ? "week year > year" : "week year < year") + ", " + (all ? "every field set" : dowSet ? "the day of the week set" : "no day of the week") + ": " + answer;
            seen.merge(key, 1, Integer::sum);
            first.putIfAbsent(key, said.toString());
        }
        seen.forEach((k, v) -> System.out.println(k + " x" + v + " e.g. " + first.get(k)));
        // the value refused
        for (int day = -3; day <= 12; day++) {
            GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
            c.clear();
            c.set(2024, Calendar.DECEMBER, 31);
            c.set(Calendar.DAY_OF_WEEK, day);
            c.set(Calendar.DAY_OF_MONTH, 31);
            String said;
            try {
                said = "" + c.getWeeksInWeekYear();
            } catch (IllegalArgumentException e) {
                said = e.toString();
            }
            System.out.println("day of the week " + day + " beside 2024-12-31: " + said);
        }
        // the same instant set again
        for (int way = 0; way < 6; way++) {
            GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("America/New_York"), Locale.US);
            c.clear();
            c.set(2024, Calendar.JULY, 14, 12, 30);
            c.set(Calendar.ZONE_OFFSET, 32400000);
            c.set(Calendar.DST_OFFSET, 0);
            if (way == 1 || way == 2) {
                c.get(Calendar.YEAR);
            }
            long time = c.getTimeInMillis();
            if (way == 3) {
                c.setTimeZone(c.getTimeZone());
                c.get(Calendar.YEAR);
            }
            if (way == 4) {
                c.get(Calendar.YEAR);
                c.setTimeInMillis(time + 1);
            }
            if (way == 5) {
                c.get(Calendar.YEAR);
                c.setTimeZone(TimeZone.getTimeZone("America/New_York"));
            }
            c.setTimeInMillis(time);
            if (way == 2) {
                c.setTimeInMillis(time);
            }
            System.out.println("way " + way + ": " + c.get(Calendar.HOUR_OF_DAY) + " " + c.get(Calendar.ZONE_OFFSET) + "+" + c.get(Calendar.DST_OFFSET));
        }
    }
}
