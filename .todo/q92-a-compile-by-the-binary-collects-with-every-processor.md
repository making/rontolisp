# A compile by the native binary collects with every processor of a large machine

Difficulty: Low

G1 takes 43 parallel and 11 concurrent threads of 64 processors. `rest-controller`'s closed Worker, three compiles started
together (2026-12-30, load 13 to 17): 110.6 s and 322.7 CPU s with those, 113.3 s and 277.6 CPU s with
`-XX:ParallelGCThreads=8 -XX:ConcGCThreads=2`, 114.8 s and 315.1 CPU s with the concurrent ones alone. The Maven plugin
gives a binary the two on a machine of more than 8 processors (`WasmMojo`, after asking the binary whether it takes them);
a compile by the command line has none.

`cli/CompileHeap` starts every compile again with options of its own and knows whether the binary collects with G1.

## Plan

1. Give the two options there where the machine has more than 8 processors, before the command line's own.
2. Take them out of the plugin (`COLLECTOR_THREADS`, `CompilerBinary.takes`), whose binary is always of its own build.
3. Measure the Boot Worker, the corpus and a small program on the whole machine, CPU and wall: kept only where no wall is
   longer. Then `.kb/native-binary-heap.md` ("Open") and `.kb/spring-native-lessons.md` ("8 collector threads").
