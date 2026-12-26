# q12. A wasm Java program's string-hash table holds every string it ever hashed

Difficulty: Medium

`%java-hash-cache` (`java.lisp`, wasm but for `--no-wasi`; `.kb/java-frontend.md`, "A string's hash
is kept by the string object") is an eq table nothing leaves: a `--native` server or a component whose
instance serves many requests grows by every string it hashes, and a program of fresh strings is
slower than with no table. Preview 1, `("a string of some length, number " + i).hashCode()` in a loop
(2026-12-26):

| fresh strings | with the table | with the plain read |
|---|---|---|
| 100,000 | 0.30 s, 52 MB | 0.16 s, 64 MB |
| 1,000,000 | 4.35 s, 281 MB | 0.88 s, 52 MB |
| 3,000,000 | 21.0 s, 1,071 MB | 2.6 s, 52 MB |

The program: 24,084 B with the table, 18,727 with the plain read. What the table is for is the same
objects asked again: the first request of a closed `spring-boot-webmvc` component, CPU 1,610 ->
1,130 ms.

The likely way: the string struct (type 4, `WasmLispCompiler`'s type section) already has a
`(mut i32) hash` field, 0 until `_hash` fills it (`STRING_HASH_FIELD`). Either `_hash` folds a string
to the sum `String.hashCode()` specifies -- one memo for `equal` tables and Java alike, read by a
`%string-hash` of wasm's own (the interpreter and the JVM have the primitive) -- or, where that costs
the `equal` tables, a table of bounded size. The first drops the eq table from a program that needs
none for anything else, so it may be smaller; it would also give the Workers the memo. Measure raw /
gzip -9 (hello-clack, httpbin's Worker, spring-di, `spring-boot-webmvc`) and the first request.
