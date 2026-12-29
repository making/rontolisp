# An evaluated `psetf`, `rotatef` or `shiftf` of a `(values ...)` place stores nothing

Difficulty: Low

`(eval (cons *k* '(FORM)))` with `*k*` bound to `progn`, `a` 1, `b` 2, `c` 3 and `d` 4, 2026-12-29 (compiled is the JVM, P1
and the component):

| form | SBCL 2.2.9, interpreter | compiled |
| --- | --- | --- |
| `(psetf (values a b) (values 5 6))`, then `(list a b)` | `(5 6)` | `(1 2)` |
| `(rotatef (values a b) (values c d))`, then `(list a b c d)` | `(3 4 1 2)` | `(1 2 3 4)` |
| `(shiftf (values a b) (values c d) (values 7 8))`, then `(list a b c d)` | `(3 4 7 8)` | `(1 2 3 4)` |
| `(psetf (values (car l) b) (values 5 6))`, then `(list l b)`, `l` `(1 2)` | `((5 2) 6)` | `((1 2) 2)` |

`(setf (values a b) ...)` and `multiple-value-setq` are right. The rows of the three (`%eval-row-psetf`, `%eval-row-rotatef`,
`%eval-row-shiftf` in `src/main/resources/am/ik/rontolisp/macro/eval-macros.lisp`) read one value of a place and hand the
inner `setf` one.

## Plan

1. Extend ci-spec `eval-expands-the-built-in-macros` with the forms above.
2. A place of `values` gives and takes a value a place, nil for one missing, as compiled code does
   (`.kb/argument-evaluation-order.md`). The arm of a `values` place is carried where a form stores in one
   (`EvalMacroRows.Needs.storedPlaces`), so what the rows need more belongs behind the same gate: a program with no such place
   keeps its bytes.
