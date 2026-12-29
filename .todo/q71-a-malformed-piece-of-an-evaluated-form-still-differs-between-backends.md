# A malformed piece of an evaluated form still differs between backends

Difficulty: Medium

`(eval form)` in a `handler-case` for `error`, 2026-12-29, after the names, lambda lists and declarations of
`MacroCallShapes.Pieces` (`.kb/eval-runtime.md`, "Argument counts"): 66 of 503 malformed forms differ. 32 are definers the
compiled `eval` does not have (`undefined-function`) and 11 keywords in the lambda list of a run-time `lambda`, both
documented (`doc/en/guides/eval-limitations.md`). These are left; the component answers as P1, and P1 as the JVM but for
`(function (setf nil))`.

| form | SBCL 2.2.9 | interpreter | JVM and P1 |
|---|---|---|---|
| `(function (setf nil))` | `undefined-function` | `program-error` | a null dereference on the JVM, **a cast failure no handler sees on P1** |
| `(function "f")` | `program-error` | `program-error` | `type-error`, "Not a function" |
| `(eval-when 5 1)`, `(eval-when "a" 1)` | `program-error` | `program-error` | `type-error`, "CAR: The value 5 is not of type LIST" |
| `(symbol-macrolet ((x 1 2)) x)` | `program-error` | `program-error` | `1` |
| `(with-input-from-string (s "a" :start) 1)` | `program-error` of its lambda list | `simple-error` | `1` |
| `(print-unreadable-object 5 1)`, `(print-unreadable-object (5) 1)` | the same | `program-error` | `type-error`; prints to stream nil |
| `(defsetf sd (x) 5 1)`, `(defsetf se (x) v 1)` | `simple-error` | `simple-error` | the name |
| `(progv '(nil) '(1) 1)` | `simple-error` | `simple-error` | `1` |
| `(handler-case (error "x") (error (x y) 1))` | `simple-error` | `1` | `program-error`, a wrong count |
| `(with-slots ((a 5)) 1 1)`, `(with-slots ((a)) 1 1)` | `simple-error` | `program-error` | `1` |
| `(with-slots 5 1 1)`, `(with-accessors 5 1 1)` | `type-error` | `program-error` | `type-error` |
| `(with-slots (a . b) 1 1)` | `type-error` | `1` | `type-error` |
| `(with-accessors (a) 1 1)` | `simple-error` | `program-error` | `type-error` |
| `(with-accessors ((a 5)) 1 1)` | `1` | `program-error` | `1` |
| `(assert t 5)`, `(assert nil 5)` | `type-error` | `nil`, `simple-error` | `type-error` |
| `(formatter 5)`, `(formatter x)` | `type-error` | `program-error` | a function, `unbound-variable` |

`(flet ((twice (x) x)) (twice 1 . 2))` where `twice` is a macro of the program too: `program-error` in the interpreter, the
`type-error` of a function call compiled.

In code, `(with-slots 5 1 1)` and `(eval-when 5 1)` fail the compile with the interpreter's text. So does `(defsetf 5 6)`
below the top level, where `(defmacro 5 () 1)`, `(defmacro m (5) 1)` and `(define-modify-macro 5 () +)` are an
`undefined-function` and `(define-compiler-macro 5 () 1)` is nil: the walk returns a definition its replay refused as it is
(`UserMacroExpander.expandSubforms`), before `malformedForm`. `(eval '(defmacro 5 () 1))` is compiled ahead and so the same.

## Plan

1. `(function (setf nil))` first: `eval-reports-a-wrong-argument-count-as-the-interpreter-does` with a name among the
   arguments of `function`.
2. A kind of `Pieces` for each operator that has none (`eval-when`, `with-slots`, `with-accessors`, `assert`,
   `print-unreadable-object`, `formatter`), a stricter one for `symbol-macrolet` and `defsetf`, and the predicates in
   `eval-macros.lisp`. The class is the one the neighbouring pieces have, SBCL's where it signals one consistently.
3. Ask `malformedForm` for a definition below the top level too.
4. Cost as before: `(print (eval (read)))` (677,457 B raw, 234,928 gzip -9) may grow, no Worker and not spring-di.
