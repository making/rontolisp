# n72. Java front end: a `double` local or parameter carries no float declaration

Difficulty: Medium

An `int` local or parameter lowers with `(declare (type (signed-byte 32) x))` (`.kb/java-frontend.md`,
"The lowering table"); a `double` one lowers with none, so on wasm-GC its arithmetic is the generic
boxed path. `bench-report/programs/mandelbrot.lisp` written as a Java `escapes(double cr, double ci,
int limit)` with a `for (int i = 0; i < limit; i++)` loop runs 900-1,117 ms against the Lisp
program's 29-36 (wasmtime 51, 2026-12-03, load 30-200, 5 alternating runs); the loop counter is not
the cost (an `int`-only Java loop is all i64 already).

- Measure first: the same Java program with the declarations added by hand to its `--dump-ir`.
- Declare `double-float` (and `single-float` for `float`) where the type is the static one, keeping
  every backend's output identical; check what the JVM backend does with the declaration.
- Size: the Java mains in the size corpus at every level.
