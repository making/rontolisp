# An `eval` program's module differs from one compile to the next

Difficulty: Low

`.kb/emitted-output-determinism.md`: the same source and jar must give the same bytes.

## Measured (2026-12-26)

- ci-spec `eval-binds-specials-by-name-and-answers-its-own-values`, Preview 1, one jar, one source path:
  eight compiles give four modules of one size. Only the places of `%EVAL-SCOPED-LET*`,
  `%EVAL-SCOPED-DOLIST` and `%EVAL-SCOPED-LOCALLY` differ (`-Drontolisp.wasm.debug-func-sizes=true`), and
  the indices that name them.

## Cause

`macro/EvalMacroRows.operatorsOf` sorts the operators in a `TreeSet` and returns `Set.copyOf` of it, which
iterates in an order of the process. `select` walks `operatorsOf(SCOPED_PREFIX)` into the queue whose
order the definitions are emitted in. `ROW_OPERATORS`, `CORRECTABLE_OPERATORS` and `PLACE_OPERATORS` are
such sets too.

## Plan

- Return the sorted set itself, unmodifiable, typed `SequencedSet`, and look at every other iteration over
  the four sets.
- Pin it by the order of `select`'s forms, not by compiling twice: one process has one order.
- Compile the ci-spec corpus twice and compare; add the site to the sweep in the `.kb` file.

## Acceptance

- The case compiles to one module eight times out of eight, and so does every other ci-spec program that
  carries the `eval` runtime.
