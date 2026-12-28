# An uncaught condition whose format control is no string

Difficulty: Low

`(error 'simple-error :format-control X)` that nothing catches, in a program with a handler somewhere, reports (2026-12-28):

| X | interpreter | JVM | wasm |
| --- | --- | --- | --- |
| `42`, `1.5` | `42`, `1.5` | the same | nothing, a trap (`cast failure`) |
| `'sym` | `SYM` | `SYM` | `Y` |
| `'(1 2)` | `Condition (1 2) was signalled.` | `Condition of type SIMPLE-ERROR was signalled.` | as the JVM |

A format control is a string or a function (CLHS), so the text is ours to choose, but one text on every backend, and no trap.

## Plan

1. One answer for a control that is neither. `%signal-text` holds the text on the compiled backends, and wasm's pad takes
   it for a string (`.kb/error-handling.md`).
2. Extend one of the standalone uncaught reports of `src/test/resources/ci-spec.yaml`. No program without such a control
   may grow.
