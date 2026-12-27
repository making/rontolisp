# A clause variable signalled again takes the dispatch of a computed datum

Difficulty: Medium

`(handler-case ... (error (c) (error c)))` signals a condition and nothing else, but `c` is a computed datum to
`LispMacroExpander.expandSignalDesignator`: it goes through `%error-runtime`, whose string arm brings `_tilde` and
`%datum-text` and whose symbol arms bring the classes. `(error (the rontolisp::%condition c))`, which the runtime's own
Lisp writes (`heldCondition`), takes the condition arm alone.

Measured 2026-12-28, Preview 1, raw / gzip -9, the clause variable as it is and held:

| program | default | `--optimize=size` |
|---|---|---|
| `(car 5)` caught, signalled again, reported | 17,686 / 8,557 -> 16,837 / 7,423 | 16,682 / 8,510 -> 16,345 / 7,481 |
| `parse-integer` of a bad text, the same | 22,546 / 10,927 -> 21,735 / 9,796 | 19,446 / 10,036 -> 19,136 / 9,041 |

A program with another computed datum of the operator keeps the dispatch, so a large one gains a few bytes a call.
How many programs have none is not measured: count over the size-report rows, the Workers and the Java examples first,
and close the item when it is a handful.

## Plan

1. Mark the datum where the source is read once: the variable of a `handler-case` clause, or of a handler written as a
   `lambda` in a `handler-bind`, that no form of its body assigns or binds again. `RuntimeSignalSites` and the
   expansion have to see the same mark.
2. A handler's variable may be called with anything through its function value: a named function's parameter is not
   one.
3. Pin with a ci-spec case the four backends share, and the size with the count of `%error-runtime` in the expansion.
