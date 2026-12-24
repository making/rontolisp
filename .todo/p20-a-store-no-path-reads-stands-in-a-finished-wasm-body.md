# A store no path reads stands in a finished wasm body

Difficulty: Medium

`WasmLocalSink` drops a store into a local the function has no load of. One whose value no path reads,
the local stored again first, stands: once locals share slots, a slot has loads of other values. Most are
the `local.tee` of a call's result that is used off the stack at once; of the `local.set`s, a `ref.null`
ahead of the value. Counted in finished modules by the liveness of every local, 2026-12-24, the Workers
at `closed` with their start-up taken, raw / `gzip -9`:

| Worker | tees | sets | with them | without |
| --- | --- | --- | --- | --- |
| hello-servlet | 269 | 25 | 179,676 / 86,717 | 179,013 / 86,555 |
| hello-mvcfn-spring | 1,369 | 103 | 665,888 / 403,494 | 662,588 / 402,382 |
| rest-controller | 2,634 | 440 | 1,531,905 / 851,246 | 1,524,281 / 847,071 |
| spring-boot-webmvc | 8,189 | 933 | 3,333,669 / 1,919,527 | 3,312,220 / 1,910,830 |

The first two were compiled with a prototype in both places of plan 2; the other two are it run over the
finished module, `WasmLocalSink` and `WasmFrameEnds` behind it, until nothing goes (the two ways agree
within 8 B on the first two). Every module validates; none was run.

Plan:

1. The flow graph of `WasmLocalCoalesce` in a class of its own, with the liveness of every local, not of
   those that may share only. It takes `call_indirect` and `return_call_indirect`, which stand behind the
   table passes alone: a call in a `try_table` reaches its handler. A dead `local.set` is a `drop`, a dead
   `local.tee` nothing. The stores of a local that is never null stay: validation asks for one ahead of a
   load.
2. Ahead of `WasmLocalCoalesce`, and ahead of the last `WasmLocalSink` and `WasmFrameEnds`. The last
   place alone gives 436 of hello-servlet's 663 B and 1,983 of hello-mvcfn-spring's 3,300.
3. Failing cases first, in `WasmLocalCoalesceTest`: a store read on one path of two, in a loop's next
   round, and in a handler alone.

Exit: no module of the Workers, the components and the corpus larger, the same answers on the four
backends, the sizes restated where `.kb/optimize-dead-code-elimination.md`, "The end of a frame", has them.
