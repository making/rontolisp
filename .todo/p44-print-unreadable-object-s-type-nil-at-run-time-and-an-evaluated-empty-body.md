# `print-unreadable-object`: a `:type` that is nil at run time, and an evaluated empty body

Difficulty: Medium

1. `(print-unreadable-object (5 s :type v) ...)` with `v` nil prints the type on every backend (`#<INTEGER b>`; SBCL
   `#<b>`): `LispMacroExpander.expandPrintUnreadableObject` tests the form of the argument, not its value.
2. `(eval '(print-unreadable-object (5 s :type t)))` prints `#<INTEGER >` in a compiled program, `#<INTEGER>` on the
   interpreter and from a compiled call: `%eval-print-unreadable` always has a body, the call of its thunk.

The type's name is written by code inlined at each typed site, about 1.2 KB of wasm. A second typed arm in
`%eval-print-unreadable` for the empty body cured the second at +1,263 B raw (1,055,752 -> 1,057,015, 2026-12-25) in
every program evaluating forms it reads, because its two typed arms no longer fold into one; not taken.

Plan: the type's name in one injected defun both a call and the row reach, so that a `:type` known at run time and an
empty body are a test beside it; then measure a program with one typed site, which must not grow.

Exit: both answer alike on all four backends, no larger on wasm.
