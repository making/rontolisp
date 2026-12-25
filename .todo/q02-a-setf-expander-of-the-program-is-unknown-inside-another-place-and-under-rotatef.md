# A setf expander of the program is unknown inside another place, and under `rotatef`, `shiftf` and `psetf`

Difficulty: Medium

A valid program fails with `The function (SETF ACC) is undefined` where the place a `defsetf` or a
`define-setf-expander` of the program defines stands inside another place, or in a form that stores in several places.
Probed on 2026-12-25 against SBCL 2.2.9, wasm is Preview 1, with

```lisp
(defun acc (x) (cadr x))
(defsetf acc (x) (v) `(setf (cadr ,x) ,v))
```

| form | interpreter | JVM | wasm |
|---|---|---|---|
| `(setf (getf (acc l) :a) 5)`, `(setf (the fixnum (acc l)) 5)` | undefined | undefined | trap |
| `(setf (ldb (byte 4 0) (acc l)) 5)`, `(setf (values (acc l) b) (floor 7 2))` | right | undefined | trap |
| `(rotatef (acc l) (car l))`, `(shiftf (acc l) 7)`, `(psetf (acc l) ...)` | right | undefined | trap |
| `(macrolet ((acc (x) `(car ,x))) (setf (acc l) 9))` | stores through the expander | the same | the same |

SBCL stores in all of them, the last through the local macro.
The compiled `eval` has the first and the last row right for an expander an eval'd form defined.

## Where

- Compile paths: `UserMacroExpander.hasUserSetfPlace` asks for the operator of a `setf`'s own places only, and
  `expandModifyUserPlace` serves `incf`, `decf`, `push`, `pushnew` and `pop`. Every other form goes to the backend, whose
  expansion makes a `(setf (acc l) ...)` that no walk sees again.
- Interpreter: `expandSetfMaybeUserExpander` hands a `getf` or `the` place to the static expansion, which recurses into
  the inner place by itself; the others leave a `setf` the evaluator expands in turn.

## Plan

1. In a program with an expander (`setfExpanders` not empty), the walk takes a `setf` whose place holds a user place under
   `getf`, `the`, `ldb`, `mask-field` or `values`, and a `rotatef`, `shiftf`, `psetf` or `remf` with a user place, through
   its one-step expansion, and walks the result: the inner `setf` is then a user place's. The interpreter takes the same
   step for `getf` and `the`.
2. A local macro or function of the accessor's name wins over the expander.
3. Extend ci-spec `user-setf-expander-and-defsetf`. A program with no expander stays byte-identical.
