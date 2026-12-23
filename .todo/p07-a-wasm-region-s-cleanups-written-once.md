# A wasm region's cleanups written once, and what the last pass over a body still leaves

Difficulty: Medium

Filed 2026-12-23 with what the round that took the landing-pad refresh out measured and did not
make. Raw bytes first: a lever that grows a module is not made; the corpus (the Java examples,
size-report, ci-spec) and the Workers with each, the answers the same on the four backends.

## Measured (2026-12-23, `spring-boot-webmvc`'s Worker of 3,743,195 B; computed, not built)

1. **The cleanups of a region stand twice**, on the normal exit and in the landing pad: the pads'
   copies are 10,884 B over 781 regions. Written once, some 9.3 KB less: the normal exit goes on
   with the value and a `ref.null exn`, the pad with the payload and the `exnref`
   (`WasmUnwindProtectCompiler`, `.kb/wasm-landing-pad-refresh.md`, "The rethrow"), then one copy
   of the cleanups, `br_on_null $done` and `throw_ref`. A region in a `--report-locations` frame
   keeps two.
2. **`br_on_null` (0xD5) and `br_on_non_null` (0xD6) are outside `WasmSections` and
   `WasmCodeModel`.** Item 1 needs the first; with the second a dereference's null test at the
   default level is 2-3 B shorter (`.todo/o03-spring-di-the-wasm-as-small-as-it-goes.md`,
   item 1). To teach: the ten classes of `am.ik.wasm` that ask `isCastBranch`, and
   `WasmRefTypeFolder` and `WasmUnusedParams`, which read the opcodes themselves.
3. **What `WasmUntargetedBlocks` leaves** (`.kb/optimize-dead-code-elimination.md`, "Code no path
   reaches, and blocks no branch names"):
   - a `return` in front of the function's `end`, 1,494 of 1 B, and a `br` whose label ends right
     behind it, 269 of 2 B: they go only where nothing stands under the results, which takes the
     operand stack's height;
   - `call F; return`, 1,334: a `return_call` is 1 B shorter, outside a `try_table`;
   - a `br` whose label is followed by a `drop`, 2,038: the `drop` in front of it instead, where
     no other branch names the label;
   - a block that is the whole of a block of its type, 122 of 3 B;
   - the arms of an `if` that end in the same instructions, 1,829 sites, 6,268 B, moved behind the
     `end`.

## Exit

Each lever made where no module grows, or its cost on the corpus recorded in
`.kb/optimize-dead-code-elimination.md`.
