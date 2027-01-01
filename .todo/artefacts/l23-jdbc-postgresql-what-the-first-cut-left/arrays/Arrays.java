import java.math.BigDecimal;
import java.sql.*;
import java.util.*;

// What a driver answers of arrays: each element type's Java array, base type and name; dimensions,
// bounds, NULLs; parts; result sets; arrays made by the program; parameters.
public class Arrays {

    interface Ask { Object ask() throws Exception; }

    static String show(Object a) {
        if (a == null) return "null";
        if (a instanceof Object[] o) { StringBuilder b = new StringBuilder(a.getClass().getSimpleName() + "{"); for (int i = 0; i < o.length; i++) b.append(i > 0 ? ", " : "").append(show(o[i])); return b + "}"; }
        if (a.getClass().isArray()) { StringBuilder b = new StringBuilder(a.getClass().getSimpleName() + "{"); for (int i = 0; i < java.lang.reflect.Array.getLength(a); i++) b.append(i > 0 ? ", " : "").append(java.lang.reflect.Array.get(a, i)); return b + "}"; }
        return a.getClass().getSimpleName() + " " + a;
    }

    static void ask(String what, Ask ask) {
        String answer;
        try { answer = show(ask.ask()); }
        catch (Throwable ex) {
            answer = "REFUSED " + ex.getClass().getSimpleName() + (ex instanceof SQLException s ? " " + s.getSQLState() : "") + ": " + String.valueOf(ex.getMessage()).replace('\n', ' ');
        }
        System.out.println(what + " -> " + answer);
    }

    static String rows(ResultSet r) throws SQLException {
        ResultSetMetaData m = r.getMetaData();
        StringBuilder b = new StringBuilder();
        for (int i = 1; i <= m.getColumnCount(); i++) b.append(m.getColumnLabel(i)).append(':').append(m.getColumnTypeName(i)).append(':').append(m.getColumnType(i)).append(' ');
        while (r.next()) { b.append("["); for (int i = 1; i <= m.getColumnCount(); i++) b.append(i > 1 ? " | " : "").append(show(r.getObject(i))); b.append("]"); }
        return b.toString();
    }

    public static void main(String[] args) throws Exception {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"));
        String url = args[0];
        Driver driver = (Driver) Class.forName(args[1]).getDeclaredConstructor().newInstance();
        try (Connection c = driver.connect(url, new Properties()); Statement s = c.createStatement()) {
            s.execute("set timezone = 'UTC'");
            s.execute("create temporary table dummy (a int)");
            s.execute("create type pg_temp.mood as enum ('sad', 'ok', 'hap,py')");
            s.execute("create domain pg_temp.ints as int[]");
            s.execute("create type pg_temp.pair as (a int, b text)");
            String[] literals = { "'{t,f,NULL}'::bool[]", "'{1,NULL,3}'::int2[]", "'{1,NULL,3}'::int4[]", "'{9000000000}'::int8[]", "'{1.5,NaN}'::float4[]",
                "'{1.5,1e300}'::float8[]", "'{1.50,NULL,NaN}'::numeric[]", "'{1.50,NULL}'::numeric(6,2)[]", "'{a,NULL,\"b c\",\"\",\"NULL\",\"q\\\"q\",\"b\\\\s\",\"{}\"}'::text[]", "'{a,b}'::varchar[]", "'{a,b}'::char(2)[]",
                "array['a']::name[]", "'{a}'::\"char\"[]", "array['\\x0102'::bytea, null]", "'{2026-11-22,NULL}'::date[]", "'{08:06:59.5}'::time[]", "'{08:06:59+09}'::timetz[]", "array['2026-11-22 08:06:00.25']::timestamp[]",
                "array['2026-11-22 08:06:00+09']::timestamptz[]", "array['0f8fad5b-d9cb-469f-a165-70867728950e']::uuid[]", "array['{\"a\": 1}']::jsonb[]", "array['{\"a\": 1}']::json[]", "array['<a/>']::xml[]", "'{1,2}'::oid[]",
                "array['1 day']::interval[]", "'{sad,NULL,\"hap,py\"}'::pg_temp.mood[]", "'{1,2}'::pg_temp.ints", "array[row(1,'x')::pg_temp.pair]", "'{(1,1),(0,0);(3,3),(2,2)}'::box[]", "'{\"(1,2)\"}'::point[]", "array['10.0.0.1']::inet[]",
                "'1 2 3'::int2vector", "'1 2'::oidvector", "'{}'::int[]", "'{{1,2},{3,NULL}}'::int[]", "'{{{a},{b}},{{c},{d}}}'::text[]", "'[0:2]={1,2,3}'::int[]", "'[2:3][-1:0]={{1,2},{3,4}}'::int[]", "null::int[]", "array['[1,5)']::int4range[]", "'{[1,5)}'::int4multirange", "'{{1,2}}'::bytea[]" };
            for (String literal : literals) {
                try (ResultSet r = s.executeQuery("select " + literal)) {
                    r.next();
                    ResultSetMetaData m = r.getMetaData();
                    System.out.println("== " + literal + " column " + m.getColumnType(1) + " " + m.getColumnTypeName(1) + " " + m.getColumnClassName(1) + " precision " + m.getPrecision(1) + " scale " + m.getScale(1) + " size " + m.getColumnDisplaySize(1) + " signed " + m.isSigned(1) + " case " + m.isCaseSensitive(1));
                    ask(" getString", () -> r.getString(1));
                    ask(" getObject", () -> { Object o = r.getObject(1); return o == null ? null : o instanceof java.sql.Array ? "ARRAY " + o : o; });
                    ask(" getArray.getArray", () -> { java.sql.Array a = r.getArray(1); return a == null ? null : a.getArray(); });
                    ask(" base", () -> { java.sql.Array a = r.getArray(1); return a == null ? null : a.getBaseType() + " " + a.getBaseTypeName(); });
                }
            }
            System.out.println("== getArray of what is none");
            for (String literal : new String[] { "1", "'x'::text", "'{1,2}'::text", "'{\"a\":1}'::jsonb" }) {
                try (ResultSet r = s.executeQuery("select " + literal)) { r.next(); ask(literal, () -> r.getArray(1)); ask(literal + " base", () -> r.getArray(1).getBaseTypeName()); ask(literal + " array", () -> r.getArray(1).getArray()); }
            }
            System.out.println("== parts, result sets, free");
            try (ResultSet r = s.executeQuery("select '{10,NULL,30,40}'::int[], '{{1,2},{3,4},{5,6}}'::int[], '{}'::int[], '{a,b}'::text[]")) {
                r.next();
                java.sql.Array a = r.getArray(1);
                ask("getArray(2,2)", () -> a.getArray(2, 2));
                ask("getArray(1,0)", () -> a.getArray(1, 0));
                ask("getArray(2,9)", () -> a.getArray(2, 9));
                ask("getArray(0,1)", () -> a.getArray(0, 1));
                ask("getArray(5,1)", () -> a.getArray(5, 1));
                ask("getArray(5,0)", () -> a.getArray(5, 0));
                ask("getArray(1,-1)", () -> a.getArray(1, -1));
                ask("getArray(map)", () -> a.getArray(new HashMap<>()));
                ask("getArray(null map)", () -> a.getArray((Map<String, Class<?>>) null));
                ask("getArray(map 1)", () -> a.getArray(Map.of("int4", String.class)));
                ask("getResultSet", () -> rows(a.getResultSet()));
                ask("getResultSet(2,2)", () -> rows(a.getResultSet(2, 2)));
                ask("getResultSet(2,9)", () -> rows(a.getResultSet(2, 9)));
                ask("getResultSet type", () -> a.getResultSet().getType());
                ask("getResultSet statement", () -> a.getResultSet().getStatement());
                java.sql.Array b = r.getArray(2);
                ask("2d getArray(2,1)", () -> b.getArray(2, 1));
                ask("2d getResultSet", () -> rows(b.getResultSet()));
                ask("empty getArray", () -> r.getArray(3).getArray());
                ask("empty getResultSet", () -> rows(r.getArray(3).getResultSet()));
                ask("text getResultSet", () -> rows(r.getArray(4).getResultSet()));
                ask("getObject(Array.class)", () -> r.getObject(1, java.sql.Array.class));
                ask("getObject(Integer[].class)", () -> r.getObject(1, Integer[].class));
                ask("getObject(int[].class)", () -> r.getObject(1, int[].class));
                ask("getObject(String.class)", () -> r.getObject(1, String.class));
                ask("getObject(Object.class)", () -> r.getObject(1, Object.class));
                ask("getObject(List.class)", () -> r.getObject(1, List.class));
                ask("toString", () -> a.toString());
                ask("equals", () -> a.equals(r.getArray(1)));
                a.free();
                ask("freed getArray", () -> a.getArray());
                ask("freed getBaseType", () -> a.getBaseType());
                ask("freed getBaseTypeName", () -> a.getBaseTypeName());
                ask("freed getResultSet", () -> a.getResultSet());
                ask("freed toString", () -> a.toString());
                ask("freed free", () -> { a.free(); return "ok"; });
            }
            System.out.println("== made by the program");
            Object[][] made = { { "int4", new Object[] { 1, null, 3 } }, { "integer", new Integer[] { 1 } }, { "INT4", new Integer[] { 1 } }, { "int", new Integer[] { 1 } }, { "bigint", new Long[] { 1L } }, { "text", new String[] { "a", null, "", "b c", "q\"q", "b\\s", "{}", "NULL", "null", "a,b", " x", "タブ\t" } },
                { "varchar", new String[] { "a" } }, { "character varying", new String[] { "a" } }, { "numeric", new Object[] { new BigDecimal("1E+3"), 2, 1.5 } }, { "float8", new Double[] { 1.5, Double.NaN, Double.POSITIVE_INFINITY } }, { "bool", new Boolean[] { true, false } }, { "boolean", new Boolean[] { true } },
                { "bytea", new byte[][] { { 1, 2 }, { } } }, { "date", new Object[] { java.sql.Date.valueOf("2026-11-22"), java.time.LocalDate.of(2026, 11, 23) } }, { "time", new Object[] { Time.valueOf("08:06:59") } }, { "timestamp", new Object[] { Timestamp.valueOf("2026-11-22 08:06:00.25") } }, { "timestamptz", new Object[] { Timestamp.valueOf("2026-11-22 08:06:00.25") } },
                { "uuid", new UUID[] { UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e") } }, { "jsonb", new String[] { "{\"a\": 1}" } }, { "pg_temp.mood", new String[] { "sad", "hap,py" } }, { "mood", new String[] { "sad" } }, { "nowhere", new String[] { "sad" } }, { "int4[]", new Object[] { 1 } }, { "_int4", new Object[] { 1 } }, { "int4", new Integer[][] { { 1, 2 }, { 3, null } } }, { "text", new String[][] { { "a", "b" }, { "c" , null} } },
                { "int4", new Object[] { new int[] { 1, 2 }, new int[] { 3, 4 } } }, { "int4", new Object[0] }, { "int4", null }, { "int4", new Object[] { "x" } }, { "text", new Object[] { 1, 'c', 2L } }, { "box", new String[] { "(1,1),(0,0)", "(3,3),(2,2)" } }, { "inet", new String[] { "10.0.0.1" } } , { "varchar(3)", new String[] { "abcdef" } }, { "numeric(4,1)", new Object[] { 1.25 } }, { "\"char\"", new String[] { "a" } } };
            for (Object[] m : made) {
                String name = (String) m[0];
                Object[] elements = (Object[]) m[1];
                String what = name + " " + show(elements);
                ask(what, () -> { java.sql.Array a = c.createArrayOf(name, elements); return a == null ? null : a.getBaseType() + " " + a.getBaseTypeName() + " " + a + " " + show(a.getArray()); });
                ask("   as parameter", () -> { try (PreparedStatement p = c.prepareStatement("select ?, pg_typeof(?)::text")) { java.sql.Array a = c.createArrayOf(name, elements); p.setArray(1, a); p.setArray(2, a); try (ResultSet r = p.executeQuery()) { r.next(); return r.getString(1) + " " + r.getString(2); } } });
            }
            System.out.println("== parameters");
            s.execute("create temporary table held (id serial, ints int[], texts text[])");
            java.sql.Array ints = c.createArrayOf("int4", new Object[] { 1, 2 });
            try (PreparedStatement p = c.prepareStatement("select ?, pg_typeof(?)::text")) {
                Object[][] given = { { "setObject(array)", ints, null }, { "setObject(array, ARRAY)", ints, Types.ARRAY }, { "setObject(array, OTHER)", ints, Types.OTHER }, { "setObject(Integer[])", new Integer[] { 1, null }, null }, { "setObject(Integer[], ARRAY)", new Integer[] { 1, null }, Types.ARRAY }, { "setObject(int[])", new int[] { 1, 2 }, null }, { "setObject(int[], ARRAY)", new int[] { 1, 2 }, Types.ARRAY },
                    { "setObject(long[])", new long[] { 1, 2 }, null }, { "setObject(short[])", new short[] { 1, 2 }, null }, { "setObject(double[])", new double[] { 1, 2 }, null }, { "setObject(float[])", new float[] { 1, 2 }, null }, { "setObject(boolean[])", new boolean[] { true }, null }, { "setObject(String[])", new String[] { "a", "b,c" }, null }, { "setObject(String[], ARRAY)", new String[] { "a" }, Types.ARRAY }, { "setObject(UUID[])", new UUID[] { UUID.fromString("0f8fad5b-d9cb-469f-a165-70867728950e") }, null }, { "setObject(Long[])", new Long[] { 1L }, null }, { "setObject(Double[])", new Double[] { 1.0 }, null }, { "setObject(Object[])", new Object[] { 1 }, null },
                    { "setObject(BigDecimal[])", new BigDecimal[] { new BigDecimal("1.5") }, null }, { "setObject(byte[][])", new byte[][] { { 1 } }, null }, { "setObject(int[][])", new int[][] { { 1, 2 }, { 3, 4 } }, null }, { "setObject(Date[])", new java.sql.Date[] { java.sql.Date.valueOf("2026-01-02") }, null }, { "setObject(Timestamp[])", new Timestamp[] { Timestamp.valueOf("2026-01-02 03:04:05") }, null }, { "setObject(List)", List.of(1, 2), null }, { "setObject(Boolean[])", new Boolean[] { true }, null }, { "setObject(Short[])", new Short[] { 1 }, null }, { "setObject(Float[])", new Float[] { 1f }, null } };
                for (Object[] g : given) {
                    ask((String) g[0], () -> { for (int i = 1; i <= 2; i++) { if (g[2] == null) p.setObject(i, g[1]); else p.setObject(i, g[1], (Integer) g[2]); } try (ResultSet r = p.executeQuery()) { r.next(); return r.getString(1) + " " + r.getString(2); } });
                }
                ask("setArray(null)", () -> { p.setArray(1, null); p.setArray(2, null); try (ResultSet r = p.executeQuery()) { r.next(); return r.getString(1) + " " + r.getString(2); } });
                ask("setNull(ARRAY)", () -> { p.setNull(1, Types.ARRAY); p.setNull(2, Types.ARRAY); try (ResultSet r = p.executeQuery()) { r.next(); return r.getString(1) + " " + r.getString(2); } });
                ask("setNull(ARRAY, _int4)", () -> { p.setNull(1, Types.ARRAY, "_int4"); p.setNull(2, Types.ARRAY, "_int4"); try (ResultSet r = p.executeQuery()) { r.next(); return r.getString(1) + " " + r.getString(2); } });
            }
            try (PreparedStatement p = c.prepareStatement("insert into held (ints, texts) values (?, ?) returning ints, texts")) {
                ask("insert", () -> { p.setArray(1, ints); p.setArray(2, c.createArrayOf("varchar", new String[] { "x" })); try (ResultSet r = p.executeQuery()) { r.next(); return r.getString(1) + " " + r.getString(2); } });
                ask("insert null", () -> { p.setNull(1, Types.ARRAY); p.setArray(2, null); try (ResultSet r = p.executeQuery()) { r.next(); return r.getString(1) + " " + r.getString(2); } });
                ask("insert foreign", () -> { p.setArray(1, new Foreign()); p.setNull(2, Types.OTHER); try (ResultSet r = p.executeQuery()) { r.next(); return r.getString(1) + " " + r.getString(2); } });
                ask("insert read", () -> { try (ResultSet h = s.executeQuery("select ints, texts from held where id = 1")) { h.next(); p.setArray(1, h.getArray(1)); p.setArray(2, h.getArray(2)); } try (ResultSet r = p.executeQuery()) { r.next(); return r.getString(1) + " " + r.getString(2); } });
                ask("insert getObject", () -> { try (ResultSet h = s.executeQuery("select ints, texts from held where id = 1")) { h.next(); p.setObject(1, h.getObject(1)); p.setObject(2, h.getObject(2)); } try (ResultSet r = p.executeQuery()) { r.next(); return r.getString(1) + " " + r.getString(2); } });
                ask("metadata", () -> { ParameterMetaData m = p.getParameterMetaData(); return m.getParameterType(1) + " " + m.getParameterTypeName(1) + " " + m.getParameterClassName(1); });
            }
            try (PreparedStatement p = c.prepareStatement("select count(*) from generate_series(1, 5) g where g = any(?)")) { ask("any", () -> { p.setArray(1, ints); try (ResultSet r = p.executeQuery()) { r.next(); return r.getInt(1); } }); }
            try (PreparedStatement p = c.prepareStatement("select count(*) from unnest(?) g")) { ask("unnest", () -> { p.setArray(1, ints); try (ResultSet r = p.executeQuery()) { r.next(); return r.getInt(1); } }); }
        }
    }

    static class Foreign implements java.sql.Array {
        public String getBaseTypeName() { return "int4"; }
        public int getBaseType() { return Types.INTEGER; }
        public Object getArray() { return new Integer[] { 7, 8 }; }
        public Object getArray(Map<String, Class<?>> map) { return getArray(); }
        public Object getArray(long index, int count) { throw new UnsupportedOperationException(); }
        public Object getArray(long index, int count, Map<String, Class<?>> map) { throw new UnsupportedOperationException(); }
        public ResultSet getResultSet() { throw new UnsupportedOperationException(); }
        public ResultSet getResultSet(Map<String, Class<?>> map) { throw new UnsupportedOperationException(); }
        public ResultSet getResultSet(long index, int count) { throw new UnsupportedOperationException(); }
        public ResultSet getResultSet(long index, int count, Map<String, Class<?>> map) { throw new UnsupportedOperationException(); }
        public void free() { }
        public String toString() { return "{7,8}"; }
    }
}
