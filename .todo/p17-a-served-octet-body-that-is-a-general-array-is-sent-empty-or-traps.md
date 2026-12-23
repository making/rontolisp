# A served response body of octets that is a general array is sent empty, or traps

Difficulty: Medium

A handler's body may be an `(unsigned-byte 8)` vector. `%http-body-string` (`http-server.lisp`) admits
every such vector and hands it on as it is; what writes it takes the packed one only. One with a fill
pointer (what `vector-push-extend` builds), an adjustable or a displaced one, measured 2026-12-24:

| body | interpreter | JVM | `wasmtime serve` 51.0.0 | a Worker, streaming | a Worker, envelope |
| --- | --- | --- | --- | --- | --- |
| `(list 200 h v)` | **200, empty** | **200, empty** | trap, 500 | trap, 500 | sent |
| Clack's streaming writer | connection closed | **200, empty** | trap, 500 | trap, 500 | sent |

The writer is as divided about the other kinds: a general vector is 200 and empty on the JVM, closes the
connection on the interpreter and traps in a component; a list, of strings too, is 200 and empty on the
JVM and in a component; `(unsigned-byte 16)` elements are sent as an octet each by the interpreter and
the JVM and trap in a component. A number or a symbol closes the connection everywhere, and as
`(list 200 h v)` every other kind is the refusal's 500 everywhere.

`fetch`'s `:body` had the same three answers (`.kb/fetch-http.md`, "The request body").

Plan:

1. The table as cases of the served corpora, the packed vector beside them.
2. One rule where a body and a writer's chunk enter `http-server.lisp`: a packed copy (`(subseq v 0)`
   packs on every backend) of a vector `(vector (unsigned-byte 8))` admits, `%http-body-string`'s refusal
   for the rest. Measure whether passing a packed vector uncopied is worth its test.
3. The served examples raw and `gzip -9` before and after.

Exit: every transport sends the same octets or refuses in the same words, pinned; `.kb/http-server.md`
says so.
