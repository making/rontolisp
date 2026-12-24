# A function that applies its argument, called through a symbol in quoted data, answers NIL on wasm

Difficulty: Low

Probed 2026-12-25, each program alone; the component answers as Preview 1 does:

| program | interpreter, JVM | Preview 1 |
| --- | --- | --- |
| `(print (funcall (car '(mapcar)) #'list '(1 2) '(3 4)))` | `((1 3) (2 4))` | `(NIL NIL)` |
| `(print (funcall (car '(every)) #'< '(1 2) '(3 4)))` | `T` | `NIL` |
| `(print (funcall (car '(some)) #'+ '(1 2) '(3 4)))` | `4` | `NIL` |
| `(print (funcall (car '(map)) 'list #'1+ '(1 2)))` | `(2 3)` | `(NIL NIL)` |
| `(defun f (x) (funcall x 'string #'char-upcase "ab"))`, `x` from `(cadr '(a map))` | `"AB"` | trap, `cast failure` |

Cause: the bodies of `BuiltinFunctionWrappers.APPLY_USING_FUNCTIONS` call `apply`, and `WasmLispCompiler`'s
`usesApplyRuntime` counts only a `#'name` of them, so `_apply` stays the stub that answers nil. The JVM's twin
(`usesApplyingWrapperValue`) also counts the names as symbol constants (`spellsSymbolConstant`) in a program
with a computed designator, and a symbol builder.

Plan:

1. Give the wasm gate the JVM's condition.
2. Measure what it adds: a program with `every`, `some`, `map` or `funcall` in quoted data beside a computed
   `funcall` gets `_apply` and the spread dispatcher (the Lisp Workers, `size-report/`, the ci-spec corpus).
   Where one grows without calling them so, say which and why.

Exit: the rows answer alike on the four backends, in
`WasmLispCompilerIntegrationTest#applyUsingWrapperReachedByFuncallCompilesAndRuns` or a standalone ci-spec case.
