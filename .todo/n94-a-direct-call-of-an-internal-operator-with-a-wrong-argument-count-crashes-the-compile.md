# A direct call of an internal operator with a wrong argument count crashes the compile

Difficulty: Low

A program calling a `cl` internal operator itself (`%remf-tail`, reachable bare in
`cl-user` or as `cl::%remf-tail` anywhere) with the wrong number of arguments stops the JVM
and wasm compiles with a Java exception's text, not a diagnostic:

```lisp
(print (%remf-tail 1))
;; interpreter: %REMF-TAIL expects 2 arguments, got 1
;; JVM, wasm, component: error: p.lisp:1:8: Index 2 out of bounds for length 2
```

Measured 2026-12-06. A `cl-user` definition of such a name is refused
(`ImplementationNames`), and a `CL::`-qualified one is left alone on purpose
(`.kb/packages.md`), so only the call is in question.

## Plan

- Measure which internal operators the dispatchers take without an arity check (call each
  `CL_INTERNALS` name with zero and with too many arguments on the JVM and wasm).
- Report the operator and the expected count, as the interpreter does, at the call's
  position; one shared check before the dispatch rather than one per operator.
