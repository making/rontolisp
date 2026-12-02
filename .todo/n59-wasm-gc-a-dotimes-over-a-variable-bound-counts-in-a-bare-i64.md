# n59. wasm-GC: a dotimes over a variable bound counts in a bare i64

Difficulty: Medium

A `dotimes` over a literal bound keeps its variable a counted i64 local
(`.kb/wasm-counted-loops.md`); over any other bound the variable is a dual local
(`.kb/wasm-unboxed-locals.md`): each iteration snapshots it behind the barrier, tests its shadow
against the sentinel, unboxes the bound, compares, and adds with an overflow check, and every read
of it outside a fused site goes through `_ub_read`. With its doubles raw,
`bench-report/programs/mandelbrot.lisp` (`(dotimes (i limit nil) ...)`, `limit` a parameter) runs
52-63 ms on wasmtime 51 and 44-52 ms with the counter hand-edited to a bare `i64` (2026-12-02, load
3; `.kb/wasm-unboxed-locals.md`, "Declared floats"). `matmul.lisp`'s three counters are boxed
through `_ub_read` for every rank-2 subscript.

- Measure first which pieces cost what (the snapshot barrier, the sentinel test, the bound's unbox
  and compare, the checked add, the boxed reads), on mandelbrot and matmul.
- If it holds: decide the representation where the loop starts. A bound within i64 makes the
  variable an exact local over `[0, bound]` for that loop (one test at its entry, as
  `WasmFixnumVersioning` tests at an `if`); any other bound keeps the dual local. A body that
  assigns or captures the variable keeps it too.
- A program whose loops do not change compiles byte-identical; all four backends print the same.
