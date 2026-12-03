# n75. A keyword named like `eval` opens the JVM eval gate

Difficulty: Low

In a program that reads at run time, a keyword `:eval` anywhere puts the eval runtime and every
built-in's function value into the JVM class: `(defun f (s m) (if (eq m :eval) 1
(read-from-string s)))` is 482,148 B, 78,829 B with `:evalx` (2026-12-03). wasm is unaffected
(34,605 / 34,608 B). The JVM's eval gate matches a symbol by member name, so `:EVAL` counts as
`EVAL`.

- Find the scan (`JvmLispCompiler`'s `usesEval`/`programUsesEval` and what feeds it) and match the
  operator, not a keyword; check `apply`/`funcall`/`compile` the same way.
- Byte-compare a program without such a keyword (must be identical) and measure the one above.
