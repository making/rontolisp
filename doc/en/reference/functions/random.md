# random

`(random limit &optional random-state)`

Returns a random number in the half-open interval `[0, limit)`. The result type follows the limit: an integer limit yields an integer, a float limit yields a float (so `(random 1)` is always `0`). A bignum limit is drawn uniformly with every bit of the answer random, on every backend. Every backend draws from a pseudo-random generator inside the program — `ThreadLocalRandom` on the interpreter and JVM, a built-in generator on WASM — rather than from the host once per draw, which is what makes a draw cost a few nanoseconds. Where there is a host, that generator is seeded from its entropy once per run (WASI `random_get` in Preview 1, `wasi:random` under `--component`), so the sequence still differs on every run; a `--no-wasi` module has no host to ask and repeats one sequence unless it is seeded — see the [clock and randomness guide](../../guides/clock-and-random.md). For unpredictable bytes use [`rontolisp:random-bytes`](rontolisp-random-bytes.md), which is the entropy API.

The draw advances `random-state`, by default `*random-state*`, which a program may bind or assign. A copy of a state ([`make-random-state`](make-random-state.md)) repeats its draws. The numbers a state gives differ from one backend to another.

```lisp
(random 1) ; => 0
(let ((r (random (expt 2 100))))
  (and (integerp r) (< -1 r (expt 2 100)))) ; => T
(let* ((saved (make-random-state)) (first (random 1000000)))
  (= first (random 1000000 saved))) ; => T
```
