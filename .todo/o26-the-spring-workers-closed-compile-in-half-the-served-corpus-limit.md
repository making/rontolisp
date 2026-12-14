# The Spring Workers' closed compile in half the served corpus's limit

Difficulty: High

Spring's native-image route is the reference for this item: `.kb/spring-native-lessons.md`.

Goal: `examples/cloudflare-workers/rest-controller`'s `Application` and `WebMvcApplication`
(`@EnableWebMvc`) compile at `--optimize=closed` with half of the served corpus's 300 s a
compile to spare for a loaded host, on a JVM and by the native binary. The modules the same
bytes.

Done: by the binary (G1 on Linux), and the same bytes on any load (the start-up run's and the
fold's budgets are counts). Measured 2026-12-14 (`.kb/startup-image.md`, "The image", Cost;
64 cores): three at once from load 20, the binary 114 s; five at once, load 6-14, 123-125 s;
six at once (three JVMs, three binaries), load 11-17, 127-129 s; `rest-controller` 86 s.

Left: on a JVM past load 15. The same six at once: the JVMs 138-150 s (`rest-controller` 113
s); 2026-12-12, six at once at load 21-35, 155 s. A JVM's compile is 598-635 CPU seconds, 371
of them its JIT (GraalVM's JVM: Graal through JVMCI, 18 compiler threads, on-stack
replacement 109 s): six JVM compiles at once make most of the load they then run under.

Candidates, by measurement (a JVM's main thread, JFR, `@EnableWebMvc`, 2026-12-14 unless
dated):

- The JIT. C2 (`-XX:-UseJVMCICompiler`) 132 s against 144 at load 5-9, 500 CPU seconds
  against 619; C1 alone 203 s. A JVM takes no option from the program it runs: only a compile
  run as a JVM of its own (`main` starting `java` with the option, as the binary runs itself
  again for its heap floor, `cli/CompileHeap`) could choose, at the price of a second JVM's
  start and memory. Not where the compile runs in another program's JVM (the Maven plugin).
- The seven lowerings (4.8 s each; `lowerReached` 19 s): a lowering runs again while one
  declares a class or finds one made; the last three find 146 changes in 15 s. The module's
  order is the order methods were first reached over all the lowerings, so a lowering cut
  short or skipped changes the bytes (reachability analysis by made classes, 2026-12-14:
  the module 3.6 KB larger).
- The class objects (`JavaLowering.classObjects`, 14 s): made 24 times, one of them kept.
  Made again only where nothing changed since the last: 2 of the 24 (0.9 s), and their forms
  differ. `placed` 3.2 s, `classMemberFunctions` 2.4, `classMembersFunction` 2.2.
- The fold (`StartupFold`, 17 s with its index): `join` and `widened` most of it; the
  dispatch's string sets and `defuns.containsKey` 1 s, `Readers`' `HashSet` 1.2 s (a reader
  added again).
- The pruner's synthesized entries (`LibraryDefunPruner.rootSynthesized`): two rounds, 1.7
  and 1.6 s, some twenty walks of the live forms each, none over 0.5 s; the prelude's surface
  checks once more, 1.8 s. The walks are of the same forms and keep nothing: run at once,
  or a round over the forms gone live since where a walk is an "any form" fact.
- The backend: some 100 whole-program walks of `compileProgram` outside the shake (22 s a
  thread; `expandTopLevelDefinitions` 7.5, the nine system generics' `usesSymbol` walks 0.6),
  the outliner 4.2 s, the ref-type fold 3.9 s.

Not a raised limit or budget, not a test taken out.
