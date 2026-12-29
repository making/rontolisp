# A compile by the native binary takes several times the memory it needs

Difficulty: Medium

G1 grows the binary's heap towards 80% of the machine's memory (`-R:MaxRAMPercentage=80`) for no shorter a compile.
2026-12-29, 4 processors in a cgroup of 16 GB, the same bytes throughout (`.kb/test-execution.md`, "The binary's memory
in a test"): `examples/java/guestbook`'s six compiles at once 0.8 to 5.6 GB each and 17.6 s, in 1 GB heaps 0.7 to 1.0 GB
and 17.4 s; the ci-spec corpus to wasm 8.1 GB and 149 s, in 2 GB 2.3 GB and 154 s (175 and 233 CPU s). A Spring Boot
compile: 4 GB as fast as 8 (`.kb/spring-native-lessons.md`, "wants a bound, not a size"). The tests bound it with
`-XX:MaxRAM=`; a user who compiles two programs at once on a 16 GB machine does not. The serial collector (macOS) takes
a third of what G1 does.

## Plan

1. Measure the levers a start takes, for hello, guestbook, the corpus, `rest-controller`'s Worker and the Boot one, on 4
   processors in 16 GB and on the whole machine, wall, CPU and RSS: `-XX:GCTimeRatio=` (12 by default), a smaller
   `MaxRAMPercentage`, a bound of the program's size given by `CompileHeap`, which runs the binary again anyway.
2. `CompileHeap`'s floor gains nothing under G1 (measured 2026-12-14): with a lever of step 1 it may only cost memory.
3. The one taken keeps the largest compile (the Boot Worker, `-Drontolisp.startup-image=true`) as fast as today and never
   turns a compile that works into an `OutOfMemoryError`. Then `NativeBinary`'s bounds in the tests stay: they are what
   makes growth a failure.
4. `doc/{en,ja}/getting-started/build.md` and `command-line.md` say what the heap does.
