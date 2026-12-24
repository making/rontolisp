# One table of the functions' names for `_lookup` and `_fun_name`

Difficulty: Medium

`_lookup` (a symbol's name -> the function's number) and `_fun_name` (a number -> the name printed)
each have rows of the same names: 24 bytes a function that both hold. Since the values are numbered
last (`.kb/optimize-dead-code-elimination.md`, "The numbers of the function values"), the numbers can
go by the table: a name stands at its function's number, and one table serves both.

Built and measured, not in the tree: `.todo/artefacts/p21-one-table-of-the-functions-names/tree.diff`
(against `4e03fc0a3`, its `.kb` text included). Few names are rows of 12 bytes, many are columns of 4
bytes a name, and where a name's place cannot be its number (the off level, a report's shape) each
reader has rows of its own; the form is chosen by the bytes of the two bodies and of the data, a
body's byte counted as 8 of the data's in a packed module.

Measured 2026-12-24 on `4e03fc0a3` (raw / `gzip -9 -n`):

| module | two tables | one |
| --- | --- | --- |
| hello-ningle's Worker | 1,293,616 / 522,897 | 1,283,459 / 512,784 |
| hello-clack's | 651,808 / 276,992 | 646,542 / 271,711 |
| hello-tiny-routes' | 679,993 / 289,406 | 675,090 / 284,378 |
| `HttpServer`'s Worker (`examples/java/http/Server.java`) | 166,985 / 78,824 | **166,988** / 78,823 |
| the corpus of 95 modules | 39,136,673 / 15,459,501 | 39,054,977 / 15,377,235 |

73 of the 95 are smaller, 20 the same bytes, two larger by 3 B (the one program above, twice); gzip
is larger on nine, by 1-84 B. The Java modules gain 0-128 B, the 13 Lisp Workers 4.8-10.2 KB. The
three Workers answer their requests, and the ci-spec corpus as one program (default level, `size`,
both as components) prints its 10,496 lines, as before.

## Plan

- **The two larger modules.** Code -13 B, packed data +16: with few names the gain is below what a
  changed byte does to the pack's stream, so no estimate of the data's bytes decides it. Leave a
  module its two tables where the estimate is less than some 100 B better: the Lisp Workers keep all
  of the gain, and nearly every other module is the bytes it was.
- The corpus again (no module larger), the tests of `am.ik.wasm` and `codegen.wasm`, the native
  verification (`CiSpecE2eTest`), the sizes and the pins in `.kb`.

## Exit

No module of the corpus larger, the answers the same on the four backends, the sizes in
`.kb/optimize-dead-code-elimination.md`; or the numbers there that say why not.
