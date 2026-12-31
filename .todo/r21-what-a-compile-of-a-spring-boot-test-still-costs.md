# What a compile of a Spring Boot test still costs

Difficulty: Medium

`examples/java/spring-boot-test` (two classes, four tests) as a component at `off`: 177 s of wall and 718 of CPU, 4.7 GB
(2026-12-31, load 12-20; `.kb/jvm-export.md`, "The plugin's `test` goal"). Reading the Java source 88 s, macros, libraries
and pruning 17, generating 71.

The outputs stay byte-identical for 1 and 2; 3 changes class files.

## Plan

1. **The JIT.** Of 957 CPU s in a run under the flight recorder the main thread's samples are 295, the parallel scans' 45
   and the collector's 59: the rest is the JIT compilers'. The plugin starts that JVM itself (`TestRuns`), so its options
   are the plugin's to choose. Measure the number of compiler threads, the first tier alone and the heap's first size, wall
   and CPU, on the example and on a small test class; kept only where no wall is longer.
2. **The lowering's fourth pass** (41, 12, 12 and 13 s). The first pass does not tell all that may be `null`; one that does
   saves a pass and changes spring-di's bytes, whose second pass learns more (`.kb/java-frontend.md`, "The lowering's
   passes"). To keep the bytes a pass has to be made again where what it would tell at its end is more than what it was
   told, the tests of a dereference included, not the texts alone.
3. **A long chain of `if`s in the JVM's cut** (`compiler/AstOutliner`). `%string`'s, an arm a class, is cut into some 1,000
   closures one inside the other. A chain cut into a few runs, as a flat `cond` is (`Cutter.splitClauses`), is less to
   compile and to load.
4. **The memory at `default`**: four test classes with `@MockitoBean` still take 13.3 GB (17.8 before the readers of
   `JavaResumable` were kept as places). Where that peak is has not been measured: a class histogram at each stage behind
   the generating.
