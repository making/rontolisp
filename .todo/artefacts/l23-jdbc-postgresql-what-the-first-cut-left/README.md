Probes of what `jdbc-postgresql` answers and what pgjdbc 42.7.14 answers beside it, against
PostgreSQL 17 (`docker run --rm -p 127.0.0.1:33019:5432 -e POSTGRES_HOST_AUTH_METHOD=trust
postgres:17-alpine`). pgjdbc is run, its source not read.

- `driver/`: `Hello` (a login, a query), `Tour` (the types, a transaction, batches, several
  results, a scrolling result set, the metadata, the refusals) and `Bulk` (10,000 rows read
  and walked): the programs the sizes and the four targets are measured on.
- `arrays/`: `Arrays` (`java -cp DRIVER Arrays.java URL DRIVER-CLASS`): each element type's Java
  array, base type and name, dimensions, bounds, `NULL`, parts, result sets, `createArrayOf`,
  `setArray`, `setObject`; `pgjdbc.txt` is pgjdbc's output. `Foreign`: which members a driver
  calls of an `Array` of another class.

| what | from |
|---|---|
| an array's text (braces, quotes, backslashes, `NULL`, bounds), the delimiter `typdelim` | PostgreSQL 17 documentation, 8.15.6 "Array Input and Output Syntax", 51 `pg_type` |
| an array type's number and its elements' | the server's `pg_type` (`typarray`) |
| SQL's names of the types (`integer`, `double precision`, ..) | the same, 8 "Data Types", table 8.1 |
| an index from 1, at most `count` elements, `INDEX` / `VALUE`, `free` | `java.sql.Array`'s Javadoc |
| `Short[]` of an `int2[]`, `Types.ARRAY` and `java.sql.Array` of a column, which Java arrays `setObject` takes, a count of elements past the end | `arrays/pgjdbc.txt` (the last refused there, answered here as the Javadoc says) |
