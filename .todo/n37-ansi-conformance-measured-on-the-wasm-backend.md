# n37. ANSI conformance measured on the wasm backend

Difficulty: Medium

`ansi-test/results/interpreter.md` measures the interpreter only. The compile path has limits of
its own (an embedded `_eval` with no runtime `defmacro`/`defstruct`/`defclass`, classes and packages
fixed at compile time, uncaught raw traps -- `doc/en/guides/eval-limitations.md`,
`doc/en/guides/missing-features.md`, `.kb/error-handling.md`), and no number says how much of the
suite they cost on wasm-GC.

- Measure first: can a chapter (its aux files plus its `deftest` forms) compile as one wasm
  program and run under wasmtime? Count what refuses to compile, what traps, and what fails, per
  chapter, with the same counting rules as the interpreter report (`ansi-test/README.md`,
  `.todo/739`).
- If it works, add a `results/wasm.md` next to `interpreter.md` and a per-chapter gap table against
  the interpreter; that gap is the ranking input for wasm-specific work (`.todo/715` ranks the
  interpreter's).
- If a chapter cannot be one program (runtime `eval` of test bodies, size), record the numbers and
  the reason in `.kb` and decide whether a per-test program is worth its run time.
