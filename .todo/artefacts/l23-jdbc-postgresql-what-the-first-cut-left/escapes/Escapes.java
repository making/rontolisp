import java.sql.*;
import java.util.*;

// The escapes of JDBC: what nativeSQL makes of each, and what each answers.
public class Escapes {
    public static void main(String[] args) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        Driver driver = (Driver) Class.forName(args[1]).getDeclaredConstructor().newInstance();
        try (Connection c = driver.connect(args[0], new Properties()); Statement s = c.createStatement()) {
            s.setEscapeProcessing(true);
            String[] plain = {
                "select {d '2027-01-02'}", "select {t '03:04:05'}", "select {ts '2027-01-02 03:04:05.5'}", "select {D '2027-01-02'}", "select { d '2027-01-02' }", "select {d'2027-01-02'}",
                "select {fn now()}", "select { fn now() }", "select {FN NOW()}", "select {fn ucase('abc')}", "select {fn ucase({fn lcase('ABC')})}",
                "select a.x from {oj (values (1)) a(x) left outer join (values (1)) b(x) on a.x = b.x}", "select 'a_b' like 'a\\_b' {escape '\\'}", "select 'a_b' like 'a|_b' {escape '|'}",
                "select '{d ''x''}'", "select \"{fn now()}\" from (select 1 as \"{fn now()}\") t", "select 1 /* {fn now()} */", "select 1 -- {fn now()}", "select $${d '2027-01-02'}$$",
                "select '{1,2}'::int[]", "select array_to_string('{1,2}'::int[], '{d')", "select {x 1}", "select {d 'not'}", "select {fn nosuch(1)}", "select {fn upper('a')}", "select {d '2027-01-02'", "select {fn now()", "select {limit 1}", "select g from generate_series(1, 3) g {limit 1}", "{call now()}", "{? = call now()}",
            };
            for (String sql : plain) {
                String made;
                try { made = c.nativeSQL(sql); } catch (SQLException ex) { made = "REFUSED " + ex.getSQLState() + " " + ex.getMessage().replace('\n', ' '); }
                String told;
                try (ResultSet r = s.executeQuery(sql)) { r.next(); Object o = r.getObject(1); told = (o == null ? null : o.getClass().getSimpleName()) + " " + (sql.toLowerCase().contains("now()") && !(o instanceof String) ? "now" : o); }
                catch (SQLException ex) { told = "REFUSED " + ex.getSQLState(); }
                System.out.println(sql + "\n    -> " + made + "\n    = " + told);
            }
            s.setEscapeProcessing(false);
            try (ResultSet r = s.executeQuery("select {fn now()}")) { System.out.println("escape processing off: answered"); } catch (SQLException ex) { System.out.println("escape processing off: REFUSED " + ex.getSQLState()); }
            s.setEscapeProcessing(true);
            try (PreparedStatement p = c.prepareStatement("select {fn concat(?, ?)}, {d '2027-01-02'} = ?")) {
                p.setEscapeProcessing(true);
                p.setString(1, "a"); p.setString(2, "b"); p.setDate(3, java.sql.Date.valueOf("2027-01-02"));
                try (ResultSet r = p.executeQuery()) { r.next(); System.out.println("prepared " + r.getString(1) + " " + r.getString(2)); }
            } catch (SQLException ex) { System.out.println("prepared REFUSED " + ex.getSQLState()); }
            try (PreparedStatement p = c.prepareStatement("select 1 {limit ?}")) { p.setEscapeProcessing(true); p.setInt(1, 1); try (ResultSet r = p.executeQuery()) { System.out.println("prepared limit " + r.next()); } } catch (SQLException ex) { System.out.println("prepared limit REFUSED " + ex.getSQLState()); }
            String[] functions = {
                "abs(-5)", "acos(1)", "asin(0)", "atan(0)", "atan2(0, 1)", "ceiling(1.2)", "cos(0)", "cot(1)", "degrees(0)", "exp(0)", "floor(1.7)", "log(1)", "log10(100)", "mod(7, 3)", "pi()", "power(2, 3)", "radians(0)", "rand()", "rand(5)", "round(1.25, 1)", "sign(-3)", "sin(0)", "sqrt(4)", "tan(0)", "truncate(1.29, 1)",
                "ascii('A')", "char(65)", "char_length('abc')", "character_length('abc')", "concat('a', 'b')", "difference('a', 'b')", "insert('abcdef', 2, 3, 'XY')", "lcase('AbC')", "left('abcdef', 2)", "length('abc ')", "length('  abc  ')", "locate('c', 'abcabc')", "locate('c', 'abcabc', 4)", "locate('z', 'abc')", "ltrim('  a ')", "octet_length('abc')", "position('b' in 'abc')", "repeat('ab', 3)", "replace('abab', 'b', 'x')", "right('abcdef', 2)", "rtrim(' a  ')", "soundex('a')", "space(3)", "substring('abcdef', 2, 3)", "ucase('AbC')",
                "database()", "ifnull(null, 'x')", "user()", "curdate()", "current_date()", "current_time()", "current_timestamp()", "curtime()", "now()", "dayname({d '2027-01-02'})", "dayofmonth({d '2027-01-02'})", "dayofweek({d '2027-01-02'})", "dayofyear({d '2027-02-02'})", "extract(year from {d '2027-01-02'})", "hour({t '03:04:05'})", "minute({t '03:04:05'})", "month({d '2027-01-02'})", "monthname({d '2027-01-02'})", "quarter({d '2027-05-02'})", "second({t '03:04:05'})", "week({d '2027-01-04'})", "year({d '2027-01-02'})",
                "timestampadd(SQL_TSI_DAY, 3, {ts '2027-01-02 03:04:05'})", "timestampadd(SQL_TSI_MONTH, 3, {ts '2027-01-02 03:04:05'})", "timestampadd(SQL_TSI_QUARTER, 1, {ts '2027-01-02 03:04:05'})", "timestampadd(SQL_TSI_FRAC_SECOND, 3, {ts '2027-01-02 03:04:05'})",
                "timestampdiff(SQL_TSI_DAY, {ts '2027-01-02 03:04:05'}, {ts '2027-01-05 03:04:04'})", "timestampdiff(SQL_TSI_HOUR, {ts '2027-01-02 03:04:05'}, {ts '2027-01-05 03:04:04'})", "timestampdiff(SQL_TSI_MONTH, {ts '2027-01-02 03:04:05'}, {ts '2027-05-01 03:04:04'})", "timestampdiff(SQL_TSI_FRAC_SECOND, {ts '2027-01-02 03:04:05'}, {ts '2027-01-02 03:04:06'})",
                "convert('12', SQL_INTEGER)", "convert(12, SQL_VARCHAR)", "convert('2027-01-02', SQL_DATE)", "convert('1.5', DOUBLE)",
            };
            for (String f : functions) {
                String sql = "select {fn " + f + "}";
                String made;
                try { made = c.nativeSQL(sql); } catch (SQLException ex) { made = "REFUSED " + ex.getSQLState(); }
                String told;
                try (ResultSet r = s.executeQuery(sql)) { r.next(); Object o = r.getObject(1); told = (o == null ? null : o.getClass().getSimpleName()) + " [" + (f.startsWith("cur") || f.startsWith("now") || f.startsWith("rand") ? "" : o) + "]"; }
                catch (SQLException ex) { told = "REFUSED " + ex.getSQLState(); }
                System.out.println(f + "   ->   " + made.substring(Math.min(7, made.length())) + "   =   " + told);
            }
            DatabaseMetaData d = c.getMetaData();
            System.out.println(d.getNumericFunctions() + "\n" + d.getStringFunctions() + "\n" + d.getSystemFunctions() + "\n" + d.getTimeDateFunctions() + "\n" + d.supportsConvert() + " " + d.supportsConvert(Types.VARCHAR, Types.INTEGER) + " " + d.supportsLikeEscapeClause() + " " + d.supportsStoredFunctionsUsingCallSyntax());
        }
    }
}
