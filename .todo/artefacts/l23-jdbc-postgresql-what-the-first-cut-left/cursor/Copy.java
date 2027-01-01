import java.sql.*;
import java.util.*;

// COPY through a prepared statement: whether the session goes on after the refusal.
public class Copy {
    public static void main(String[] args) throws Exception {
        Driver driver = (Driver) Class.forName(args[1]).getDeclaredConstructor().newInstance();
        try (Connection c = driver.connect(args[0], new Properties()); Statement t = c.createStatement()) {
            t.execute("create temp table held (a int)");
            for (String sql : new String[] { "copy held from stdin", "copy held to stdout" }) {
                for (boolean prepared : new boolean[] { false, true }) {
                    try { if (prepared) { try (PreparedStatement p = c.prepareStatement(sql)) { System.out.println(p.execute()); } } else System.out.println(t.execute(sql)); }
                    catch (SQLException ex) { System.out.println(sql + " " + prepared + " " + ex.getSQLState() + " " + ex.getMessage().replace('\n', ' ')); }
                    try (ResultSet r = t.executeQuery("select 1")) { r.next(); System.out.println("  then " + r.getInt(1)); }
                }
            }
        }
    }
}
