# An evaluated store in a place of no cons stores nothing, or traps

Difficulty: Low

A `setf` a compiled program evaluates goes through `_store` (`.kb/eval-runtime.md`), whose arms for `car`, `cdr`, `nth` and
`first` to `tenth` do not check what they walk. Under `(handler-case (eval form) (error (e) (type-of e)))`, 2026-12-28; the
interpreter answers `type-error` for every one:

| form | JVM | wasm |
| --- | --- | --- |
| `(setf (car x) 'a)`, `(setf (first x) 'a)`, `x` nil or 5 | `a`, nothing stored | the same |
| `(setf (nth 5 x) 'a)`, `(setf (second x) 'a)`, `x` `(1)` | `a`, nothing stored | the same |
| `(setf (third x) 'a)`, `(setf (caddr x) 'a)`, `x` `(1)` | `simple-error` | a trap, exit 134 |
| `(setf (nth 'a x) 'a)`, `x` `(1 2)` | `type-error` | a trap, exit 134 |

## Plan

1. ci-spec first: the forms above, the datum and the text the interpreter's error has.
2. The compiled `(setf (car x) v)` signals already. Ask what it asks from the exit of `_store` that stores in a cons
   (`WasmEvalRuntimeBuilder.buildStoreBody`), where every arm ends, and from the walk (`emitWalkCdrs`), whose lenient mode then
   goes. Or give `_store` no arm for these places and the macro table rows that answer `(rplaca x v)` and
   `(rplaca (nthcdr n x) v)`: less code in the body and more in the table. Measure both.
3. No wasm of `hello-ningle`, `(print (eval (read)))` and the ci-spec programs that evaluate may grow by more than the check.
