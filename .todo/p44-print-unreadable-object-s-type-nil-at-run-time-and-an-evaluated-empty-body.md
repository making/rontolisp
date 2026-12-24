# `print-unreadable-object`: a `:type` that is nil at run time, and an evaluated empty body

Difficulty: Medium

1. `(print-unreadable-object (5 s :type v) ...)` with `v` nil prints the type on every backend (`#<INTEGER b>`; SBCL
   `#<b>`): `LispMacroExpander.expandPrintUnreadableObject` tests the form of the argument, not its value. Neither the
   `:type` form nor the `:identity` form is evaluated, so what they do is lost; SBCL evaluates `:type`, then
   `:identity`, whichever is written first, before it writes (2026-12-25).
2. `(eval '(print-unreadable-object (5 s :type t)))` prints `#<INTEGER >` in a compiled program, `#<INTEGER>` on the
   interpreter and from a compiled call: `%eval-print-unreadable` always has a body, the call of its thunk.

The type's name is written by code inlined at each typed site (`LispMacroExpander.typeNameOf`), about 1.2 KB of wasm. A
second typed arm in `%eval-print-unreadable` for the empty body cured the second at +1,263 B raw (1,055,752 ->
1,057,015, 2026-12-25) in every program evaluating forms it reads, because its two typed arms no longer fold into one;
not taken.

Plan:

- The name's text in one prelude defun, object to string. The expansion runs in the expression compilers, after the
  prelude's selection, so the defun is selected by the surface form: a `print-unreadable-object` whose `:type` is no
  literal nil, or the eval row (`LispPreludeLibrary.referencedBySurfaceForm`, `LibraryDefunPruner`; the pattern is
  `%set-macro-function`'s). Measure first a program with one typed site, which must not grow.
- The expansion evaluates both options once, `:type` first, and tests a `:type` that is no literal at run time. Whether
  a space follows the type stays a matter of the form's body.
- `%eval-row-print-unreadable-object` passes nil for an empty body, and `%eval-print-unreadable` becomes one untyped
  form whose body writes the name, then a space and the thunk's text if there is a thunk. Its four sites and the two
  typed copies of the name go.

Exit: both answer alike on all four backends, no larger on wasm.
