# wasm: compiled code does not find a setf function an evaluated defun makes

Difficulty: Medium

After `(eval '(defun (setf eg) (v x) (list v x)))`, where no other form of the program defines `(setf eg)`, the
compiled code of both wasm backends does not find the function; the interpreter, SBCL and the JVM do. Measured
2026-12-30, each form in a program of its own (`--optimize=size`):

| form | wasm |
| --- | --- |
| `(funcall #'(setf eg) 1 2)`, `(funcall (fdefinition '(setf eg)) 1 2)`, `(setf (eg 1) 2)` | `The function (SETF EG) is undefined` |
| `(fboundp '(setf eg))` | `NIL` |
| `(funcall (fdefinition (car (list '(setf eg)))) 1 2)` | right |
| the plain name, `(fdefinition 'eg)` | right |

A program that also computes a setf function's name anywhere is right in every row, so the literal name is decided
when the program compiles and what a computed one arms (`.kb/eval-runtime.md`, "An eval'd `(defun (setf name) ...)`
binds `%setf-name`") is missing.

## Plan

1. The table as a ci-spec standalone case (the corpus computes such a name).
2. A literal `(setf name)` no form of the program defines, in a program whose data spells a `defun` or `setf` of it
   under `eval`, looks where a computed one does. A program without such data keeps its bytes.
