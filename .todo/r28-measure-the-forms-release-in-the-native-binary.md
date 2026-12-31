# Measure the forms release in the native binary's bounded heap

Difficulty: Low

`WasmLispCompiler` now releases the program's forms before the optimizer (commit `f3dd2d61a6`,
2026-12-31; `.kb/jvm-export.md`, "The forms are let go before the optimizer"). In the JVM at
`-Xmx4g` the mocks' compile went 1,774.8 / 1,922.9 -> 1,681.7 / 1,569.9 CPU s and 5,256 / 5,426 ->
5,015 / 5,082 MB peak RSS, at `-Xmx3g` both before runs ended in `OutOfMemoryError` and both after
runs finished in 277 / 280 s; `rest-controller`'s closed Worker at `-Xmx4g` 1,037.3 / 1,071.8 ->
979.8 / 1,012.1 CPU s and 4,724 / 5,223 -> 3,196 / 3,747 MB. The native binary was not measured
(the two builds take ~15 min each).

## Plan

1. Build the binary at `9e89c31661` (before) and at a tree holding `f3dd2d61a6` (after), each in a
   scratch worktree; measure the mocks' compile (the four `@MockitoBean` classes of the shapes
   project, `--component --optimize=default`) and `rest-controller`'s closed Worker under the
   compiler's heap bound (`-XX:MaxRAM=4g`, and 3g if it starts), alternating pairs, at the same
   load; record CPU s, wall and peak RSS.
2. Record the numbers in `.kb/jvm-export.md` beside the JVM ones; keep the lever unless the busy
   heap did not fall. The bytes must stay the same.
