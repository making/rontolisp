# A wasm region's cleanups written once, and what the last pass over a body still leaves

Difficulty: Medium

Filed 2026-12-23. Every lever is made and measured (2026-12-24); what remains is one merge. Raw
bytes first: a lever that grows a module is not made.

## Made

On the local branch `todo/p07`, over integration's `666f213af`, not pushed; the sections named are the
branch's:

1. The cleanups of a region stand once (`.kb/wasm-landing-pad-refresh.md`, "The rethrow").
2. `br_on_null` and `br_on_non_null` are read by every pass that follows branches, and written by
   `WasmNullBranches`.
3. What `WasmUntargetedBlocks` left: `WasmFrameEnds`. Beyond the list, `WasmOperandOrder`; the index
   order runs last at every level and drops the types nothing names.

`.kb/optimize-dead-code-elimination.md` has the numbers ("The end of a frame", "A null test as the
branch", "The order of the operands"), from `a6444a924` to the branch over it, raw / gzip -9:
rest-controller's Worker 1,632,123 / 868,866 -> 1,556,812 / 855,246, spring-boot-webmvc's 3,556,046 /
1,962,529 -> 3,381,633 / 1,927,543; of 92 corpus programs 85 smaller, none larger. Over `666f213af` the
integration tests and the native verify pass; no size was taken there.

## Remaining: merge integration's `a82593536`

It reads what the arms of a dispatch differ in off a table by the key and parts tables of labels
(`WasmKeyedConstants`, `WasmKeyedFunctions`, `WasmTableParts`). Two files conflict:

- `WasmLispCompiler.shakeCore`, behind `WasmTabledArms.table`: its two passes first, then
  `WasmOperandOrder.order` and `WasmFrameEnds.shorten`, which takes the `return` those read an arm by;
  then the operands' merge at the size levels and the index order at every one.
- `WasmCodeModel.Instr`: both sides add methods. Its `transfers` and `WasmStackHeights.transfers` are
  one question.

**Trap, in no conflict** (read in the source, not run): its `WasmDispatchArms` does not know
`br_on_null` and `br_on_non_null`, which stand in the bodies it gets here. Both give a module that
validates and runs wrong; a failing test each in `WasmKeyedConstantsTest` first.

- `namers` does not count them: a block a null test names too passes for the table's alone, so its arm
  goes, a trap in its place, or stays and reads a key no table gave it. `Instr.isBranch` there.
- `spelledWithout` spells one by its bytes, the label relative: two arms leaving for different blocks
  read alike. The block it names, as for a `br_if`.

Bodies with `call_indirect` or `return_call_indirect`, which `WasmCodeModel` decodes there, stay as they
are: `stackEffect` has no count for the two, so `WasmBodyTree.measure` declines them. A count (the
type's parameters and the index) would open them to the passes here; measure it.

Then: no module larger than `a82593536`'s over the Workers, the components and the corpus, each
validated by `wasm-tools` (the compiler does not report an invalid one); the sizes in `.kb`,
`doc/{en,ja}` and the examples' READMEs restated; the tests of the passes, `WasmTreeShakerCorpusTest`,
`WasmLispCompilerTest`, `WasmLispCompilerIntegrationTest` and the native verify again.

## Exit

The merge is on integration with no module larger, or what grew and why recorded in
`.kb/optimize-dead-code-elimination.md`.
