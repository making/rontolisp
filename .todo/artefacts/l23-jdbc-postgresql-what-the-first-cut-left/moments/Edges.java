import java.sql.*;
import java.time.*;
import java.util.*;

// The dates, the times and the timestamps past the calendar's: read by each getter and written by each setter.
public class Edges {
    interface Get { Object get() throws Exception; }

    static String told(Get get) {
        try {
            Object o = get.get();
            if (o instanceof Timestamp t) return "Timestamp " + t.getTime() + " " + t.getNanos();
            if (o instanceof java.util.Date d) return o.getClass().getSimpleName() + " " + d.getTime();
            return o == null ? "null" : o.getClass().getSimpleName() + " " + o;
        }
        catch (SQLException ex) { return "REFUSED " + ex.getSQLState(); }
        catch (Exception ex) { return "REFUSED " + ex.getClass().getSimpleName(); }
    }

    public static void main(String[] args) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone(args.length > 2 ? args[2] : "Asia/Tokyo"));
        Driver driver = (Driver) Class.forName(args[1]).getDeclaredConstructor().newInstance();
        Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        try (Connection c = driver.connect(args[0], new Properties()); Statement s = c.createStatement()) {
            for (String sql : new String[] { "'infinity'::date", "'-infinity'::date", "'infinity'::timestamp", "'-infinity'::timestamp",
                    "'infinity'::timestamptz", "'-infinity'::timestamptz", "'24:00:00'::time", "'24:00:00+00'::timetz", "'24:00:00+05:30'::timetz",
                    "'infinity'::text", "'4713-01-01 BC'::date", "'5874897-12-31'::date", "'294276-12-31 23:59:59.999999'::timestamp" }) {
                try (ResultSet r = s.executeQuery("select " + sql)) {
                    r.next();
                    System.out.println(sql + "  string " + told(() -> r.getString(1)) + "  object " + told(() -> r.getObject(1)));
                    System.out.println("   date " + told(() -> r.getDate(1)) + "  utc " + told(() -> r.getDate(1, utc)) + "  time " + told(() -> r.getTime(1)) + "  utc " + told(() -> r.getTime(1, utc)));
                    System.out.println("   timestamp " + told(() -> r.getTimestamp(1)) + "  utc " + told(() -> r.getTimestamp(1, utc)));
                    for (Class<?> type : new Class<?>[] { LocalDate.class, LocalTime.class, LocalDateTime.class, OffsetDateTime.class, OffsetTime.class })
                        System.out.println("   " + type.getSimpleName() + " " + told(() -> r.getObject(1, type)));
                }
            }
            long up = 9223372036825200000L, down = -9223372036832400000L;
            Object[][] values = { { "timestamp", new Timestamp(up) }, { "timestamp", new Timestamp(down) }, { "date", new java.sql.Date(up) }, { "date", new java.sql.Date(down) },
                { "date", LocalDate.MAX }, { "date", LocalDate.MIN }, { "timestamp", LocalDateTime.MAX }, { "timestamp", LocalDateTime.MIN }, { "timestamptz", OffsetDateTime.MAX },
                { "timestamptz", OffsetDateTime.MIN }, { "time", LocalTime.MAX }, { "timetz", OffsetTime.of(LocalTime.MAX, ZoneOffset.UTC) }, { "time", new Time(86400000L - TimeZone.getDefault().getRawOffset()) } };
            for (Object[] v : values) {
                try (PreparedStatement p = c.prepareStatement("select ?::" + v[0])) {
                    System.out.println(v[1].getClass().getSimpleName() + " as " + v[0] + "  " + told(() -> {
                        p.setObject(1, v[1]);
                        try (ResultSet r = p.executeQuery()) { r.next(); return r.getString(1); }
                    }));
                    if (v[1] instanceof Timestamp t) System.out.println("   with a calendar " + told(() -> {
                        p.setTimestamp(1, t, utc);
                        try (ResultSet r = p.executeQuery()) { r.next(); return r.getString(1); }
                    }));
                    if (v[1] instanceof java.sql.Date t) System.out.println("   with a calendar " + told(() -> {
                        p.setDate(1, t, utc);
                        try (ResultSet r = p.executeQuery()) { r.next(); return r.getString(1); }
                    }));
                }
            }
        }
    }
}
