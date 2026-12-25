# Pretty-printing to a closed stream is no `stream-error`

Difficulty: Low

`(pprint-logical-block (s x) ...)`, `pprint-fill`, `pprint-linear` and `pprint-tabular` to a closed string output
stream, or to nil with `*standard-output*` bound to one: a `stream-error` in SBCL 2.2.9; here a `simple-error` on the
interpreter (`%STRING-STREAM-CONTENTS expects a string output stream`) and on the JVM (a null reference), and a **trap**
on Preview 1 and the component (2026-12-25). `pprint` itself is right.

Plan: the rows first, in ci-spec `stream-operators-refuse-a-closed-stream` (`csr-rows`, `csr-variable-rows`). Then the
destination goes through `(%check-stream s 'op t)`, which `StreamOperandChecks` turns into the stream nil stands for
(`.kb/error-handling.md`, "The stream nil stands for"): the three prelude functions and the block's expansion
(`.kb/pretty-printer.md`). Measure: a program that prints no block to a stream it names stays byte-identical.

Exit: every row is a `stream-error` on the four backends.
