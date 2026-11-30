# n40. wasm-GC: a failed type check signals a condition instead of trapping

Difficulty: High

On wasm-GC a failed `ref.cast` or an `unreachable` is a raw trap: `handler-case` cannot catch it
and `unwind-protect` cleanups do not run (`.kb/error-handling.md`, "The three-point catchability
spectrum"). The interpreter and the JVM signal a `type-error` for the same program, so the
backends disagree exactly where a program tests its own error handling.

- Measure first: list the trap sites a typical program carries (casts in built-ins, in compiled
  accessors, in `car`/`cdr` of a non-list, arithmetic on a non-number) and what each costs in
  bytes today; check what `.kb/error-handling.md` line ~310 ("synthesizes a `simple-error` for any
  caught RAW trap") already covers in EH mode.
- Direction: keep the success path as it is and move the failure path out of line -- `br_on_cast_fail`
  to a shared helper that signals the `type-error` (datum and expected type), so the size cost is
  one helper per program plus a branch per site, and only in programs that can catch a condition.
- Programs that use no condition handling must stay byte-identical; a pinned behavior changes on
  all four backends with its test.
