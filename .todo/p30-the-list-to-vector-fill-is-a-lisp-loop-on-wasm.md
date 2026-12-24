# The list-to-vector fill is a Lisp loop over generic accesses on wasm

Difficulty: Medium

`%seq-list-to-vector` (`.kb/seq-conversion-runtime.md`) is `(make-array (length l))` and a `do` that
stores each element through the subscript check, the generic setter and the generic `+`. On wasm that is
111 B of a `--optimize=size` Worker, and a small program at the default level that has no array of its
own gets the general array accesses from it.

Prototype, measured 2026-12-24 on `f2e2ed858`, raw / `gzip -9`: a function of
`WasmBulkRuntimeBuilder` (`_seq_len`, `array.new_default`, one loop, `_vec_of`; 55 B) called where the
injected defun is.

| | now | prototype |
| --- | --- | --- |
| `(coerce l 'vector)` | 5,285 / 2,373 | 4,168 / 1,792 |
| `(reverse s)`, `(remove c s)` | 7,101 / 3,126 | 6,578 / 2,962 |
| `(reverse v)` | 6,663 / 2,950 | 5,753 / 2,630 |
| `(reverse s)` under a `handler-case` | 23,444 / 8,899 | 21,418 / 8,167 |
| httpbin's Worker | 123,690 / 54,681 | 123,651 / 54,654 |
| `examples/java/http/Server.java`'s | 161,457 / 76,617 | 161,416 / 76,578 |
| hello-clack's | 613,067 / 259,491 | 613,087 / 259,463 |
| zlib | 64,060 / 28,695 | the same |

hello-clack's grows by 20 B raw: `_vec_of` (70 B) had one caller there and was inlined into it, and a
second one makes it a function of its own.

Plan:

1. Make the vector's cell without a second caller of `_vec_of`: by `_vec_sync`, which the
   `make-array` of the loop ends in too, or by the fill's own code. Measure both on hello-clack's.
2. `WasmLispCompiler` injects the other conversions only (`LispMacroExpander.seqConversionWrappers`); the
   JVM keeps the defun.
3. A gate that finds an array by scanning forms for `make-array` or `%aset` no longer sees the defun's:
   check each one that reads the injected definitions.
4. Measure the spring-boot-webmvc and spring-boot-rest-client Workers, which nobody has since strings
   are built once from their characters: `9753e3ba7~` against `20bceb47a` (`.kb/map-family.md`, "Size").
   hello-mvcfn-spring's is 652,898 -> 651,906 raw there; one of these two that is larger is this
   item's to bring down.

Exit: no module of the size report and no Spring Worker larger than before, the four backends alike, and
the numbers in `.kb/seq-conversion-runtime.md`.
