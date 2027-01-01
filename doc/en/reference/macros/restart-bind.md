# restart-bind

`(restart-bind ((restart-name function [:report-function r] [:interactive-function i] [:test-function t])...) body...)`

The primitive sibling of [`restart-case`](restart-case.md): evaluates `body...` with one restart record per binding on the dynamic restart stack, but an invoked restart **calls `function` at the invocation point** — there is no non-local transfer back to the `restart-bind` frame, and `invoke-restart` returns whatever the function returns (the CL semantics; the function must transfer control itself if it wants to). The function receives the invocation arguments (at most 10 on the WASM backends). `:report-function`, `:interactive-function` and `:test-function` are what `:report`, `:interactive` and `:test` are to `restart-case`. Supported on every backend except `--no-gc`.

```lisp
(let ((hit nil))
  (restart-bind ((poke (lambda (v) (setq hit v))))
    (invoke-restart 'poke 9)
    hit)) ; => 9
```
