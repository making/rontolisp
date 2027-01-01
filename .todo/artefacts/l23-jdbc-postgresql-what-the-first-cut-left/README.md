Probes of what `jdbc-postgresql` answers and what pgjdbc 42.7.14 answers beside it, against
PostgreSQL 17 (`docker run --rm -p 127.0.0.1:33019:5432 -e POSTGRES_HOST_AUTH_METHOD=trust
postgres:17-alpine`). pgjdbc is run, its source not read.

- `driver/`: `Hello` (a login, a query), `Tour` (the types, a transaction, batches, several
  results, a scrolling result set, the metadata, the refusals), `Bulk` (10,000 rows read and
  walked) and `Fetch` (`ROWS` rows read whole or in pieces of `SIZE`, both from the
  environment): the programs the sizes and the four targets are measured on.
- `arrays/`: `Arrays` (`java -cp DRIVER Arrays.java URL DRIVER-CLASS`): each element type's Java
  array, base type and name, dimensions, bounds, `NULL`, parts, result sets, `createArrayOf`,
  `setArray`, `setObject`; `pgjdbc.txt` is pgjdbc's output. `Foreign`: which members a driver
  calls of an `Array` of another class.
- `cursor/`: `Cursor` (the same arguments): result sets of 0 to 5 rows under a fetch size of 2,
  what each says of its place, the portals the server holds, closed early, over a commit, a
  rollback and a failure, with `setMaxRows`, several commands, `RETURNING`; `pgjdbc.txt` is
  pgjdbc's output. `Copy`: whether the session goes on after a COPY through a prepared
  statement.
- `catalog/`: `Catalog` (the same arguments, over the schema of `setup.sql`): the catalog's
  questions past the tables', each column's label and type and each row; `pgjdbc.txt` is
  pgjdbc's output.
- `moments/`: `Edges` (the same arguments) reads `infinity`, `24:00:00` and the first and last
  dates by every getter, with a `Calendar` too, and writes them back; `pgjdbc.txt` is pgjdbc's
  output. `Bc`: dates of the Julian calendar and before the first year through each setter.

| what | from |
|---|---|
| an array's text (braces, quotes, backslashes, `NULL`, bounds), the delimiter `typdelim` | PostgreSQL 17 documentation, "Array Input and Output Syntax", "System Catalogs" (`pg_type`) |
| an array type's number and its elements' | the server's `pg_type` (`typarray`) |
| SQL's names of the types (`integer`, `double precision`, ..) | the same, "Data Types" |
| an index from 1, at most `count` elements, `INDEX` / `VALUE`, `free` | `java.sql.Array`'s Javadoc |
| `Short[]` of an `int2[]`, `Types.ARRAY` and `java.sql.Array` of a column, which Java arrays `setObject` takes, a count of elements past the end | `arrays/pgjdbc.txt` (the last refused there, answered here as the Javadoc says) |
| the milliseconds of infinity, `MAX` and `MIN`, `LocalTime.MAX` for `24:00:00` | `moments/pgjdbc.txt` |
| a portal with a name, an Execute with a row limit, PortalSuspended, Close, a portal's life | PostgreSQL 17 documentation, "Message Flow" ("Extended Query"), "Message Formats" |
| when rows come in pieces | the page "Issuing a Query and Processing the Result" of pgjdbc's documentation; `cursor/pgjdbc.txt` |
| the catalog's labels, orders and constants | `java.sql.DatabaseMetaData`'s Javadoc |
| what a row of `pg_type`, `pg_proc`, `pg_attribute`, `pg_inherits` says, `aclexplode`, `acldefault`, the owner's grant option, a procedure returning no value, `void`, the serial types, the largest declared lengths | PostgreSQL 17 documentation, "System Catalogs", "System Information Functions", "Privileges", "User-Defined Procedures", "Pseudo-Types", "Data Types" |
| `returnValue`, `NAME_OID` as a specific name, `UNKNOWN`, a name with its schema for `getUDTs`, where a type's name takes its schema | `catalog/pgjdbc.txt` |
| a Sync passed over during copy-in | PostgreSQL 17 documentation, "Message Flow" ("COPY Operations"); `cursor/Copy` |
