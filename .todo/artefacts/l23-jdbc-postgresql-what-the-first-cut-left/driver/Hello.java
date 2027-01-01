import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

// The smallest JDBC program: a login and a query.
public class Hello {

    public static void main(String[] args) throws SQLException {
        try (Connection c = DriverManager.getConnection("jdbc:postgresql://127.0.0.1:33019/postgres", "postgres", "postgres");
                Statement s = c.createStatement();
                ResultSet r = s.executeQuery("select current_user, 42, 'hello'")) {
            while (r.next()) {
                System.out.println(r.getString(1) + " " + r.getInt(2) + " " + r.getString(3));
            }
        }
    }

}
