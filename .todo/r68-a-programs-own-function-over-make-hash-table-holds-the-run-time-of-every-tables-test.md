# A program's own function over `make-hash-table` holds the run time of every table's test

Difficulty: Medium

alexandria's `plist-hash-table` and `alist-hash-table` are defuns of the shape of the prelude's two:
`(plist &rest hash-table-initargs)`, and `(apply #'make-hash-table hash-table-initargs)` in the body. That is a test
computed at run time (`.kb/hash-tables.md`, "A computed `:test`"): a program calling one holds the `eq`, `eql`, `equal`
and `equalp` tables whatever its calls write, where a call of the prelude's holds the one it writes
(`LiteralTestTables`).

Measured 2027-01-02 at `--optimize=size`, raw / gzip -9, the calls sent to the prelude's functions of one test and
alexandria's two defuns dropped:

| program | now | one test |
| --- | --- | --- |
| `alexandria:plist-hash-table` of two strings, `:test 'equal`, and a `gethash` | 11,895 / 6,953 | 7,675 / 3,932 |
| `alexandria:alist-hash-table` of the same, its `hash-table-keys` sorted | 26,968 / 14,793 | 19,022 / 9,256 |
| hello-ningle's Worker (two calls, of quri and another library) | 456,980 / 235,847 | 456,344 / 235,660 |

## Plan

1. A top-level `defun` whose `&rest` parameter stands once in its body, as the last argument of
   `(apply #'make-hash-table rest)`: a call whose tail is literal (`LiteralTestTables.Calls.literalTest`) goes to a copy
   of it that writes the test at its own `make-hash-table`. Where every call writes the same test, the function itself
   is changed and nothing is copied.
2. All or none, as the prelude's: a call with a computed tail, the function as a value, a name made of a string, another
   definition of it and a computed `:test` elsewhere keep the function as it is.
3. No program may grow (two copies of a function with a longer body than the prelude's is where one could), and the
   answers stay the same on the four backends. Measure the JVM's rows too.
