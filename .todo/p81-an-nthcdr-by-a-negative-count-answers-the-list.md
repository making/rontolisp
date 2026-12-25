# An `nthcdr` by a negative count answers the list

Difficulty: Low

`(nthcdr -1 l)`, and `(nth -1 l)` with it, is a `type-error` in SBCL 2.2.9 (`UNSIGNED-BYTE`); here the interpreter, the
JVM and wasm answer the list, for a negative count of any width. `last`, `butlast` and `nbutlast` refuse one,
`UNSIGNED-BYTE`, on every backend.

**What decides it is a Worker's size.** The refusal in `_nthcdr`'s body (a signed test, the compound type and
`_type_err_of`) was measured 2026-12-25, size level, raw / gzip -9: httpbin's Worker 101,293 / 50,922 -> 101,330 /
50,934, hello-clack's 400,038 / 189,917 -> 400,075 / 189,924; a site of the default level would hold its own. A walk that
knows its count is not negative can test it for zero, 3 B a walk less, which does not pay for it.

## Plan

1. Take the 37 B, or find where a module has them already: `last`, `butlast` and `nbutlast` call one helper
   (`LispMacroExpander.checkCountRuntimeWrapper`), which `_nthcdr` could call where the program carries it.
2. `emitNthcdrCount` reads the count unsigned, so a negative one is 0 there: the refusal wants the signed truncation.
   A literal negative count is no walk at all (`WasmNthcdrCompiler`).
3. The interpreter's built-in and the JVM's `_nthcdr` the same, under `NTHCDR`'s name; rows in
   `WrongTypeArgumentFixture`.
4. Outside EH mode a count past an `i64` still traps (`_int_val`).
