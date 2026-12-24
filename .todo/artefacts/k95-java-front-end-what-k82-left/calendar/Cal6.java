import java.util.*;

public class Cal6 {

    static String fields(Calendar c) {
        StringBuilder b = new StringBuilder();
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            b.append(c.get(f)).append(' ');
        }
        return b.append(c.getTimeInMillis()).toString();
    }

    static String set(Calendar c) {
        StringBuilder b = new StringBuilder();
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            b.append(c.isSet(f) ? '1' : '0');
        }
        return b.toString();
    }

    static String actual(Calendar c) {
        StringBuilder b = new StringBuilder();
        for (int f = 0; f < Calendar.FIELD_COUNT; f++) {
            b.append(c.getActualMinimum(f)).append('/');
            if (f != Calendar.YEAR && !(f == Calendar.WEEK_OF_MONTH && c.get(Calendar.YEAR) == 1582) && !((f == 3 || f == 4) && c.get(Calendar.ERA) == 0)) {
                b.append(c.getActualMaximum(f));
            }
            b.append(' ');
        }
        return b.toString();
    }

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/London"));
        Locale.setDefault(Locale.US);
        System.out.println("-- hours");
        for (int hour : new int[] {-50, -25, -24, -13, -12, -1, 0, 1, 11, 12, 13, 23, 24, 25, 36, 47, 48, 100}) {
            for (int minute : new int[] {-61, 0, 75}) {
                GregorianCalendar c = new GregorianCalendar(2024, 5, 15, hour, minute, 7);
                String first = c.getTimeInMillis() + "";
                c = new GregorianCalendar(2024, 5, 15, hour, minute);
                c.set(Calendar.HOUR, 3);
                String second = c.getTimeInMillis() + "";
                c = new GregorianCalendar(2024, 5, 15, hour, minute);
                c.set(Calendar.AM_PM, 1);
                System.out.println(hour + ":" + minute + " " + first + " " + second + " " + c.getTimeInMillis());
            }
        }
        System.out.println("-- pending");
        for (int field = 0; field < Calendar.FIELD_COUNT; field++) {
            GregorianCalendar c = new GregorianCalendar(2024, 0, 31);
            c.set(Calendar.MONTH, 1);
            int most = field == Calendar.YEAR ? 0 : c.getActualMaximum(field);
            int least = c.getActualMinimum(field);
            String asked = set(c);
            c.set(Calendar.DAY_OF_MONTH, 1);
            System.out.println(field + " " + least + " " + most + " " + asked + " " + fields(c));
            c = new GregorianCalendar(2024, 0, 31);
            c.getTime();
            c.set(Calendar.MONTH, 1);
            most = field == Calendar.YEAR ? 0 : c.getActualMaximum(field);
            asked = set(c);
            c.set(Calendar.DAY_OF_MONTH, 1);
            System.out.println(field + " " + most + " " + asked + " " + fields(c));
        }
        System.out.println("-- clear");
        for (int field = 0; field < Calendar.FIELD_COUNT; field++) {
            GregorianCalendar c = new GregorianCalendar(2024, 7, 20, 15, 16, 17);
            c.get(Calendar.YEAR);
            c.clear(field);
            String cleared = set(c);
            System.out.println(field + " " + cleared + " " + fields(c));
            c = new GregorianCalendar(2024, 7, 20, 15, 16, 17);
            c.clear(field);
            cleared = set(c);
            System.out.println(field + " " + cleared + " " + fields(c));
            c = new GregorianCalendar(2024, 7, 20, 15, 16, 17);
            c.get(Calendar.YEAR);
            c.set(field, 1);
            c.clear(field);
            cleared = set(c);
            System.out.println(field + " " + cleared + " " + fields(c));
            c = new GregorianCalendar(2024, 7, 20, 15, 16, 17);
            c.get(Calendar.YEAR);
            c.clear(field);
            c.set(field, field == 0 ? 0 : 2);
            System.out.println(field + " " + set(c) + " " + fields(c));
            for (int other = field + 1; other < Calendar.FIELD_COUNT; other++) {
                c = new GregorianCalendar(2024, 7, 20, 15, 16, 17);
                c.get(Calendar.YEAR);
                c.clear(field);
                c.clear(other);
                System.out.println(field + "+" + other + " " + fields(c));
            }
        }
        System.out.println("-- actual");
        Random random = new Random(20261224);
        for (int i = 0; i < 400; i++) {
            int year = i < 150 ? 1583 + random.nextInt(700) : i < 250 ? 1575 + random.nextInt(16) : i < 330 ? random.nextInt(1583) : i < 370 ? -random.nextInt(4000)
                    : 1970 + random.nextInt(60);
            GregorianCalendar c = new GregorianCalendar(year, random.nextInt(12), 1 + random.nextInt(31), random.nextInt(24), random.nextInt(60), random.nextInt(60));
            if (random.nextInt(3) > 0) {
                c.setFirstDayOfWeek(1 + random.nextInt(7));
                c.setMinimalDaysInFirstWeek(1 + random.nextInt(7));
            }
            System.out.println(c.getTimeInMillis() + " " + c.getFirstDayOfWeek() + " " + c.getMinimalDaysInFirstWeek() + " " + actual(c));
        }
        for (int bad : new int[] {-1, 17, 100}) {
            for (int ask = 0; ask < 8; ask++) {
                GregorianCalendar c = new GregorianCalendar(2024, 0, 31);
                try {
                    int answer = switch (ask) {
                        case 0 -> c.getMinimum(bad);
                        case 1 -> c.getMaximum(bad);
                        case 2 -> c.getGreatestMinimum(bad);
                        case 3 -> c.getLeastMaximum(bad);
                        case 4 -> c.getActualMinimum(bad);
                        case 5 -> c.getActualMaximum(bad);
                        case 6 -> c.isSet(bad) ? 1 : 0;
                        default -> {
                            c.clear(bad);
                            yield 0;
                        }
                    };
                    System.out.println(bad + " " + ask + " " + answer);
                }
                catch (RuntimeException e) {
                    System.out.println(bad + " " + ask + " " + e);
                }
            }
        }
    }
}
