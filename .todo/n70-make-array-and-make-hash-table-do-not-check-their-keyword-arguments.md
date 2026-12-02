# n70. make-array and make-hash-table do not check their keyword arguments

Difficulty: Medium

Every other keyword-taking built-in judges its keyword tail by its `BuiltinKeywords` row, in a call
form, through a function value and under `eval`, on all four backends (`.kb/error-handling.md`,
"Argument-shape errors signal a catchable program-error"). These two take any tail silently on every
path (measured 2026-12-03):

```lisp
(make-array 2 :bad t)                         ; #(NIL NIL), SBCL program-error
(make-hash-table :bad t)                      ; a hash table
(funcall (car (list #'make-array)) 2 :bad t)  ; #(NIL NIL)
```

Why they were left out: neither has one expansion every backend goes through. `make-array` is lowered
by `JvmArrayCompiler` / `WasmArrayCompiler` and the interpreter's `Environment.makeArrayBuiltin`;
`make-hash-table` by each backend's primitive. A row added without a direct-call check makes the value
signal while the call stays silent. The place both direct calls pass is
`BuiltinCallArity.wrongCountSignal` (JVM / wasm `compileConsLocated`) and `LispEvaluator.wrongCountCall`;
check there, after the count, and confirm no lowering emits a `make-array` with a keyword outside CLHS
(`expandAdjustArray`, the `%make-array-et` prelude entries, `make-string`'s expansion).
`make-hash-table`: decide what to do with implementation keywords libraries pass (`:synchronized`,
`:weakness`) -- grep the quicklisp cache before rejecting them.

Done when: rows for both, the call, the value and `eval` signal the shared text on all four backends
(extend ci-spec `builtin-function-values-check-their-keyword-tails`), a program not spelling a bad tail
byte-identical.
