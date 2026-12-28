# A dotted form handed to `eval` traps on WASM

Difficulty: Medium

```lisp
(print (handler-case (eval '(let () . 1)) (error (c) (type-of c))))
```

2026-12-28, each form evaluated in a `handler-case` for `error`. SBCL 2.2.9 answers `type-error` for all of them but
`in-package` and `push`, whose argument count it reports (a `program-error`):

| form | interpreter | JVM | P1 |
|---|---|---|---|
| `(let () . 1)`, `(if 1 . 2)`, `(when 1 . 2)`, `(setq *l* . 2)`, `(setf *l* 1 . 2)`, `(progn 1 . 2)`, `(and 1 . 2)` | `simple-error`, "Improper list in call position: (LET NIL . 1)" | `type-error`, "the value is not of the expected type" | a cast failure, which no handler sees |
| `(cond (t 1) . 2)` | the same `simple-error` | `1` | `1` |
| `(car . 1)`, `(no-such . 1)`, `(progn . 1)` | the same `simple-error` | `program-error`, "CAR expects at least 1 argument, got a non-list" | as the JVM |
| `(quote . 1)` | `type-error`, "the value is not of the expected type" | `program-error`, "QUOTE expects at least 1 argument, got a non-list" | as the JVM |
| `(in-package . :cl-user)` | `program-error`, "IN-PACKAGE expects 1 argument, got a non-list" | the same with "at least 1 argument" | as the JVM |

The component answers as P1: the first form and every other row were run there.

A form read at run time can be any of these, so `(eval (read))` ends the module.

A miscounted form in text the program holds, which nothing judges (`.kb/eval-runtime.md`, "Argument counts"), ends it
as well: `(eval (read-from-string "(let)"))` is a null dereference on the JVM and the same cast failure on P1, and
`(push 1)` there answers `(1)`, where the interpreter reports a `program-error` for both.

## Plan

1. One answer on all four backends: a `type-error` of `LIST` naming the tail, as SBCL's, or the text of the
   interpreter. `malformedReturn` / `emitMalformedReturn` see only a form with no cons behind its operator.
2. Where the arms walk the arguments, one check at the head of the form (`last`) or a checked `cdr`. The size of
   `(print (eval (read)))` and of a program whose data holds no dotted form, which must not change.
3. Extend ci-spec `eval-reports-a-wrong-argument-count-as-the-interpreter-does`.
