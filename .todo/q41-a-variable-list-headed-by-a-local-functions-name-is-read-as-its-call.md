# A variable list headed by a local function's name is read as its call

Difficulty: Medium

`LispMacroExpander.rewriteLocalCalls` turns `(name ...)` into `(funcall variable ...)` wherever it does not know the
operator's shape, a list of variables included. Probed 2026-12-28; SBCL 2.2.9 runs each, the interpreter, the JVM,
Preview 1 and the component fail alike ("The variable S is unbound", a wrong argument count, a malformed spec):

| form | |
| --- | --- |
| `(flet ((s (x) (list :l x))) (with-output-to-string (s) (write-string "a" s)))` | also `with-input-from-string`, `with-open-stream` |
| `(flet ((x (x) (list :l x))) (prog ((x 1) y) (setq y (x x)) (return y)))` | also `prog*` |
| `(flet ((e (x) (list :l x))) (handler-case (error "boom") (error (e) (e (princ-to-string e)))))` | |
| `(flet ((v (x) (list :l x))) (restart-case (invoke-restart 'my 3) (my (v) (v v))))` | |
| `(flet ((s (x) (list :l x))) (do-external-symbols (s :cl) (print s)))` | the `do-symbols` family |

`let`, `do`, `dolist`, `dotimes`, `loop`, `multiple-value-bind`, `multiple-value-setq`, `with-slots`,
`with-accessors`, `with-open-file`, `destructuring-bind` and the `case` family are known there
(`.kb/flet-labels.md`).

## Plan

1. List the operators whose arguments hold a list of variables or a clause (`handler-case` and `restart-case`
   clauses: a type or a name, a lambda list, a body; `do`'s end clause; `prog`'s bindings; the stream and symbol
   iterators' spec) and compare with what `UserMacroExpander.expandAll` and `compiler/CallSiteWalk` know: a macro
   named like such a variable has the same question. One table of shapes for the three walks is worth measuring
   against more arms in each.
2. Rows in ci-spec `flet-and-labels-local-functions`. Programs without such a list: byte-identical modules.
