# A package named in lower case is two packages to a compiled program

Difficulty: Medium

```lisp
(defpackage "low" (:use :cl))
(in-package "low")
(print (list *package* (symbol-package 'a) (find-package "low") (find-package :|low|)
             (eq *package* (find-package "low")) (eq (symbol-package 'a) (find-package "low"))))
```

2026-12-28:

- the interpreter: `(:LOW :LOW :LOW :LOW T T)`
- JVM, P1, component: `(:|low| :|low| :LOW :LOW NIL NIL)`

`package-name` of each is `"LOW"` on all four, and `(find-package "LOW")` finds it. In CL its name is `low`, `LOW`
names another package, and SBCL prints `#<PACKAGE "low">` for each.

## Plan

1. Find where the name is upcased, and where a compile path takes it as written: `*package*` after an `in-package`
   and `symbol-package` (`.kb/packages.md`).
2. Keep the name as written everywhere if no library in `src/test/resources` names one package in two cases; else
   upcase it in the two places that do not, and write the deviation down.
3. One case in `ci-spec.yaml`, on all four.
