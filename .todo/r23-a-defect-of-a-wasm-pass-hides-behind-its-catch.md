# A defect of a wasm pass hides behind its catch

Difficulty: Medium

The passes of `am.ik.wasm` catch `RuntimeException` around each body (38 places) and leave the body as it was. That is
meant for a body `WasmCodeModel` does not read (`IllegalStateException`, "unhandled ... opcode"); any other throw is taken
for one. The module is right, only longer, and no test, warning or log tells.

- `WasmOperandOrder` walked off its list for a while, unseen until a caller that catches nothing (`WasmCallSites`,
  `WasmFrameParams`) met such a body and the compile failed.
- Still there: `WasmCastMisses.rewriteEntry` drops its spans in the order their blocks open. Where one such block stands in
  another, the second span lies in front of the first, the copy asks for a negative length, and the body keeps every
  re-read (3 bytes each). Seen in one body of `examples/java/spring-di` at the default level.

The exceptions JFR records (`jdk.JavaExceptionThrow`) over 35 compiles of 14 programs, hello-java to hello-mvcfn-spring,
most at size (2026-12-31): the model's own, and that one of `WasmCastMisses`.

## Plan

1. The code model refuses with a type of its own and a pass catches that one. Any other throw is a defect: it fails the
   compile where assertions are on, which every test has, and leaves the body as it was where they are off.
2. `WasmCastMissesTest`: one block in another; the spans sorted.
3. The ci-spec corpus and the programs of `examples/java` compiled with assertions on: what else comes up.
