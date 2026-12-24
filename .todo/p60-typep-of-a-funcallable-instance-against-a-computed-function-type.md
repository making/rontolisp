# `typep` of a funcallable instance against a computed `'function` answers NIL compiled

Difficulty: Low

Found 2026-12-25 while fixing the registry spelling of closer-mop's funcallable classes
(`b99b701c0`). A funcallable instance tested with a type held in a variable:

```lisp
(let ((ty 'function)) (typep <funcallable-instance> ty))
```

The interpreter answers `T` (as SBCL does: a funcallable instance is a function). The JVM and both
wasm backends answer `NIL`. On the JVM the answer was the same before `7101eb2c0`, so it is not that
commit's regression. The literal `(typep x 'function)` was not measured.

Plan:

1. Failing rows in the ci-spec case `funcallable-instances-call-their-installed-function` (the
   literal and the computed type, `functionp`, `(subtypep (class-of x) 'function)`).
2. The run-time type test on the compile paths treats a funcallable instance as a function; programs
   with no funcallable class stay byte-identical.
