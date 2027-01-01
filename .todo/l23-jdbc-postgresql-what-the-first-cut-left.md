# l23. jdbc-postgresql: what the first cut left

Difficulty: Medium

`jdbc-postgresql/` (`.kb/jdbc-postgresql.md`, made by l01 on 2026-11-22) is written from
PostgreSQL's protocol documentation, the RFCs and the JDBC specification; pgjdbc's source is
not its model, pgjdbc run beside it is the oracle (`PostgresDriverTest`). It knows nothing
of rontolisp, and every item below has to keep compiling from source on the four targets.
Each is refused by name today unless it says otherwise.

Done: every fact of `DatabaseMetaData`, `ResultSetMetaData`, `PostgresDataSource`
(2026-11-24); TLS through `javax.net.ssl`, `sslrootcert`, channel binding (2026-11-29);
arrays (in `jdbc-spin-postgres` too), a large result in pieces under `setFetchSize`, every
question of the catalog, `infinity` and `24:00:00`, the members with a `Calendar`, the
escapes of JDBC after `setEscapeProcessing(true)` (2027-01-01). What each decided, costs and
answers beside pgjdbc is in `.kb/jdbc-postgresql.md`.

**The limit of every item: a program that does not use it stays as it is.** A component that
logs in and runs one query (the artefacts' `driver/Hello`, `--optimize=size`) was 151,641 B
on 2027-01-01 before the items of that day and 151,717 after them; a hook a program sets by the
call that asks for the feature (`Pieces`, `Escapes`) is how they stayed out of it.

Left, in the order programs are likely to meet them:

- **A client certificate** (`sslcert`, `sslkey`, `sslpassword`: PEM / DER PKCS-8 and
  PKCS-12 by the file's extension, pgjdbc's documentation; a `KeyManager` in `Tls`), refused
  by name today, as are `sslfactory` and `sslhostnameverifier`. On the subset it waits with
  the rest of TLS on `.todo/l15`.
- **A server-side prepared statement after n runs** (a named statement, Close; what a
  pooler in front of the server and a changed table do to it decides the default). Measure a
  statement run many times first: each run sends its text and is parsed again.
- **`CallableStatement`** (`prepareCall`, `{call ..}`, `{? = call ..}`), which Spring's
  `SimpleJdbcCall` needs; `getProcedures` and the parameters' questions answer already.
- **`SQLXML`, large objects, `Blob` / `Clob`** over `bytea` / `text`.
- **COPY** (`COPY FROM STDIN` / `TO STDOUT` have no JDBC surface: an API of the driver's
  own), LISTEN / NOTIFY (notifications are dropped today).
- **`getParentLogger`** (the driver's and the data source's) and the JDBC log: the subset's
  `java.util.logging` is there since l78 (`.kb/java-frontend.md`, "java.util.logging").
- **More than one host in a URL, the GSS and SSPI logins, binary transfer** (measure whether
  text costs anything first).
- **`jdbc-spin-postgres` lacks** what this driver has since 2027-01-01 but the arrays: the
  catalog past the tables' questions, the escapes, `infinity` (the host itself fails on it:
  `.kb/jdbc-spin-postgres.md`). Only if a program there asks.
- **The move to a repository of its own** (user decision), its release to Maven Central
  (SNAPSHOTs are deployed already: `.kb/session-workflow.md`, "The deploy job"), and the
  version `PostgresDriver` answers.
