# `(loop-finish)` inside an expression diverges across backends

Difficulty: Low

`doc/{en,ja}/reference/macros/loop.md` requires `(loop-finish)` in statement
position. Placed inside an expression of a clause instead, the interpreter answered
`(1 NIL)` and the compile paths printed nothing (measured 2026-12-06 while closing
`.todo/305`; the exact program was not kept).

## Plan

- Reproduce with a minimal program on the interpreter, JVM, wasm and component, and
  compare with SBCL.
- Make all four agree: either the ANSI behavior everywhere, or a compile-time error
  naming the position on every path. A compiled program that silently prints nothing
  is the defect either way.
- Pin it in an existing ci-spec loop case.
