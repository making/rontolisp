# `check-type` offers no `store-value` over a local `(setf name)` function

Difficulty: Medium

Probed 2026-12-27, a program with a restart in it:

```lisp
(defvar *c* (list 1))
(handler-bind ((error (lambda (c) (print (and (find-restart 'store-value c) t)))))
  (flet ((f (c) (car c)) ((setf f) (v c) (setf (car c) v)))
    (check-type (f *c*) symbol)))
```

SBCL 2.2.9 prints `T`; the interpreter, the JVM, Preview 1 and the component print `NIL`. With `f`
and `(setf f)` global all of them print `T`. `ccase`, `ctypecase` and an `assert` with the place in
its list take the same path.

## Where

`LispMacroExpander.rewriteLocalCalls` makes `(f *c*)` a `(funcall #:f *c*)`, whose store nothing
knows, so `StoredPlaces.isSettable` answers no and the operator keeps the expansion without a
restart. `setf` of the same place does work: its own arm calls the local `(setf f)`.

## Plan

1. Where the place of one of the four operators calls a local function with a local `(setf name)`,
   the walk leaves the store beside it, as it does for a setf expander: `(%place (funcall #:f *c*)
   (lambda (value) (funcall #:setf-f value *c*)))` (`.kb/user-setf-places.md`). Only in restart
   mode: `%place` is what the mode is recognized by.
2. Rows in ci-spec `correctable-operators-store-value-restart`.
