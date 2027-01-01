import java.sql.*;
import java.util.*;

// Rows read in pieces (setFetchSize inside a transaction): what a driver answers, and what the
// server holds open for it (pg_cursors) at each step.
public class Cursor {

    interface Ask { Object ask() throws Exception; }

    static void ask(String what, Ask ask) {
        String answer;
        try { answer = String.valueOf(ask.ask()); }
        catch (Throwable ex) {
            answer = "REFUSED " + (ex instanceof SQLException s ? s.getSQLState() : ex.getClass().getSimpleName()) + ": " + String.valueOf(ex.getMessage()).replace('\n', ' ');
        }
        System.out.println(what + " -> " + answer);
    }

    static String at(ResultSet r) throws SQLException {
        return "row " + r.getRow() + (r.isBeforeFirst() ? " before" : "") + (r.isFirst() ? " first" : "") + (r.isLast() ? " last" : "") + (r.isAfterLast() ? " after" : "");
    }

    static String open(Connection c) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("select count(*) from pg_cursors where statement like '%generate_series%' and statement not like '%pg_cursors%'")) { r.next(); return " open " + r.getString(1); }
    }

    static String hold(ResultSet r) {
        try { return String.valueOf(r.getHoldability()); } catch (SQLException ex) { return "REFUSED"; }
    }

    public static void main(String[] args) throws Exception {
        Driver driver = (Driver) Class.forName(args[1]).getDeclaredConstructor().newInstance();
        try (Connection c = driver.connect(args[0], new Properties())) {
            c.setAutoCommit(false);
            for (boolean prepared : new boolean[] { false, true }) {
                for (int count : new int[] { 0, 1, 2, 4, 5 }) {
                    String sql = "select g, 'x' || g from generate_series(1, " + count + ") g";
                    Statement s = prepared ? c.prepareStatement(sql) : c.createStatement();
                    s.setFetchSize(2);
                    ResultSet r = prepared ? ((PreparedStatement) s).executeQuery() : s.executeQuery(sql);
                    System.out.println((prepared ? "prepared " : "text ") + count + " rows, hold " + hold(r) + " size " + r.getFetchSize() + open(c));
                    StringBuilder walk = new StringBuilder(at(r));
                    while (r.next()) walk.append(" | ").append(r.getInt(1)).append(r.getString("?column?")).append(' ').append(at(r)).append(open(c));
                    System.out.println("  " + walk + " | " + at(r) + " next " + r.next() + open(c));
                    r.close();
                    s.close();
                    c.commit();
                }
            }
            String five = "select g from generate_series(1, 5) g";
            try (Statement s = c.createStatement()) {
                s.setFetchSize(2);
                ResultSet r = s.executeQuery(five); r.next();
                System.out.println("closed early:" + open(c)); r.close(); System.out.println("  then" + open(c));
                ResultSet r2 = s.executeQuery(five); r2.next();
                ResultSet r3 = s.executeQuery(five); r3.next();
                System.out.println("run again:" + open(c) + " first closed " + r2.isClosed());
                s.close(); System.out.println("statement closed:" + open(c));
            }
            c.commit();
            for (String end : new String[] { "commit", "rollback" }) {
                try (Statement s = c.createStatement()) {
                    s.setFetchSize(2);
                    ResultSet r = s.executeQuery(five); r.next();
                    if (end.equals("commit")) c.commit(); else c.rollback();
                    ask(end + ", the next of the piece", () -> r.next() + " " + r.getInt(1));
                    ask(end + ", the piece after", () -> r.next() + " " + r.getInt(1));
                    ask(end + ", again", () -> r.next());
                    ask("the connection then", () -> { try (Statement t = c.createStatement(); ResultSet q = t.executeQuery("select 1")) { q.next(); return q.getInt(1); } });
                    c.rollback();
                }
                try (Statement s = c.createStatement(); Statement t = c.createStatement()) {
                    s.setFetchSize(2);
                    ResultSet r = s.executeQuery(five); r.next(); r.next();
                    if (end.equals("commit")) c.commit(); else c.rollback();
                    t.execute("create temp table if not exists held (a int)");
                    ask(end + " and a new transaction, the piece after", () -> r.next());
                    ask("the new transaction then", () -> { try (ResultSet q = t.executeQuery("select 1")) { q.next(); return q.getInt(1); } });
                    c.rollback();
                }
            }
            try (Statement s = c.createStatement(); Statement t = c.createStatement()) {
                s.setFetchSize(2);
                ResultSet r = s.executeQuery(five); r.next(); r.next();
                ask("another fails", () -> t.executeUpdate("select nothing from nowhere"));
                ask("the piece after", () -> r.next());
                c.rollback();
                ResultSet q = s.executeQuery("select 6 / (4 - g) from generate_series(1, 5) g");
                ask("a failing row", () -> { int n = 0; try { while (q.next()) n++; } catch (SQLException ex) { return n + " rows then " + ex.getSQLState(); } return n; });
                ask("  again", () -> q.next());
                c.rollback();
            }
            try (Statement s = c.createStatement()) {
                s.setFetchSize(2); s.setMaxRows(3);
                ResultSet r = s.executeQuery(five); int n = 0; while (r.next()) n++;
                System.out.println("max rows 3: " + n + open(c));
                s.setMaxRows(0);
                ResultSet r2 = s.executeQuery(five); r2.next(); r2.setFetchSize(4); System.out.println("the size changed: " + r2.getFetchSize()); r2.next(); r2.next(); r2.next(); System.out.println("  row " + r2.getRow() + open(c)); while (r2.next()) { } System.out.println("  " + open(c));
                ask("the size -1", () -> { r2.setFetchSize(-1); return r2.getFetchSize(); });
                ResultSet r3 = s.executeQuery(five); r3.next(); ask("the size 0", () -> { r3.setFetchSize(0); return r3.getFetchSize(); }); r3.next(); r3.next(); System.out.println("  row " + r3.getRow() + open(c)); while (r3.next()) { } System.out.println("  " + open(c));
                System.out.println("execute " + s.execute(five) + " count " + s.getUpdateCount() + open(c) + " more " + s.getMoreResults() + " count " + s.getUpdateCount() + open(c));
                ask("several commands", () -> { boolean rows = s.execute("select g from generate_series(1, 5) g; select 7"); ResultSet a = s.getResultSet(); int k = 0; while (a.next()) k++; return rows + " " + k + " more " + s.getMoreResults() + open(c); });
                c.rollback();
                s.execute("create temp table written (a int)");
                ask("returning", () -> { ResultSet a = s.executeQuery("insert into written select g from generate_series(1, 5) g returning a"); String o = open(c); int k = 0; while (a.next()) k++; return k + o + open(c); });
                ask("a trailing comment", () -> { ResultSet a = s.executeQuery(five + "; -- one command"); String o = open(c); int k = 0; while (a.next()) k++; return k + o; });
                ask("an update", () -> s.executeUpdate("update written set a = a + 1"));
                ask("the keys", () -> { s.executeUpdate("insert into written select g from generate_series(1, 5) g", Statement.RETURN_GENERATED_KEYS); ResultSet a = s.getGeneratedKeys(); String o = open(c); int k = 0; while (a.next()) k++; return k + o; });
                c.rollback();
            }
            try (Statement s = c.createStatement(ResultSet.TYPE_SCROLL_INSENSITIVE, ResultSet.CONCUR_READ_ONLY)) {
                s.setFetchSize(2); ResultSet r = s.executeQuery(five); r.next(); System.out.println("scrolling:" + open(c) + " last " + r.last() + " " + r.getRow());
            }
            c.commit();
            c.setAutoCommit(true);
            try (Statement s = c.createStatement()) { s.setFetchSize(2); ResultSet r = s.executeQuery(five); r.next(); System.out.println("auto-commit:" + open(c) + " hold " + hold(r) + " size " + r.getFetchSize()); int n = 1; while (r.next()) n++; System.out.println("  " + n); }
            try (PreparedStatement s = c.prepareStatement("copy held from stdin")) { ask("copy, prepared", () -> s.execute()); }
            catch (SQLException ex) { System.out.println(ex); }
            ask("the connection then", () -> { try (Statement t = c.createStatement(); ResultSet q = t.executeQuery("select 1")) { q.next(); return q.getInt(1); } });
        }
    }
}
