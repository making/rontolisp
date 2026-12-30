# An evaluated restart function is undefined where the program establishes no restart

Difficulty: Low

In a program that establishes no restart, a call of a restart function is right where it is written, and under `eval` the
compiled backends signal `The function FIND-RESTART is undefined`. Measured 2026-12-30, each form in a program of its own,
JVM and P1 alike:

| form under `eval` | interpreter, and compiled as written |
| --- | --- |
| `(find-restart 'x)`, `(compute-restarts)`, `(continue)`, `(store-value 1)`, `(use-value 1)` | `NIL` |
| `(invoke-restart 'x)`, `(abort)`, `(muffle-warning)` | `No active restart: X` |
| `(restart-name 'x)` | a type-error |

With a `restart-case` anywhere in the program or its data each is found.

## Plan

1. The table as a ci-spec standalone case (the corpus establishes restarts).
2. A function for the name where the program's data spells it under `eval`, without the restart mode a program that
   establishes one is compiled in (`.kb/error-handling.md`). A program whose data spells none keeps its bytes.
