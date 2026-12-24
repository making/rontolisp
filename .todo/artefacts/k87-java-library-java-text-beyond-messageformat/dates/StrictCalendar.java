import java.util.*;

// A GregorianCalendar that is not lenient: which values of which fields it refuses, when,
// in which words, and what it is left as.
public class StrictCalendar {
    static final String[] NAMES = {"ERA", "YEAR", "MONTH", "WEEK_OF_YEAR", "WEEK_OF_MONTH", "DAY_OF_MONTH", "DAY_OF_YEAR",
            "DAY_OF_WEEK", "DAY_OF_WEEK_IN_MONTH", "AM_PM", "HOUR", "HOUR_OF_DAY", "MINUTE", "SECOND", "MILLISECOND", "ZONE_OFFSET",
            "DST_OFFSET"};

    static GregorianCalendar fresh(String zone) {
        GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone(zone), Locale.US);
        c.clear();
        c.setLenient(false);
        return c;
    }

    static String ended(Calendar c) {
        try {
            return String.valueOf(c.getTimeInMillis());
        } catch (RuntimeException e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    static String sets(String zone, int... pairs) {
        GregorianCalendar c = fresh(zone);
        StringBuilder what = new StringBuilder();
        for (int i = 0; i < pairs.length; i += 2) {
            c.set(pairs[i], pairs[i + 1]);
            what.append(NAMES[pairs[i]]).append('=').append(pairs[i + 1]).append(' ');
        }
        return what + "-> " + ended(c);
    }

    public static void main(String[] args) {
        GregorianCalendar plain = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
        System.out.println("lenient at first: " + plain.isLenient());
        plain.setLenient(false);
        System.out.println("then: " + plain.isLenient());
        // each field alone in a cleared calendar, about the ends of its range
        for (int field = 0; field < Calendar.FIELD_COUNT; field++) {
            int min = plain.getMinimum(field);
            int max = plain.getMaximum(field);
            int greatest = plain.getGreatestMinimum(field);
            int least = plain.getLeastMaximum(field);
            System.out.println(NAMES[field] + " range " + min + ".." + max + " (" + greatest + ", " + least + ")");
            TreeSet<Integer> values = new TreeSet<>(List.of(min - 2, min - 1, min, min + 1, least - 1, least, least + 1, max - 1, max));
            if (max < Integer.MAX_VALUE) {
                values.add(max + 1);
            }
            values.add(0);
            values.add(-1);
            values.add(1);
            for (int value : values) {
                System.out.println("  " + sets("UTC", field, value));
            }
        }
        // fields that do not agree, and ones that do
        int Y = Calendar.YEAR, M = Calendar.MONTH, D = Calendar.DAY_OF_MONTH, DY = Calendar.DAY_OF_YEAR, DW = Calendar.DAY_OF_WEEK,
                WY = Calendar.WEEK_OF_YEAR, WM = Calendar.WEEK_OF_MONTH, DWM = Calendar.DAY_OF_WEEK_IN_MONTH, AP = Calendar.AM_PM,
                H = Calendar.HOUR, HD = Calendar.HOUR_OF_DAY, MI = Calendar.MINUTE, S = Calendar.SECOND, MS = Calendar.MILLISECOND,
                ZO = Calendar.ZONE_OFFSET, DO = Calendar.DST_OFFSET, E = Calendar.ERA;
        int[][] cases = {{Y, 2024, M, 1, D, 29}, {Y, 2024, M, 1, D, 30}, {Y, 2023, M, 1, D, 29}, {Y, 2024, M, 3, D, 31}, {Y, 2024, M, 3, D, 30},
                {Y, 2024, M, 6, D, 14, DW, 1}, {Y, 2024, M, 6, D, 14, DW, 2}, {DW, 2, Y, 2024, M, 6, D, 14}, {Y, 2024, M, 6, D, 14, DY, 196},
                {Y, 2024, M, 6, D, 14, DY, 5}, {DY, 5, Y, 2024, M, 6, D, 14}, {Y, 2024, DY, 366}, {Y, 2023, DY, 366}, {Y, 2024, M, 6, D, 14, WY, 29},
                {Y, 2024, M, 6, D, 14, WY, 30}, {Y, 2024, WY, 29, DW, 1}, {Y, 2024, WY, 53, DW, 1}, {Y, 2024, WY, 54, DW, 1},
                {Y, 2024, M, 6, WM, 3, DW, 1}, {Y, 2024, M, 6, WM, 6, DW, 1}, {Y, 2024, M, 6, WM, 0, DW, 1}, {Y, 2024, M, 6, DWM, 2, DW, 1},
                {Y, 2024, M, 6, DWM, 5, DW, 1}, {Y, 2024, M, 6, DWM, -1, DW, 1}, {Y, 2024, M, 6, DWM, 0, DW, 1}, {Y, 2024, M, 6, DWM, 6, DW, 1},
                {HD, 13, AP, 0}, {HD, 13, AP, 1}, {AP, 0, HD, 13}, {H, 1, AP, 1}, {H, 11, AP, 1, HD, 23}, {H, 11, AP, 1, HD, 22}, {HD, 23, H, 10},
                {HD, 23, H, 11}, {H, 0}, {H, 11}, {H, 12}, {HD, 0}, {HD, 23}, {HD, 24}, {MI, 59}, {MI, 60}, {S, 59}, {S, 60}, {MS, 999},
                {MS, 1000}, {E, 0, Y, 1}, {E, 0, Y, 0}, {E, 1, Y, 0}, {E, 2}, {E, -1}, {Y, 1582, M, 9, D, 4}, {Y, 1582, M, 9, D, 5},
                {Y, 1582, M, 9, D, 14}, {Y, 1582, M, 9, D, 15}, {Y, 1582, DY, 355}, {Y, 1582, DY, 356}, {ZO, 0}, {ZO, 3600000},
                {ZO, 50400000}, {ZO, 50400001}, {ZO, -46800000}, {ZO, -46800001}, {DO, 0}, {DO, 3600000}, {DO, 7200000}, {DO, 7200001},
                {DO, -1}, {Y, 2024, M, 6, D, 14, ZO, 32400000}, {Y, 2024, M, 6, D, 14, DO, 0}, {Y, 2024, M, 6, D, 14, DO, 3600000},
                {Y, 2024, M, 0, D, 14, DO, 3600000}, {Y, 2024, M, 0, D, 14, DO, 0}, {Y, 2024, M, 2, D, 10, HD, 2, MI, 30},
                {Y, 2024, M, 10, D, 3, HD, 1, MI, 30}, {Y, 292278994}, {Y, 292278995}, {Y, 292269055, E, 0}, {Y, 292269056, E, 0}};
        for (String zone : new String[] {"UTC", "America/Los_Angeles"}) {
            for (int[] pairs : cases) {
                System.out.println(zone + " " + sets(zone, pairs));
            }
        }
        // an instant set, then a field: which fields are checked against the computed ones
        for (int[] pairs : new int[][] {{D, 31}, {D, 30}, {D, 32}, {M, 1}, {M, 12}, {DW, 3}, {DW, 2}, {DY, 100}, {HD, 5}, {H, 5}, {AP, 1}, {AP, 0},
                {Y, 2023}, {WY, 10}, {WM, 2}, {DWM, 2}, {E, 0}, {MI, 61}, {ZO, 3600000}, {DO, 3600000}}) {
            GregorianCalendar c = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
            c.setLenient(false);
            c.setTimeInMillis(1714567890123L); // 2024-05-01T12:51:30.123Z, a Wednesday
            c.set(pairs[0], pairs[1]);
            String first = ended(c);
            String second = ended(c);
            String got;
            try {
                got = String.valueOf(c.get(pairs[0]));
            } catch (RuntimeException e) {
                got = e.getClass().getName() + ": " + e.getMessage();
            }
            c.setLenient(true);
            System.out.println("after an instant " + NAMES[pairs[0]] + "=" + pairs[1] + " -> " + first + " | again " + second + " | get " + got
                    + " | lenient " + ended(c));
        }
        // when it is refused: a set, a get, add, roll, getActualMaximum, equals, toInstant, clone
        GregorianCalendar c = fresh("UTC");
        c.set(Y, 2024);
        c.set(M, 12);
        System.out.println("set alone is no refusal");
        for (String what : new String[] {"get", "getTime", "add", "roll", "getActualMaximum", "getActualMinimum", "toInstant", "equals", "hashCode",
                "compareTo", "before", "clone", "toZonedDateTime", "isSet", "getTimeZone", "setTimeZone", "set", "clear(field)"}) {
            GregorianCalendar d = fresh("UTC");
            d.set(Y, 2024);
            d.set(M, 12);
            String ended;
            try {
                switch (what) {
                    case "get" -> ended = String.valueOf(d.get(Y));
                    case "getTime" -> ended = String.valueOf(d.getTime().getTime());
                    case "add" -> {
                        d.add(D, 1);
                        ended = "added";
                    }
                    case "roll" -> {
                        d.roll(D, 1);
                        ended = "rolled";
                    }
                    case "getActualMaximum" -> ended = String.valueOf(d.getActualMaximum(D));
                    case "getActualMinimum" -> ended = String.valueOf(d.getActualMinimum(D));
                    case "toInstant" -> ended = String.valueOf(d.toInstant());
                    case "equals" -> ended = String.valueOf(d.equals(fresh("UTC")));
                    case "hashCode" -> ended = "hash " + (d.hashCode() != 0);
                    case "compareTo" -> ended = String.valueOf(d.compareTo(plain));
                    case "before" -> ended = String.valueOf(d.before(plain));
                    case "clone" -> ended = "cloned " + (((Calendar) d.clone()).isLenient());
                    case "toZonedDateTime" -> ended = String.valueOf(d.toZonedDateTime());
                    case "isSet" -> ended = String.valueOf(d.isSet(M));
                    case "getTimeZone" -> ended = d.getTimeZone().getID();
                    case "setTimeZone" -> {
                        d.setTimeZone(TimeZone.getTimeZone("GMT"));
                        ended = "zone set";
                    }
                    case "set" -> {
                        d.set(M, 11);
                        ended = "set, then " + ended(d);
                    }
                    default -> {
                        d.clear(M);
                        ended = "cleared, then " + ended(d);
                    }
                }
            } catch (RuntimeException e) {
                ended = e.getClass().getName() + ": " + e.getMessage();
            }
            System.out.println(what + ": " + ended);
        }
        // equality and a copy keep it
        GregorianCalendar a = new GregorianCalendar(TimeZone.getTimeZone("UTC"), Locale.US);
        GregorianCalendar b = (GregorianCalendar) a.clone();
        b.setLenient(false);
        System.out.println("equal to a lenient one: " + a.equals(b) + " " + (a.hashCode() == b.hashCode()) + ", a copy lenient: "
                + ((Calendar) b.clone()).isLenient());
        // a calendar made of fields, and the factory's
        System.out.println("getInstance lenient: " + Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US).isLenient());
    }
}
