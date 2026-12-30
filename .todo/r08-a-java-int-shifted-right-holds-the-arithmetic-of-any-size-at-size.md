# A Java int shifted right holds the arithmetic of integers of any size at `--optimize=size`

Difficulty: Low

Of the operators of an `int` tried, `>>` and `>>>` alone bring more than an addition does into a module at
`--optimize=size`: 1.0 to 1.5 KB, by the look of it the functions of integers past 64 bits.

Measured 2026-12-30, `System.out.println(f(args.length))` with `static int f(int x)`, raw B: `return x + 1` 3,945,
`x & 1` 3,933, `x ^ 5` 3,933, `x << 1` 3,945, `x / 3` 3,945, `x >> 1` 5,493, `x >>> 1` 5,198;
`while (x > 0) { s++; x >>= 1; }` 4,979. `%java-long-hash` in `java.lisp` stays clear of it by dividing what is left of
`x` without its low bits by the power of two.

## Plan

1. See what holds it: `-Drontolisp.wasm.debug-func-sizes=true` on the two programs, the operand's shape in
   `WasmIntFusionCompiler` at the size levels.
2. Lower the shift of a declared 32-bit or 64-bit value by a constant (then by a masked count) to the raw instruction at
   every level, in the compiler rather than in the Java front end, so Lisp's `(ash n -k)` gains too.
3. Sizes of the ci-spec cases, size-report, the Workers and spring-di: none may grow.
