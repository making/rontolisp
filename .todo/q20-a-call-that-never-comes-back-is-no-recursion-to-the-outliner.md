# q20. A call that never comes back is no recursion to the outliner

Difficulty: Low

`WasmOutliner` takes no run calling a function of its own function's component of the call graph
(`.kb/optimize-dead-code-elimination.md`, "A run of instructions, once"): a frame more a level cuts
the deepest recursion. That graph follows the calls of the functions that never come back too, and
what ends a program by name writes its text through a stream's dispatch, which may call everything:
whatever may end so is of one component with its callers. The 306 regions of `spring-boot-webmvc`'s
Worker that pass their monitor (`%java-monitor-pass` -> `%java-unforeseen` -> `%java-refused`) share
no run holding that call: 772 B.

Measured by a probe (2026-12-26, 2af9e02bb, raw / gzip -9), the calls OF the functions
`WasmDeadEnds.never` finds left out of the callees `WasmOutliner` hands to `components`:

| module | before | without them |
| --- | --- | --- |
| `spring-boot-webmvc`'s Worker | 2,813,581 / 1,787,319 | 2,811,296 / 1,787,359 |
| `spring-di`, `--optimize=size` | 1,052,124 / 625,376 | 1,049,216 / 625,489 |
| hello-mvcfn on the lite library, Worker | 170,582 / 95,755 | 170,534 / 95,738 |
| the same at `--optimize=closed` | 133,582 / 75,730 | 133,569 / 75,722 |
| hello-clack | 346,541 / 174,763 | 346,517 / 174,781 |

httpbin and `java/http/Server.java` keep their bytes. The compile takes the same time, and the
Boot Worker answers 23 requests as before under node, in one instance and each in its own.

Plan:

1. `WasmColdCode.of` has `WasmDeadEnds.never` already: answer it, and leave those calls out where
   `WasmOutliner` reads what a body calls.
2. `WasmOutlinerTest#aRunStandsWhereAFrameMoreWouldCount`: a run calling a function that calls
   back and ends in `unreachable` is taken.
3. No module larger raw: the Java examples, size-report and the ci-spec corpus, at size and at the
   speed levels (`outlineAside` holds a miss to the same rule). A recursion through a function that
   never comes back -- a handler that signals again, run in the frame of the signal -- goes a
   frame deeper a level: measure how deep it goes before and after.
