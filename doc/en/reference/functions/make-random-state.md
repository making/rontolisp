# make-random-state

`(make-random-state &optional state)`

Returns a fresh random-state, the generator [`random`](random.md) draws from and advances. With `t` it starts from a new seed. With a random-state, or `nil` for `*random-state*`, it is a copy, which gives the draws its original gives from then on. Anything else signals a `type-error`.

```lisp
(let* ((s (make-random-state t)) (copy (make-random-state s)))
  (= (random 1000000 s) (random 1000000 copy))) ; => T
```

A random-state prints as `#<RANDOM-STATE>`, which the reader does not read back.
