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

Candidates, by measurement at d9b7e36c3 (2026-12-20; a JVM's compile thread, probed build
printing ThreadMXBean current-thread CPU; JFR profile 10 ms for sample attribution; the
`WebMvcApplication` figure is the median of 3 runs unless named, others one run; other
workers load the box, so walls are not compared):

- Baseline, the served corpus's closed flags (`--no-wasi --optimize=closed` and its
  sources; the main thread does Java read+lowering, the front end, the start-up run and
  fold, and the started module's backend; the as-it-came module compiles on a fork):
  - `WebMvcApplication`: JFR 130 s samples = Java read+lower 21, front end 76, backend 35-44.
    Front end: start-up image 62.3 (run + fold; kept "run here"), pruner 4.38, user-macro
    2.7, language libs 1.1, macos libs 1.1, prelude 2.55 (names 0.10, surface fixpoint
    1.40), exit 0.03. Backend: `expandTopLevelDefinitions` 4.7 (usesSymbol 27.9 M calls /
    20.6 M nodes; of it the nine system generics' walks 0.39: 9 x ~43 ms), ref-type fold
    3.1, outliner ~0; JFR `compileProgram` 17 s, its `shakeCore` 13 s, `compileDefunBody`
    2 s. Module 2,445,301 B / gzip -9 -n 1,206,485.
  - `Application`: front end 66.1 (start-up image 52.6: run 4.1, fold 46.1; pruner 4.23,
    rounds 1.33 + 1.10; user-macro 2.8; language 1.2; macos 1.1; prelude 2.4, fixpoint
    1.3); backend 39.9 (`expandTopLevelDefinitions` 4.56, ref-type fold 2.5). Module
    2,150,608 / 1,057,893.
  - `spring-boot-webmvc` Worker: front end 160.1 (start-up image 130.9; pruner 9.69, rounds
    2.78 + 2.58; user-macro 5.5; language 1.7; macos 2.5; prelude 5.7, fixpoint 3.28,
    names 0.26); backend 79.7 (`expandTopLevelDefinitions` 9.72, usesSymbol 41.5 M calls /
    29.4 M nodes; ref-type fold 5.25). Module 5,048,964 / 2,459,431.
  So the start-up image and its fold (o40's) are now the biggest stage of all three; the
  prelude selection and the pruner are next in the front end.
- The pruner's synthesized entries (`LibraryDefunPruner.rootSynthesized`): the second
  round is done (2026-12-20). One `Spellings` lives across the rounds and each round hands
  it only the forms gone live since (17 more forms in both); every walk reads each form
  once. Main-thread CPU: WebMvc round 2 1,109 -> 128 ms (median of 3 / 2), prune 4,378 ->
  3,207 ms; Boot round 2 2,581 -> 342 ms, prune 9,687 -> 7,286 ms (one run each);
  Application prune 4,231 ms before, not re-probed. Left: the first round (1.2-1.3 s
  WebMvc, 2.65 s Boot) and the prelude's surface fixpoint (1.40 / 3.11 s) ask the same ~17
  whole-program walks once each: names 0.10/0.26 s, prints-readably 0.10/0.26,
  wide-element-stream 0.12/0.31 (with opensComputedWideStream 0.17/0.20), make-array
  0.10+0.05/0.20+0.11, computed-package-designator 0.09/0.12, operator-function
  0.08/0.12, read-from-string 0.07/0.21, write-to-string 0.06/0.19, setf macro pair
  0.10/0.24, pprint 0.04/0.11, loop 0.04+0.04/0.12+0.11, format 0.03/-, eval-operators
  0.04/- (WebMvc / Boot). Fusing them into one traversal or a head-symbol index would cut
  round 1 and the fixpoint by ~2 s WebMvc / ~5 s Boot (ceiling); not done (next round).
- The backend: `compileProgram` outside the shake ~17 s JFR samples WebMvc (of the
  backend's 35-44 s). `expandTopLevelDefinitions` 4.7 s WebMvc / 10.1 s Boot is spread over
  ~20 helpers (largest ~0.3 s: `computeDescendantStructTags`, `referencesFunction`,
  `usesSymbol`, `usesAnySymbol`, `anyCons`, `splitQualified`, `containsFunctionReference`);
  the nine system generics' `usesSymbol` walks 0.39 s WebMvc / 0.74 s Boot become one
  names walk + 9 lookups (below 1 s alone). No single duplicated whole-program walk over
  1 s found at d9b7e36c3; the ~100 walks' merge needs an audit of which same forms are
  asked the same question twice.
- The lowerings and class objects: `language libs` (the Java lowering) is 1.1 s WebMvc /
  1.7 s Boot at this head; the 2026-12-14 numbers (lowerings 4.8 s each, class objects
  14 s) are stale and not re-measured separately.
- The JIT: 2026-12-14, C2 (`-XX:-UseJVMCICompiler`) 132 s against 144 at load 5-9, 500 CPU
  seconds against 619; C1 alone 203 s. A JVM takes no option from the program it runs:
  only a compile run as a JVM of its own (`main` starting `java` with the option, as the
  binary runs itself again for its heap floor, `cli/CompileHeap`) could choose, at the
  price of a second JVM's start and memory. Not where the compile runs in another
  program's JVM (the Maven plugin).

Not a raised limit or budget, not a test taken out.
