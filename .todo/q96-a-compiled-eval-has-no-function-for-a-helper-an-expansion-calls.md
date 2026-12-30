# A compiled `eval` has no function for a helper an expansion calls

Difficulty: Medium

`(eval (macroexpand-1 '(setf (gethash :a h) 1)))` answers 1 on the interpreter and SBCL; on the JVM and both
wasm backends it signals `The function %PUTHASH is undefined`. The compiled `eval` has rows for the `%` forms
`foldNativeExpansion` makes (`%handler-case`, `%setf` ..: `.kb/symbol-runtime-api.md`, "`macroexpand-1` expands
exactly what `macro-function` claims"), none for what the other expansions call.

Measured 2026-12-30, an `eval` of the literal `macroexpand-1` of 75 calls of built-in macros and places, the
three compiled backends alike; the others answer as the interpreter does (`pprint-logical-block` aside, which
the compiled `eval` does not take):

| form | undefined |
| --- | --- |
| `(setf (gethash k h) v)` | `%PUTHASH` |
| `(setf (svref v i) x)` | `%ASET` |
| `(setf (char s i) c)` | `%SCHAR-SET` |
| `(pushnew x l)` | `%CHECK-LIST` |
| `(remf p k)` | `%REMF-TAIL` |
| `with-output-to-string` | `%MAKE-STRING-OUTPUT-STREAM` |
| `with-input-from-string` | `%MAKE-STRING-INPUT-STREAM` |
| `with-standard-io-syntax` | `%OBJ-NEW` |

## Plan

1. The table's forms as a ci-spec case first.
2. A row of the table or a function value for the helper, carried where the program's data spells its name, as
   the rows of the folded forms are (`EvalReferences`, `EvalMacroRows`): a program whose data spells none keeps
   its bytes.
