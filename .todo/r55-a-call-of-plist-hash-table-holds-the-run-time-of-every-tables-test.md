# A call of `plist-hash-table` holds the run time of every table's test

Difficulty: Medium

`rontolisp:plist-hash-table` and `alist-hash-table` (`LispPreludeLibrary`) hand their `&rest` to `#'make-hash-table`, a
computed `:test` (`.kb/hash-tables.md`): the module holds the `eq`, `eql`, `equal` and `equalp` arms of
`%make-hash-table-by-test`, the identity slots and the fold of `equalp` with them, whatever the calls write. They write
it literally:

- every map and set literal of a Clojure program asks `:test 'equal` (`ClojureCollectionLowering`, `clojure.lisp`);
- a transport's head (`%http-reactor-envelope` of `http-reactor.lisp`, `%host-fetch-request` of `HostFetchLibrary`) and
  the examples' own JSON objects ask none, which is `eql`. The head is read by `%json-stringify-head` alone, which
  writes the same text from an `equal` table: with no `eql` table left, a Java Worker reads its objects' numbers from
  their slots too (`.kb/java-frontend.md`, "An object's identity number on wasm").

Measured 2027-01-02, raw B (gzip -9 0.8 to 4.1 KB less), at `--optimize=size` but where `closed` is said. `equal`: the
prelude's function makes an `equal` table. Head: the head alone is an `equal` table. Head, `eql`: and the prelude's
function makes an `eql` one.

| program | now | |
| --- | --- | --- |
| Clojure collections / state / ring component | 115,315 / 74,525 / 175,178 | `equal`: -4,238 / -6,041 / -3,510 |
| hello-clack, hello-tiny-routes | 136,337, 142,328 | head: -3,020, -3,029 |
| `java/http/Server.java`, hello-servlet, hello-mvcfn | 88,879, 117,880, 144,251 | head: -4,135, -2,967, -2,172 |
| hello-servlet, hello-mvcfn, `closed` | 95,139, 114,924 | head: -5,174, -4,305 |
| hello-config, hello-blobstore | 91,971, 87,474 | head: -4,170, -5,096 |
| httpbin-tiny-routes, dog-fetcher | 155,397, 146,682 | head: +30, +28; head, `eql`: -1,924, -1,945 |
| dog-relay, btc-ticker | 146,642, 140,356 | head: +9, +28; head, `eql`: -1,967, -2,046 |
| httpbin-clack | 141,576 | head: +20; head, `eql`: +14, `alist-hash-table` as it is |

## Plan

1. A call whose `make-hash-table` arguments are literal makes its table with that `make-hash-table`: one function a
   test asked for, or the prelude's with the test written where every call of the program writes the same one. A call
   with a computed argument, `#'plist-hash-table` and a program that evaluates forms keep the prelude's.
2. The two heads ask an `equal` table. `ReactorEnvelopeTest` reads the keys out of the defun's text,
   `HostFetchLibraryTest` the generated source.
3. No program may grow: a Worker with tables of its own pays the second function (httpbin-clack is the one to watch).
   alexandria's `plist-hash-table` and `alist-hash-table` are a user's defuns of the same shape, a later lever.
4. The answers stay the same on the four backends; the JVM output loses the arms too. Measure its rows.
5. `.kb/hash-tables.md` ("A computed `:test`"), `.kb/json.md`, `.kb/java-frontend.md` (which programs keep the
   table).
