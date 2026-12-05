# throw

`(throw tag result)`

Transfers control to the innermost active [`catch`](catch.md) whose tag is `eq` to `tag`, making `result` that `catch` form's value. The stack is really unwound, so every intervening [`unwind-protect`](unwind-protect.md) cleanup runs on the way out (innermost first) -- and a `handler-case` in between does **not** intercept it, because a `throw` is a non-local exit, not a signaled condition.

When no matching `catch` is active, `throw` signals a `control-error` on every backend, after evaluating `result` and before anything unwinds, so a handler sees it and no `unwind-protect` cleanup has run yet: `(throw 'nope 1)` reports `THROW: no enclosing catch for tag NOPE`. A program that uses `throw` pays for this check at each `catch` and `throw`.

```lisp
(let ((log nil))
  (list (catch 'up
          (unwind-protect (throw 'up :out) (setq log (cons :cleaned log))))
        log)) ; => (:OUT (:CLEANED))
```

A `throw` unwinding through a `handler-case` is not caught by it:

```lisp
(catch 'up (handler-case (throw 'up :through) (error (e) :caught))) ; => :THROUGH
```

Because an unmatched `throw` aborts the program, that path is shown statically:

```console
CL-USER> (throw 'nope 1)
Error: THROW: no enclosing catch for tag NOPE
```
