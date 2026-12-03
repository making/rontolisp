# n68. wasm-GC: a `loop` for-head over a variable limit counts in a bare i64

Difficulty: Medium

A `dotimes` over a count that is not a literal is a counted local at the speed levels
(`.kb/wasm-counted-loops.md`, "A count of any other form"). `loop`'s numeric `for` head
(`WasmCountedLoopCompiler`) still needs a literal limit, so `(loop for i from 0 below n ...)` keeps
a dual local, whose step carries the generic arm that was most of mandelbrot's loop cost.
`bench-report/programs/mandelbrot.lisp` with `escapes-p`'s `dotimes` written as
`(loop for i from 0 below limit do ...)` runs 78 ms against the `dotimes`'s 34 (wasmtime 51,
2026-12-02, load 58, medians of 7).

- Measure first on that variant and on a Java `for (int i = 0; i < n; i++)` loop.
- The same three shapes as `dotimes`: a limit of known range unboxed once; any other limit tested
  for a fixnum where the loop starts, a short body compiled twice; the limit variable an exact
  local over the counted copy. The head's `by`, `downto` and `to` bound the last value one step
  past the limit, which the range has to cover.
- `--optimize=size` and programs whose loops do not change compile byte-identical; the four
  backends print the same.
