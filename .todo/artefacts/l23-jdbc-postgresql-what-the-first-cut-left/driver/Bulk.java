import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

// A large answer: rows of an integer and a text of 100 characters, read and walked; the
// third run is the one to take.
public class Bulk {

    public static void main(String[] args) throws SQLException {
        int rows = 10000;
        try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:33019/postgres", "postgres", "postgres");
                Statement s = c.createStatement()) {
            for (int run = 0; run < 3; run++) {
                long start = System.nanoTime();
                try (ResultSet r = s.executeQuery("select g, repeat('x', 100) from generate_series(1, " + rows + ") g")) {
                    long read = System.nanoTime();
                    long sum = 0;
                    while (r.next()) {
                        sum += r.getInt(1) + r.getString(2).length();
                    }
                    long walked = System.nanoTime();
                    System.out.println(sum + " read " + (read - start) / 1000000 + " ms, walked " + (walked - read) / 1000000 + " ms");
                }
            }
        }
    }

}
