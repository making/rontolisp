# The first reflective call compiles the member tables of every class

Difficulty: High

Filed 2026-12-13 from o29 (the first request of a Spring Boot Worker).

V8 compiles a wasm function at its first call. The table `%class-members` of a program is
functions of 256 arms (`JavaLowering.segmented`, `TABLE_SEGMENT`), an arm a class with the
calls making its methods, fields and constructors inline, each function ending in a call
of the next. So the first `Class.getDeclaredMethods()` of a request compiles every arm of
every class up to the one asked.

Measured on the Spring Boot probe's Worker (6,020,206 B, the start-up image in; node 24,
`--trace-wasm-compilation-times`, load 6; the probe and the scripts are
`.todo/artefacts/o29-spring-boot-webmvc-application-on-wasm/boot-probe/`):

| Function | Body | Machine code | Compile |
|---|---|---|---|
| `%class-members%placed%rest` | 85,688 B | 1,048,880 B | 51 ms |
| `%class-members%placed%rest%2` | 103,548 B | 1,376,044 B | 42 ms |
| `_dispatch_0` | 28,549 B | 337,572 B | 12 ms |
| `_func_326` (the first compiled) | 59,083 B | 1,089,204 B | 8 ms |
| `%string` | 55,689 B | 290,764 B | 8 ms |
| `%class-annotations%placed%2` | 80,082 B | 253,388 B | 5 ms |
| `%class-annotations%placed` | 17,205 B | 93,512 B | 4 ms |
| all 3,761 functions the first request compiles | 1,045,612 B | 9,003,324 B | 141 ms and what the whole milliseconds leave out |

The first fetch of an instance is 379-395 ms (instance 20, `_initialize` 152-168, the
request some 210); the two member tables are 93 ms of it, which the sampling profiler
shows as 95 ms of self time in `Class.getDeclaredMethods()` (`profile.mjs`,
`profile-report.py`). With the module compiled ahead (`node --no-wasm-lazy-compilation`)
that time is gone. A member arm is some 340 B of wasm and 4 KB of machine code; the
annotation tables compile ten times faster a byte. `wrangler dev` 4.173 shows the same
shape as node (first request 326-330 ms, the next with a `@PathVariable` 62-74, then 9;
`rest-controller` 211-217, 19, 8); what Cloudflare's own hosts do with a module compiled
when it is deployed was not measured.

## Candidates (measure each: bytes of every program of the corpus, the first request)

1. An arm a function of its own, the table's functions its tests and calls: a request
   compiles the arms of the classes it asks. Some 15 B an arm (500 arms here: +7.5 KB raw).
2. The arms sorted by kind and cut into groups of a few, a function choosing the group by
   comparisons instead of a chain through every function before: some +1.5 KB here, a
   group asked compiled whole (8 arms: 33 KB of machine code, about 1.3 ms).
3. Either with the bytes taken back elsewhere in the tables (the tests of a chain, the
   repeated package and class texts of an arm's calls).

Size comes first (`.kb/size-measurement.md`): a lever that grows an existing module needs
the list of what grows and by how much before it goes in. Measure `rest-controller`'s
Worker too (first fetch 184-192 ms).

## Done when

The first `getDeclaredMethods()` of a request compiles no arm of a class nobody asked, on
the Spring Boot probe and on `examples/cloudflare-workers/rest-controller`, with the bytes
and the first request of both recorded in `.kb/startup-image.md`, "The first request".
