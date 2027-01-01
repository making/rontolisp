# invoke-restart-interactively

`(invoke-restart-interactively restart)`

Invokes a restart, given by name or as an object like [`invoke-restart`](invoke-restart.md)'s, with the arguments its `:interactive` function ([`restart-case`](../macros/restart-case.md)) or `:interactive-function` ([`restart-bind`](../macros/restart-bind.md)) returns as a list -- typically what it asked the user for. A restart without one is invoked with no arguments. Signals a `control-error` when no matching restart is active.

```lisp
(restart-case (invoke-restart-interactively 'use-other)
  (use-other (a b)
    :interactive (lambda () (list 1 2))
    (list :used a b))) ; => (:USED 1 2)
```
