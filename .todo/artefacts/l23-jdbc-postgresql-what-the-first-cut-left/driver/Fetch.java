import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

// What a large answer holds: ROWS rows of an integer and a text of 100 characters, read
// with their result (SIZE 0) or in pieces of SIZE inside a transaction.
public class Fetch {

    public static void main(String[] args) throws SQLException {
        int rows = Integer.parseInt(System.getenv("ROWS"));
        int size = Integer.parseInt(System.getenv("SIZE"));
        try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:33019/postgres", "postgres", "postgres");
                Statement s = c.createStatement()) {
            c.setAutoCommit(false);
            s.setFetchSize(size);
            for (int run = 0; run < 2; run++) {
                long start = System.nanoTime();
                try (ResultSet r = s.executeQuery("select g, repeat('x', 100) from generate_series(1, " + rows + ") g")) {
                    long first = 0;
                    long sum = 0;
                    while (r.next()) {
                        if (first == 0) {
                            first = System.nanoTime();
                        }
                        sum += r.getInt(1) + r.getString(2).length();
                    }
                    long last = System.nanoTime();
                    System.out.println(sum + " first row " + (first - start) / 1000000 + " ms, all " + (last - start) / 1000000 + " ms");
                }
            }
            c.commit();
        }
    }

}
