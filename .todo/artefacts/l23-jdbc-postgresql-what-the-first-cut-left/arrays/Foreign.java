import java.sql.*;
import java.util.*;

// How a driver takes an Array of another class: by its text or by its elements.
public class Foreign {

    static Array foreign(String text, Object elements) {
        return (Array) java.lang.reflect.Proxy.newProxyInstance(Foreign.class.getClassLoader(), new Class<?>[] { Array.class }, (p, m, a) -> {
            System.out.println("  called " + m.getName());
            return switch (m.getName()) { case "toString" -> text; case "getArray" -> elements; case "getBaseTypeName" -> "int4"; case "getBaseType" -> 4; case "hashCode" -> 1; case "equals" -> p == a[0]; default -> throw new UnsupportedOperationException(m.getName()); };
        });
    }

    public static void main(String[] args) throws Exception {
        Driver driver = (Driver) Class.forName(args[1]).getDeclaredConstructor().newInstance();
        try (Connection c = driver.connect(args[0], new Properties()); PreparedStatement p = c.prepareStatement("select ?::int4[]")) {
            p.setArray(1, foreign("{9}", new Integer[] { 7, 8 }));
            try (ResultSet r = p.executeQuery()) { r.next(); System.out.println(r.getString(1)); }
            try { Array a = c.createArrayOf("char", new String[] { "ab" }); System.out.println(a.getBaseTypeName() + " " + a); p.setArray(1, c.createArrayOf("char", new String[] { "1" })); } catch (SQLException ex) { System.out.println(ex); }
        }
    }
}
