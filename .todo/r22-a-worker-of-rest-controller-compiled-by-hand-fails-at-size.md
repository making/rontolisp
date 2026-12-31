# A Worker of rest-controller compiled by hand fails at size

Difficulty: Medium

The compile of `examples/java/rest-controller`'s `Application.java` with `--java-parameters --no-wasi --host-output
--optimize=size` (the source path its build's `target/rontolisp/worker.wasm.status` names) ends in the stage "shortening the
code" with `error: Index -1 out of bounds for length 53`, no module written (2026-12-31, 6d97937177). As its build compiles
it, with `--optimize=closed --emit-worker-entry`, it compiles.

## Plan

1. The trace (`RONTOLISP_DEBUG=1`): `WasmOperandOrder$Body.order` (line 213), from `WasmFrameEnds.round` under
   `WasmCallSites.shortened`. The walk back from a load to the store it reads (`node != store`) runs past the first node of
   its list, so the store is not in the list the load is in. Find the body and why the one was taken for the other's.
2. A smaller program that fails (hello-servlet or spring-di with the same options), as a case of `java-spec.yaml` or a unit
   test of the pass.
3. The fix; the Workers that compile today stay the same bytes.
