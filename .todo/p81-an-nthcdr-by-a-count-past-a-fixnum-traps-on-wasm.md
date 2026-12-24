# An `nthcdr` by a count past a fixnum traps on wasm

Difficulty: Low

`(nthcdr n l)`, and `(nth n l)` with it, by a computed `n` (2026-12-25, `l` = `(1 2 3)`, wasmtime 51.0.0, every
level, in EH mode and outside it):

| `n` | SBCL | interpreter | JVM | wasm |
|---|---|---|---|---|
| `(expt 2 30)`, `(expt 2 40)` | walks on, no answer in 8 s | `NIL` | `NIL` | **traps** (`cast failure`) |
| `(expt 10 30)` | `NIL` | `NTHCDR`'s `INTEGER` type-error | an unnamed type-error | **traps** |
| `-1` | `type-error` | the list | the list | the list |

Beside it: `(last l (expt 10 30))` is `(1 2 3)` in SBCL and compiled, an `INTEGER` type-error on the
interpreter; `(butlast l -1)` is `(1 2 3)` on the interpreter and `(1 2 3 NIL)` compiled, a `type-error` in SBCL
(`(last l -1)` is in
`.todo/p57-small-wrong-answers-equalp-of-a-string-and-a-vector-union-s-test-order-elt-past-a-fill-pointer.md`).

## Plan

1. A count past every list is nil's walk: on wasm the count's check is `_idx_chk`, which passes any integer, and
   the cast behind it wants an `i31`. A counter read through `_int_val` into an `i64` was measured in `_nthcdr`:
   6 B more in the larger modules, 15 to 20 B in one without `_int_val`. Try the miss arm of the cast alone first
   (`.kb/cons-access-runtime.md`, the walk's shape).
2. An integer past a `long` the same on the interpreter and the JVM, whose check is `_ckIdx`.
3. A negative count as a `type-error` under the operator's name on all four, `last` and `butlast` with it.
4. The rows go into the ci-spec case `nthcdr`.
