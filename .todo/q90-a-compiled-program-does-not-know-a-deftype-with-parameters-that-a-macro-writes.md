# A compiled program does not know a `deftype` with parameters that a macro writes

Difficulty: Medium

```lisp
(defmacro make-below () '(deftype below (n) `(integer 0 (,n))))
(make-below)
(print (list (typep 3 '(below 5)) (typep 6 '(below 5))))
```

SBCL 2.2.9 and the interpreter print `(T NIL)`. The JVM and P1 warn `unknown type specifier: (BELOW 5); signals where
a value is tested` and the program stops there (2026-12-30). Without parameters, `(deftype digit () '(integer 0 9))`
from a macro, all agree.

`UserMacroExpander`'s walk registers a `deftype` with the macro-time evaluator (`LispEvaluator.foldDeftype`) where the
form is read as one, before it expands macros. One an expansion writes is emitted as it is, so `emitDeftypeInstances`
finds no definition for `(below 5)`.

## Plan

1. ci-spec `typep-resolves-user-deftype` first: the program above, the same out of a `progn` the macro writes, and a bare
   use of a type whose parameters all have defaults.
2. Take up the `deftype`s of an expansion where the walk takes up its other definitions, folded as a written one is.
3. `q88` (a `deftype` below the top level that sees the scopes around it) changes the same registration: do them together or
   rebase one on the other.
