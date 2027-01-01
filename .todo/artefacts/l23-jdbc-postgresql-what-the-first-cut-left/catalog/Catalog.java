import java.sql.*;
import java.util.*;

// The catalog questions of DatabaseMetaData past the tables' and the keys': a line a row, each column's label,
// type and value.
public class Catalog {

    interface Ask { ResultSet ask() throws SQLException; }

    static void ask(String what, Ask ask) {
        System.out.println("== " + what);
        try (ResultSet r = ask.ask()) {
            ResultSetMetaData m = r.getMetaData();
            StringBuilder head = new StringBuilder();
            for (int i = 1; i <= m.getColumnCount(); i++) head.append(i > 1 ? ", " : "").append(m.getColumnLabel(i)).append(' ').append(m.getColumnTypeName(i));
            System.out.println("   " + head);
            int n = 0;
            while (r.next()) {
                StringBuilder row = new StringBuilder();
                for (int i = 1; i <= m.getColumnCount(); i++) row.append(i > 1 ? " | " : "").append(r.getString(i));
                if (++n <= 400) System.out.println("   " + row);
            }
            System.out.println("   " + n + " rows");
        }
        catch (SQLException ex) { System.out.println("   REFUSED " + ex.getSQLState() + " " + ex.getMessage().replace('\n', ' ')); }
    }

    public static void main(String[] args) throws Exception {
        Driver driver = (Driver) Class.forName(args[1]).getDeclaredConstructor().newInstance();
        try (Connection c = driver.connect(args[0], new Properties())) {
            DatabaseMetaData d = c.getMetaData();
            ask("procedures", () -> d.getProcedures(null, "shop", "%"));
            ask("procedure columns", () -> d.getProcedureColumns(null, "shop", "%", "%"));
            ask("procedure columns d%", () -> d.getProcedureColumns(null, "shop", "%", "d%"));
            ask("functions", () -> d.getFunctions(null, "shop", "%"));
            ask("function columns", () -> d.getFunctionColumns(null, "shop", "%", "%"));
            ask("table privileges", () -> d.getTablePrivileges(null, "shop", "%"));
            ask("table privileges item", () -> d.getTablePrivileges(null, "shop", "item"));
            ask("column privileges", () -> d.getColumnPrivileges(null, "shop", "item", "%"));
            ask("best row item transaction", () -> d.getBestRowIdentifier(null, "shop", "item", DatabaseMetaData.bestRowTransaction, true));
            ask("best row line session", () -> d.getBestRowIdentifier(null, "shop", "line", DatabaseMetaData.bestRowSession, false));
            ask("best row line temporary", () -> d.getBestRowIdentifier(null, "shop", "line", DatabaseMetaData.bestRowTemporary, false));
            ask("best row plain", () -> d.getBestRowIdentifier(null, "shop", "plain", DatabaseMetaData.bestRowSession, true));
            ask("best row uniq", () -> d.getBestRowIdentifier(null, "shop", "uniq", DatabaseMetaData.bestRowSession, true));
            ask("best row none", () -> d.getBestRowIdentifier(null, "shop", "none", DatabaseMetaData.bestRowSession, true));
            ask("version item", () -> d.getVersionColumns(null, "shop", "item"));
            ask("version none", () -> d.getVersionColumns(null, "shop", "none"));
            ask("udts", () -> d.getUDTs(null, "shop", "%", null));
            ask("udts struct", () -> d.getUDTs(null, "shop", "%", new int[] { Types.STRUCT }));
            ask("udts distinct c%", () -> d.getUDTs(null, null, "c%", new int[] { Types.DISTINCT }));
            ask("super types", () -> d.getSuperTypes(null, "shop", "%"));
            ask("super tables", () -> d.getSuperTables(null, "shop", "%"));
            ask("attributes", () -> d.getAttributes(null, "shop", "%", "%"));
            ask("pseudo columns", () -> d.getPseudoColumns(null, "shop", "%", "%"));
            ask("types", () -> d.getTypeInfo());
        }
    }
}
