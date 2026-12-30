# What is left of size-report's Java rows over the Lisp ones: `--no-gc`, 9 and 3 B

Difficulty: Low

Raw B, 2026-12-30, `--no-gc --optimize=size`: `pi_approx` 1,132 in Java, 1,123 in Lisp; `hello_world` 169 and 166.
No other optimized row's Java edition is the larger. `wasm-tools print` of both, compared:

| what | B |
| --- | --- |
| `println("Hello, World!")` keeps the literal's `[len]` header, which nothing reads: its `princ` stands where a value is wanted, and only a statement's leaves it out (`.kb/no-gc-scalar-wasm.md`, "A statement `(princ <literal>)` is two constants") | 4, less 1 of the export's shorter name |
| the function of a double's text stays out of line, a type `(f64, i32) -> i32` and a call; Lisp's one caller holds it | 6 for the type |
| `approxPi`'s body answers the text's address, which its export's wrapper drops: a type `() -> i32` | 4 for the type |
| the counter's step is `i32.wrap_i64; i64.extend_i32_s`; the loop's bound holds it in an `int`, which the wasm-GC backend reads (`.kb/wasm-counted-loops.md`, "A step in a signed field") | 2 |

## Plan

1. A Java method of type `void` answers nothing, so its last form is a statement (`compileStatement`): the first and the
   third line, in every Java class compiled so.
2. The step's field from the loop's bound, as `WasmCountedLoopCompiler.Stepped.holds` has it.
3. Then whether the double's text moves into its caller by itself.

Pins: `NoGcWasmCompilerTest`, `JavaReactorTest`. No size-report row and no `--no-gc` Worker may grow.
