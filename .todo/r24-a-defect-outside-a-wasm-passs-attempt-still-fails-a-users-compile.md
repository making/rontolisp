# A defect outside a wasm pass's attempt still fails a user's compile

Difficulty: Medium

Where assertions are off, `WasmBodyRefusal.attempt` leaves a body as it was for a defect of the pass
(`.kb/optimize-dead-code-elimination.md`, "A body a pass leaves alone"). It stands around the reading of a body, and in
some passes around its rewriting. A throw from the rest ends the compile of a user, who would rather have the longer
module:

- the rewriting behind the reading, in `WasmFieldsOnce`, `WasmValuesOnce`, `WasmMissLandings`, `WasmDeadEnds`,
  `WasmLocalOrder`, `WasmPeephole`, `WasmBoxedReads` and more;
- `WasmFrameParams.entered` and `WasmCallSites.shortened`, which shorten a body by the rules of `WasmFrameEnds`: a walk
  of `WasmOperandOrder` off its list ended the Worker of `examples/java/rest-controller` there at `--optimize=size`
  (`03b6ce0948`);
- what decides over the whole module (`WasmCallSites`, `WasmUnusedParams`, `WasmConstantParams`, `WasmOperandParams`): a
  body left alone would not fit its callers any more.

Nothing throws there in 578 compiles (2026-12-31).

## Plan

1. A pass a module can do without answers the module it was given: one wrapper around each of those in
   `WasmLispCompiler.shakeCore`, not around the shaker and what renumbers for it. Where assertions are on, an
   `AssertionError`, as `attempt` has it.
2. A test beside the ones of `WasmBodyRefusalTest`; every module the same bytes.
