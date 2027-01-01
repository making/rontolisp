import java.sql.*;
import java.time.*;
import java.util.*;

// A date before the first year, through each setter.
public class Bc {
    public static void main(String[] args) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"));
        Driver driver = (Driver) Class.forName(args[1]).getDeclaredConstructor().newInstance();
        Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        try (Connection c = driver.connect(args[0], new Properties()); Statement s = c.createStatement()) {
            for (String day : new String[] { "0044-03-15 BC", "1582-10-04", "1582-10-15", "1000-02-28", "2024-02-29" }) {
                try (ResultSet r = s.executeQuery("select '" + day + "'::date, '" + day + " 10:00:00'::timestamp")) {
                    r.next();
                    java.sql.Date d = r.getDate(1);
                    Timestamp t = r.getTimestamp(2);
                    java.sql.Date du = r.getDate(1, utc);
                    Timestamp tu = r.getTimestamp(2, utc);
                    System.out.println(day + ": date " + d.getTime() + " utc " + du.getTime() + " timestamp " + t.getTime() + " utc " + tu.getTime());
                    try (PreparedStatement p = c.prepareStatement("select ?::date, ?::date, ?::timestamp, ?::timestamp")) {
                        p.setDate(1, d); p.setDate(2, du, utc); p.setTimestamp(3, t); p.setTimestamp(4, tu, utc);
                        try (ResultSet back = p.executeQuery()) { back.next(); System.out.println("   back " + back.getString(1) + " | " + back.getString(2) + " | " + back.getString(3) + " | " + back.getString(4)); }
                    }
                }
            }
        }
    }
}
