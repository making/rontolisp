# `(loop-finish)` inside a nested iteration form or a lambda

Difficulty: Medium

SBCL treats `loop-finish` as lexical, so it leaves the loop from inside `dolist`, `dotimes`,
`do`, a `mapc` lambda, or any `lambda` in a clause expression. Here the substitution skips
those heads (`EXIT_SKIP_HEADS` in `LispMacroExpander`, `%eval-soft-loop-substitute-exits` in
`eval-macros.lisp`), so the call is an undefined function on all four backends (compile-time
warning plus call-time error; measured 2026-12-06, `.kb/loop-iteration-heads.md`).

## Plan

- Descend into those forms (not into a nested `loop`, which rebinds `loop-finish`, nor
  `quote`) and make the exit a `return-from` of a gensym block the loop wraps itself in, since
  a plain `return` would be captured by the inner `dolist`/`do` block.
- Both expanders (Java and the Lisp port) move together; pin in ci-spec
  `loop-anaphoric-it-and-loop-finish` and drop the limitation from `doc/{en,ja}/reference/macros/loop.md`
  and `doc/{en,ja}/guides/missing-features.md`.
