# spring-di: the JVM jar's start-up

Difficulty: Medium

`examples/java/spring-di`'s JVM jar starts in 0.71 s, a JDK 0.55 s (2026-12-02, median of 25
in turn, a host loaded 4-8). Made: tables apart from the code (`.kb/jvm-method-size-limits.md`,
"A table apart from the code"), a character read for its code unboxed
(`.kb/characters-code-points.md`), `split` by `search` (`.kb/java-frontend.md`,
`%java-split-text`): 0.754 -> 0.711 s. Measured and not made: a lower String limit for the code,
methods of no string apart, the jar's entries stored, the class objects made where first
asked (numbers in those files). Levers left, measured on the jar as it is now:

- **The walk left in classes of code**: 33 of some 680 ptrace samples of the program's
  thread, in the classes of the Java library's hot run-time functions (`%JAVA-STRING-HASH`,
  `%JAVA-MONITOR-*`, `%JAVA-VOLATILE`, accessors), each of some 2,000 strings of code. A mark
  of what the run time is (the spliced libraries' defuns) placing them with the run-time
  helpers (a class of 246 strings) would need the splitter to take a second predicate;
  measure its bytes against the 1,000-string code limit's +134 KB for no gain.
- **Class bytes**: 17 MB of class files inflated and copied as each loads
  (`Resource.getBytes` -> `Arrays.copyOf` 5 % of JFR's samples; stored entries -40 ms for
  +13 MB). What the start-up loads and never runs is the lever, not the jar's format.
- **JFR (1 ms, 5 runs, 514 samples)**: `ResourceTable.search`/`matches`/`number` (Commons
  Logging's configuration file, a walk of the resource text) 4 %; `LogManager.addLogger`
  under `Jdk14Logger.getLogger` 4 %; `%class-members%placed` (reflection's member texts) 4 %;
  `Long.valueOf` 2 %.

Measure in turn with the build before each change, the JVM jar at least 25 runs. The probes
(ptrace samples of the program's thread, JFR's samples by dispatch) are in
`.todo/artefacts/n50-spring-di-what-the-wasm-and-the-compile-are-made-of/probes/`.
