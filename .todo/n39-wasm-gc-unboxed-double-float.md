# n39. wasm-GC: double-float kept unboxed

Difficulty: High

On wasm-GC a double is always boxed; the raw locals and fused expressions are i64 only
(`.kb/wasm-unboxed-locals.md`), and a `(declare (type double-float ...))` is used for unboxing on
the JVM only (`.kb/declarations-type-checks.md`, `.kb/jvm-double-arithmetic.md`).
`bench-report/programs/mandelbrot.lisp` (declared) took 877 ms on wasmtime and 587 ms on Node 24
against 27 ms on SBCL 2.2.9 (2026-11-30, loaded host, best of 3); `fib` was 177 / 122 / 53 ms.

- Measure first: profile mandelbrot on wasmtime and split the time between allocation of boxed
  doubles, `ref.test`/`ref.cast` dispatch, and the arithmetic itself. If boxing is not the main
  cost, record the numbers in `.kb` and rewrite this item around what is.
- If it is: f64 raw locals and fused f64 expressions under a double-float declaration (the same
  safety contract as the i64 path), and possibly raw f64 parameters/results for a function whose
  declared signature allows it. Programs with no double declaration must compile byte-identical.
- All four backends must keep printing the same values (`.kb/running-backends.md`).
