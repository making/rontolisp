# A name or a lambda list that is none has another answer on every backend when evaluated

Difficulty: Medium

`(eval form)` in a `handler-case` for `error`, 2026-12-28; 52 of the 67 names and lambda lists tried differ between the
backends. The component answers as P1.

| form | SBCL 2.2.9 | interpreter | JVM | P1 |
|---|---|---|---|---|
| `(defun (setf) (x) x)`, `(defun (setf 5) (x) x)`, `(defun (5 . 6) (x) x)` | `simple-error` | `type-error`, "the value is not of the expected type" | a null dereference for the first, as the interpreter for the others | a cast failure, which no handler sees |
| `(defvar 5 1)`, `(defparameter (a) 1)`, `(defconstant 5 1)` | `simple-error` | the same `type-error` | `simple-error`, "SET expects a symbol, got 5" | an `unreachable`, which no handler sees |
| `(defun "f" () 1)`, `(defun (car x) (x) x)`, `(defvar 5)` | `simple-error` | the same `type-error` | a value | a value |
| `(flet ((5 () 1)) 1)`, `(macrolet ((5 () 1)) 1)`, `(block 5 1)` | `program-error` | `program-error` for the first, `simple-error` for the others | `1` | `1` |
| `(define-symbol-macro 5 1)`, `(restart-bind ((5 (lambda () 1))) 1)` | `type-error` | `program-error` | a value | a value |
| `(lambda (x . y) x)`, `(lambda x x)`, the same in `defun`, `flet` and `labels` | `program-error` | a function, the tail ignored | `type-error`, "ENDP: The value Y is not of type LIST" | as the JVM |
| `(lambda (5) 1)`, `(flet ((f (5) 1)) 1)` | `program-error` | `program-error`, "Parameter must be a symbol: 5" | a function | a function |
| `(twice 1 . 2)` of `(defmacro twice (x) ...)` | `program-error` | `program-error`, "Macro TWICE expects 1 arguments, got 1" | `type-error` | `type-error` |
| `(case 1 ((1 . 2) 3))` | `type-error` | `3` | `type-error`, "MAPCAR: The value 2 is not of type LIST" | as the JVM |
| `(with-output-to-string (s . 1) 1)` | `program-error` | `""` | `type-error`, "CAR: The value 1 is not of type LIST" | as the JVM |
| `(with-input-from-string (s . "a") 1)` | `program-error` | `simple-error` | `type-error`, "CDR: The value \"a\" is not of type LIST" | as the JVM |
| `(restart-case 1 (r . 1))` | `type-error` | `program-error` | `type-error`, "CDR: The value 1 is not of type LIST" | as the JVM |
| `(cond (t 1) ())`, `(cond (t 1) 5)` | `type-error` | `program-error`, "COND: malformed binding or clause" | `1` | `1` |
| `(let ((x 1)) (declare (special . x)) 1)` | `type-error` | `1` | `type-error`, "APPEND: The value X is not of type LIST" | as the JVM |
| `(declaim (special . 1))` | `type-error` | `nil` | `type-error`, "ENDP: The value 1 is not of type LIST" | as the JVM |
| `(defstruct 5)` | `simple-error` | ends the process, "DEFSTRUCT options are not supported: 5" | `undefined-function` | as the JVM |

A form read at run time can be any of these, so `(eval (read))` still ends the module for the first two rows.

In code, `(defstruct s a . 1)` is a `type-error` in the interpreter and compiles without its tail on the others.

## Plan

1. `MacroCallShapes.Pieces` has the places, bindings and clauses of an operator (`.kb/eval-runtime.md`, "Argument
   counts"). Add the name a definer or a local definition is given (a symbol, or `(setf symbol)` for a function) and the
   lambda list, a proper list of symbols and lists, so that the interpreter, the rows and the compiled calls judge them
   by the one table; the `defun` and `lambda` arms of `_eval` ask `%eval-malformed`.
2. The class is the `program-error` of the other malformed pieces: SBCL's own for a lambda list and a local name.
3. The size of `(print (eval (read)))` (687,553 B raw, 238,097 gzip -9) is the cost; hello-clack, hello-ningle, httpbin
   and spring-di keep their bytes.
4. Extend ci-spec `eval-reports-a-wrong-argument-count-as-the-interpreter-does`.
