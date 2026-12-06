# n96. `trivial-benchmark`'s `with-timing` spins on the interpreter

Difficulty: Medium

```lisp
(ql:quickload :trivial-benchmark)   ; loads in 2 s
(org.shirakumo.trivial-benchmark:with-timing (3) (loop for i below 10 sum i))
```

Measured 2026-12-06 (interpreter, with the `~v{ ~}` fix of the format iteration in place): the load
returns, `with-timing` then burns CPU (a jstack shows the evaluator in `closureCalled`) past 280 s
with no output. `print-table` is not reached, so the earlier "stack overflow while reporting" was
not seen. Find where the sampling loop (`sampler.lisp`, `timer.lisp`) does not end (a clock
resolution, a `loop` clause, or a run-time `eval` it depends on), then check the report prints
through `print-table` on all four backends against SBCL.
