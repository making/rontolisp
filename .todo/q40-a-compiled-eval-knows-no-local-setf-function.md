# A compiled `eval` knows no local `(setf name)` function

Difficulty: Medium

Probed 2026-12-28. SBCL 2.2.9 and the interpreter print `7`; the JVM, Preview 1 and the component signal
`The function (SETF F) is undefined`:

```lisp
(defvar *c* (list 1 2))
(print (eval '(flet ((f (c) (car c)) ((setf f) (v c) (setf (car c) v))) (setf (f *c*) 7) (f *c*))))
```

So do `(incf (f *c*))`, `(funcall #'(setf f) 5 *c*)`, and the `store-value` restart of `check-type`, `assert`,
`ccase` and `ctypecase` over `(f *c*)`, which the rest of a program has (`.kb/flet-labels.md`).

The rows `%eval-row-flet` / `%eval-row-labels` (`macro/eval-macros.lisp`) key the alist `%eval-functions` by the
name a definition spells, here the list `(setf f)`, which no lookup asks for. A store asks `%eval-setf-function`
(`.kb/eval-runtime.md`, "`(setf name)` functions") and `#'(setf f)` asks `%eval-function-named`: both know global
definitions alone.

## Plan

1. A key a symbol lookup finds (`%setf-NAME`, which the eval'd `defun` binds), and both askers look into
   `%eval-functions` of the form's environment first. A local reader alone keeps writing through the global
   function. Carried only where the data has a local `(setf name)`: no other program's module grows.
2. Rows in ci-spec `eval-expands-the-built-in-macros`, with one of `%eval-correctable-NAME`.
