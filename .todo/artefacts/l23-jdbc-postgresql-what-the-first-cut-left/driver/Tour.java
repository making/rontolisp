import java.math.BigDecimal;
import java.sql.BatchUpdateException;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLTimeoutException;
import java.sql.Savepoint;
import java.sql.Statement;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.UUID;

// What the driver does, by hand: the types through setters, setObject and getObject, a
// transaction, a savepoint, batches, the rows written, several results, a scrolling result
// set, the metadata, the refusals, a statement out of time. Prints the same lines under a JDK
// and on every target.
public class Tour {

    static final String URL = "jdbc:postgresql://127.0.0.1:33019/postgres";

    interface Work {

        void run() throws SQLException;

    }

    static void refused(String what, Work work) {
        try {
            work.run();
            System.out.println(what + ": not refused");
        }
        catch (SQLException ex) {
            System.out.println(what + ": " + ex.getClass().getSimpleName() + " " + ex.getSQLState());
        }
    }

    static void types(Connection c) throws SQLException {
        try (PreparedStatement p = c.prepareStatement("select ?::bool, ?::int2, ?::int4, ?::int8, ?::float4, ?::float8,"
                + " ?::numeric(8,2), ?::text, ?::bytea, ?::date, ?::time, ?::timestamp, ?::uuid, ?::int4")) {
            p.setBoolean(1, true);
            p.setShort(2, (short) -7);
            p.setInt(3, 42);
            p.setLong(4, 9_000_000_000L);
            p.setFloat(5, 1.5f);
            p.setDouble(6, -2.5e-300);
            p.setBigDecimal(7, new BigDecimal("12.50"));
            p.setString(8, "お茶🍵");
            p.setBytes(9, new byte[] { 0, 1, -1 });
            p.setDate(10, Date.valueOf("2026-11-22"));
            p.setTime(11, Time.valueOf("08:06:59"));
            p.setTimestamp(12, Timestamp.valueOf("2026-11-22 08:06:00.25"));
            p.setObject(13, UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e"));
            p.setNull(14, Types.INTEGER);
            try (ResultSet r = p.executeQuery()) {
                r.next();
                System.out.println(r.getBoolean(1) + " " + r.getShort(2) + " " + r.getInt(3) + " " + r.getLong(4) + " "
                        + r.getFloat(5) + " " + r.getDouble(6) + " " + r.getBigDecimal(7) + " " + r.getString(8));
                System.out.println(Arrays.toString(r.getBytes(9)) + " " + r.getDate(10) + " " + r.getTime(11) + " "
                        + r.getTimestamp(12) + " " + r.getObject(13) + " " + r.getInt(14) + " " + r.wasNull());
                ResultSetMetaData m = r.getMetaData();
                StringBuilder names = new StringBuilder();
                for (int i = 1; i <= m.getColumnCount(); i++) {
                    names.append(m.getColumnTypeName(i)).append(':').append(m.getColumnType(i)).append(' ');
                }
                System.out.println(names);
            }
        }
        try (PreparedStatement p = c.prepareStatement("select ?, ?, ?, ?, ?::timestamptz")) {
            p.setObject(1, LocalDate.of(-43, 3, 15));
            p.setObject(2, LocalTime.of(23, 59, 59, 999_999_000));
            p.setObject(3, LocalDateTime.of(1999, 12, 31, 23, 59, 59));
            p.setObject(4, new BigDecimal("-0.5"));
            p.setObject(5, OffsetDateTime.of(1999, 12, 31, 23, 59, 59, 0, ZoneOffset.ofHours(-8)));
            try (ResultSet r = p.executeQuery()) {
                r.next();
                System.out.println(r.getObject(1, LocalDate.class) + " " + r.getObject(2, LocalTime.class) + " "
                        + r.getObject(3, LocalDateTime.class) + " " + r.getObject(4) + " "
                        + r.getObject(5, OffsetDateTime.class).toInstant());
            }
        }
    }

    static String one(Connection c, String sql) throws SQLException {
        try (Statement s = c.createStatement(); ResultSet r = s.executeQuery(sql)) {
            r.next();
            return r.getString(1);
        }
    }

    static void transactions(Connection c, Statement s) throws SQLException {
        s.execute("create temporary table ledger (id int primary key, amount int)");
        c.setAutoCommit(false);
        s.execute("insert into ledger values (1, 10)");
        c.commit();
        s.execute("insert into ledger values (2, 20)");
        c.rollback();
        System.out.println("rows " + one(c, "select count(*) from ledger"));
        s.execute("insert into ledger values (3, 30)");
        Savepoint savepoint = c.setSavepoint();
        s.execute("insert into ledger values (4, 40)");
        c.rollback(savepoint);
        c.commit();
        System.out.println("rows " + one(c, "select count(*) from ledger"));
        refused("duplicate", () -> s.execute("insert into ledger values (1, 0)"));
        refused("aborted", () -> s.execute("select 1"));
        refused("commit", c::commit);
        c.setAutoCommit(true);
    }

    static void batches(Connection c, Statement s) throws SQLException {
        s.execute("create temporary table items (id serial primary key, name text unique)");
        try (PreparedStatement p = c.prepareStatement("insert into items (name) values (?)", new String[] { "id" })) {
            for (String name : new String[] { "alpha", "beta", "gamma" }) {
                p.setString(1, name);
                p.addBatch();
            }
            System.out.println(Arrays.toString(p.executeBatch()));
            try (ResultSet r = p.getGeneratedKeys()) {
                StringBuilder keys = new StringBuilder("keys");
                while (r.next()) {
                    keys.append(' ').append(r.getInt(1));
                }
                System.out.println(keys);
            }
            p.setString(1, "delta");
            p.addBatch();
            p.setString(1, "alpha");
            p.addBatch();
            try {
                p.executeBatch();
            }
            catch (BatchUpdateException ex) {
                System.out.println("batch " + Arrays.toString(ex.getUpdateCounts()) + " " + ex.getSQLState());
            }
        }
        boolean rows = s.execute("update items set name = upper(name); select name from items order by id; delete from items where id = 1");
        System.out.println(rows + " " + s.getUpdateCount() + " " + s.getMoreResults());
        try (ResultSet r = s.getResultSet()) {
            r.next();
            System.out.println(r.getString(1));
        }
        System.out.println(s.getMoreResults() + " " + s.getUpdateCount());
    }

    static void scrolling(Connection c) throws SQLException {
        try (Statement s = c.createStatement(ResultSet.TYPE_SCROLL_INSENSITIVE, ResultSet.CONCUR_READ_ONLY);
                ResultSet r = s.executeQuery("select generate_series(1, 5)")) {
            r.last();
            int last = r.getInt(1);
            r.absolute(2);
            int second = r.getInt(1);
            r.relative(2);
            int fourth = r.getInt(1);
            r.previous();
            System.out.println(last + " " + second + " " + fourth + " " + r.getInt(1) + " " + r.getRow());
        }
    }

    static void metadata(Connection c) throws SQLException {
        DatabaseMetaData m = c.getMetaData();
        System.out.println(m.getDatabaseProductName() + " " + m.supportsTransactions() + " " + m.getIdentifierQuoteString());
    }

    static void refusals(Connection c, Statement s) throws SQLException {
        refused("syntax", () -> s.execute("selec 1"));
        refused("division", () -> s.execute("select 1 / 0"));
        refused("table", () -> s.execute("select * from nowhere"));
        refused("call", () -> c.prepareCall("{call f()}"));
        try (PreparedStatement p = c.prepareStatement("select ?::int")) {
            p.setString(1, "x");
            refused("text", p::executeQuery);
        }
        try (ResultSet r = s.executeQuery("select 9000000000, 'x'")) {
            r.next();
            refused("range", () -> r.getInt(1));
            refused("number", () -> r.getInt(2));
            refused("column", () -> r.getString("nowhere"));
        }
        s.setQueryTimeout(1);
        refused("timeout", () -> s.execute("select pg_sleep(10)"));
        s.setQueryTimeout(0);
        System.out.println(one(c, "select 'still here'"));
    }

    public static void main(String[] args) throws SQLException {
        try (Connection c = DriverManager.getConnection(URL, "postgres", "postgres"); Statement s = c.createStatement()) {
            types(c);
            transactions(c, s);
            batches(c, s);
            scrolling(c);
            metadata(c);
            refusals(c, s);
        }
    }

}
