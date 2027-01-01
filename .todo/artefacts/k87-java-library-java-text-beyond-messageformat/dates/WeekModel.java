import java.util.*;

// A week date against the same three fields set: where setWeekDate names another instant
// than YEAR, WEEK_OF_YEAR and DAY_OF_WEEK set do, by what was set before.
public class WeekModel {
    static String state(GregorianCalendar c) {
        StringBuilder s = new StringBuilder();
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            s.append(c.isSet(f) ? '1' : '0');
        }
        return s.toString();
    }

    public static void main(String[] args) {
        Random r = new Random(7);
        String[] zones = {"UTC", "America/Los_Angeles", "Asia/Tokyo", "Europe/London", "GMT+05:30"};
        int shown = 0;
        int differ = 0;
        int total = 0;
        Map<String, Integer> kinds = new TreeMap<>();
        for (int i = 0; i < 400000; i++) {
            GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zones[r.nextInt(zones.length)]), Locale.US);
            c.setFirstDayOfWeek(1 + r.nextInt(7));
            c.setMinimalDaysInFirstWeek(1 + r.nextInt(7));
            int range = r.nextInt(3);
            long day = range == 0 ? -141427 + r.nextInt(1200) - 600 : range == 1 ? r.nextInt(40000) - 20000 : -719164 + r.nextInt(3000) - 1500;
            c.setTimeInMillis(day * 86400000L + r.nextInt(86400000));
            StringBuilder said = new StringBuilder();
            said.append(c.getTimeZone().getID()).append(' ').append(c.getFirstDayOfWeek()).append('/').append(c.getMinimalDaysInFirstWeek()).append(" at ").append(c.getTimeInMillis());
            if (r.nextInt(3) == 0) {
                c.clear();
                said.append(" cleared");
            }
            int sets = r.nextInt(4);
            for (int s = 0; s < sets; s++) {
                int field = r.nextInt(17);
                int value = field == 0 ? r.nextInt(2) : field == 1 ? r.nextInt(5) - 2 + (r.nextInt(3) == 0 ? 2020 : 0) : field == 15 || field == 16 ? (r.nextInt(27) - 13) * 3600000 : r.nextInt(60) - 15;
                c.set(field, value);
                said.append(" set(").append(field).append(',').append(value).append(')');
            }
            int year = range == 0 ? 1580 + r.nextInt(5) : range == 1 ? 1900 + r.nextInt(200) : r.nextInt(7) - 3;
            int week = r.nextInt(4) == 0 ? r.nextInt(200) - 100 : 1 + r.nextInt(53);
            int dow = 1 + r.nextInt(7);
            GregorianCalendar model = (GregorianCalendar) c.clone();
            GregorianCalendar real = (GregorianCalendar) c.clone();
            model.set(Calendar.YEAR, year);
            model.set(Calendar.WEEK_OF_YEAR, week);
            model.set(Calendar.DAY_OF_WEEK, dow);
            real.setWeekDate(year, week, dow);
            total++;
            if (model.getTimeInMillis() != real.getTimeInMillis()) {
                differ++;
                GregorianCalendar done = (GregorianCalendar) c.clone();
                done.getTimeInMillis();
                int era = done.get(Calendar.ERA);
                GregorianCalendar with = (GregorianCalendar) c.clone();
                with.set(Calendar.ERA, era);
                with.set(Calendar.YEAR, year);
                with.set(Calendar.WEEK_OF_YEAR, week);
                with.set(Calendar.DAY_OF_WEEK, dow);
                String kind = "range " + range + " era " + era + (with.getTimeInMillis() == real.getTimeInMillis() ? " by the computed era" : " else " + (real.getTimeInMillis() - with.getTimeInMillis()) / 3600000.0 + " h");
                kinds.merge(kind, 1, Integer::sum);
                if (with.getTimeInMillis() != real.getTimeInMillis() && shown++ < 60) {
                    System.out.println(said + " week date " + year + "-W" + week + "-" + dow + ": " + real.getTimeInMillis() + " set " + model.getTimeInMillis()
                            + " with the computed era " + with.getTimeInMillis() + " off " + (real.getTimeInMillis() - with.getTimeInMillis()) / 3600000.0 + " h");
                }
            }
        }
        System.out.println("total " + total + " differ " + differ);
        kinds.forEach((k, v) -> System.out.println(k + ": " + v));
    }
}
