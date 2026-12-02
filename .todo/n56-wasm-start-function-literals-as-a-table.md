# The start function's literals as a table

Difficulty: Medium

`examples/java/spring-di`'s Preview 1 start function (`_lit_init`) is 104,435 B (2026-12-02):
some 9,300 literals built before `main`, 11 B each, and a global each. No loop sets a global
by its index, so a table read by `_lit_init` leaves each literal a call and a `global.set`
(some 5 B), and a table's entry keeps the bytes of a literal the shake would take whole
(`.kb/wasm-gc-strings.md`, "A literal is one object"): some 25-35 KB, under 0.5 % of the
module, gated by the count of literals and made after the shake. Every program of many
literals pays the same 11 B each.

Measure first what a literal's 11 B are (the data offset, the length, the call, the
`global.set`), then a table of (offset, length) against them, on spring-di and the size
corpus; the start-up without wasmtime's cache moves with the start function's size.
