# A `format` temporary read into a package makes it not known whole

Difficulty: Low

A compiled `find-symbol` answers nil for a name a program package lacks only where the compile knows
the package whole (`.kb/packages.md`, "A package known whole"). In one program a pass's own
temporary ends that, and the lookup builds a symbol again.

## Measured (2026-12-25)

- ANSI `find-symbol.1`, `(find-symbol "aBmAchb1c")` in `CL-TEST`, answers `(|aBmAchb1c| :INTERNAL)`
  on the JVM and wasm, `(NIL NIL)` on the interpreter.
- `-Drontolisp.debug.unlisted-reads=true` over the `packages` chapter prints `__format_arg0` for
  `REGRESSION-TEST` and for `CL-TEST`, and nothing else. It is the variable the `format` lowering
  binds (`LispMacroExpander`); the marker does not list it, so both packages count as not known.
- Not reproduced alone: a `defun` of a package calling `(format nil "~a and ~a" (1+ x) (list y))`
  prints no unlisted read and answers `(NIL NIL)`. Which shape carries the temporary to the
  compilers' resolver under the program's package is open.

## Plan

- Bisect the chapter's driver and auxiliary forms for the shape (both packages have it, so
  `rt-shim.lisp`'s macros first).
- A pass's temporary is no symbol of the package: a `%` name does not count already
  (`noteUnlistedRead`), so spell this one so, or mint it uninterned. Look at the other `__` names of
  the lowerings at the same time.

## Acceptance

- ANSI `find-symbol.1` passes on wasm and the JVM; the shape is a line of `StandardNameLookupFixture`.
- A program without a lookup that asks keeps its bytes, or the renamed variable costs none.
