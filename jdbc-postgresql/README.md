# jdbc-postgresql

A JDBC driver for PostgreSQL with no dependency: it takes the URLs that start with
`jdbc:postgresql:` and speaks the frontend/backend protocol, version 3.0, over a plain
socket. It is written from PostgreSQL's protocol documentation, RFC 5802 / 7677 (SCRAM)
and the JDBC specification. It implements a part of JDBC 4.3 and claims no compliance.

```java
try (Connection connection = DriverManager.getConnection("jdbc:postgresql://localhost:5432/shop", "alice", "secret");
        PreparedStatement select = connection.prepareStatement("select name from items where id = ?")) {
    select.setInt(1, 42);
    try (ResultSet rows = select.executeQuery()) {
        while (rows.next()) {
            System.out.println(rows.getString("name"));
        }
    }
}
```

`DriverManager` finds the driver through `META-INF/services/java.sql.Driver`: a program
names no class of it. It is `am.ik.jdbc:jdbc-postgresql` on Maven Central
([versions](https://central.sonatype.com/artifact/am.ik.jdbc/jdbc-postgresql)): a program
written for another PostgreSQL driver changes its dependency and keeps its URL. The
package is `@NullMarked` (JSpecify): what may be null is `@Nullable`, as a `ResultSet`
getter's answer for SQL `NULL`. The annotations are a `provided` dependency, which
nothing needs where the classes run.

- **URL**: `jdbc:postgresql:database`, `jdbc:postgresql://host[:port]/[database]`, an IPv6
  address in brackets, `?name=value&name=value` after it (percent-encoded UTF-8). A setting
  of the URL wins over the same one of the properties. The settings read: `user`,
  `password`, `ApplicationName`, `options`, `connectTimeout`, `loginTimeout`,
  `socketTimeout` (seconds), `sslmode`, `ssl`, `sslrootcert`, `channelBinding`.
- **TLS** (`javax.net.ssl`), as `sslmode` asks: `disable`; `allow` (in the clear, over TLS
  when the server refuses that); `prefer`, the default (over TLS when the server takes it);
  `require`; `verify-ca` (the chain checked up to the roots of `sslrootcert`, a file of PEM
  certificates, by default `~/.postgresql/root.crt`, or `system` for the run time's own);
  `verify-full` (and the certificate names the host). `ssl=true` is `verify-full`. Below
  `verify-ca` the certificate is not checked. A SCRAM-SHA-256 login over TLS binds the channel
  (SCRAM-SHA-256-PLUS, `tls-server-end-point`) when the server offers it; `channelBinding`
  is `prefer`, `require` or `disable`. On a run time without `javax.net.ssl`, `prefer` and
  `allow` connect in the clear and the modes from `require` on are refused.
- **Logins**: `trust`, `password`, `md5`, SCRAM-SHA-256.
- **Statements**: a `Statement` runs its text as it is and may hold several commands; a
  `PreparedStatement` sends its parameters apart from the text, typed by their setters;
  batches, the rows written (`RETURN_GENERATED_KEYS`, column names), `setMaxRows`,
  `setQueryTimeout` (the server's `statement_timeout`), `cancel()`. JDBC's escapes
  (`{d '2027-01-02'}`, `{fn ucase(name)}`, `{limit 5}`, ..) are read by a statement after
  `setEscapeProcessing(true)`, and not before: the server refuses a brace.
- **Results**: every row is read with its result, or, under `setFetchSize(n)` inside a
  transaction (`setAutoCommit(false)`) and for a result set that moves forward only, `n`
  rows at a time, which is all the program then holds; those rows end with the transaction.
  A result set walks forward or both ways and updates nothing. Values are read as the
  `java.lang`, `java.math`, `java.sql`, `java.time` and `java.util.UUID` classes; a type of
  the server's own (json, an interval) is its text. `infinity` is `LocalDate.MAX`,
  `LocalDateTime.MAX` or `OffsetDateTime.MAX` (`-infinity` the `MIN`) and the time `24:00:00`
  `LocalTime.MAX`, read and written.
- **Arrays** of every type and of any number of dimensions: `getArray` and `getObject`
  answer a `java.sql.Array`, whose `getArray()` is a Java array of the elements' class
  (`Integer[]`, `String[]`, `Integer[][]` for two dimensions). `createArrayOf` takes the
  elements' type by the server's name or SQL's (`int4`, `integer`, `app.mood`), for
  `setArray`; `setObject` takes a Java array as it is (`Integer[]`, `int[]`, `String[]`, ..).
- **Transactions**: `setAutoCommit`, `commit`, `rollback`, savepoints, the isolation
  levels, read-only.
- **Errors**: an exception has the server's SQLSTATE and is of the class the JDBC
  specification gives it (`SQLSyntaxErrorException`,
  `SQLIntegrityConstraintViolationException`, `SQLTimeoutException`, ...).
- **Metadata**: `DatabaseMetaData` answers every fact (`supports*`, `getMax*`,
  `getSQLKeywords`, ...) and every question of the catalog: the tables, their columns, keys,
  indexes and privileges, the functions and procedures with their parameters, the types
  (`getTypeInfo`) and the ones a program makes (`getUDTs`, `getAttributes`);
  `ResultSetMetaData` tells a column's table and schema, whether it is nullable and whether
  the server numbers it (an identity or a serial column).
- **`PostgresDataSource`**: a `javax.sql.DataSource` with the bean properties `url`,
  `user` and `password`, for a pool or a container that is given a class name.

Not there yet: a client certificate (`sslcert`, `sslkey`), `sslfactory`,
`sslhostnameverifier`, `CallableStatement` (`{call ..}`), COPY, LISTEN / NOTIFY, large
objects, updatable result sets. Each is refused where it is asked for
(`SQLFeatureNotSupportedException`) rather than ignored.

A connection is used by one thread at a time; `Statement.cancel()` and `Connection.abort()`
may come from another.

```bash
../mvnw -f jdbc-postgresql/pom.xml spring-javaformat:apply test
```

The tests need Docker: they run against PostgreSQL 17, and ask pgjdbc the same statements
beside the driver where the specification leaves an answer open.
