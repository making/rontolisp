# p29. The interpreter's `cerror` signals a computed condition type as the symbol itself

Difficulty: Low

`(cerror control x)` where `x` holds a condition type's name at run time ends an interpreted program:
no `error` or `condition` clause catches it. A quoted name, and `error` of the same computed name, work.

```lisp
(define-condition crr-e (error) ())
(defun crr-id (x) x)
(print (handler-case (cerror "go" (crr-id 'crr-e)) (error (c) (type-of c))))
; SBCL 2.2.9, JVM, P1, component: CRR-E
; interpreter: Unhandled condition: CRR-E   (exit 1)
```

Measured 2026-12-24 on `73356ac3b`:

- A `t` clause catches it, holding the symbol `CRR-E` where the others hold the condition.
- A name of no class (`'no-such-class`) ends the program the same way; the compiled three answer a
  `type-error`, SBCL a `simple-type-error`.
- It works where the program uses the restart system (a `handler-bind` around it is enough), which is why
  the corpus, one program, does not show it: ci-spec `run-time-condition-designators-of-the-signal-family`
  fails on the interpreter when run alone.

## Where

`LispEvaluator`'s `cerror` arm calls `LispMacroExpander.expandCerror(cons, registry, restartRuntimeLoaded)`.
Outside restart mode that is `expandError(cons, registry)`, with `runtimeTypeDispatch` false, where the
`error` arm passes true: the datum takes the object path and is signalled as it is. In restart mode the
`(error datum ...)` inside the `restart-case` is evaluated by the `error` arm.

## Plan

1. A failing test first. The case has to be its own program without `handler-bind` or a restart: extend a
   `LispEvaluatorTest` method of the signal family rather than the corpus.
2. Have the interpreter's `cerror` ask for the run-time dispatch as its `error` does. The compile paths
   route a computed datum through `runtimeSignalDefuns` and stay byte-identical.
