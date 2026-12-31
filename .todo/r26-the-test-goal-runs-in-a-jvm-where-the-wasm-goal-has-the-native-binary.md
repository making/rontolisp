# The `test` goal runs in a JVM where the `wasm` goal has the native binary

Difficulty: Medium

`TestRuns` starts a JVM for every run of the tests: the interpreter's, and the compile of each other backend. The `wasm`
goal compiles with the native binary of the plugin's build where there is one (`engine`, `CompilerBinary`, `BinaryCompile`;
`.kb/jvm-export.md`, "The plugin's `wasm` goal"). Measured 2026-12-31 (wall / CPU s, load 25-58; the compiles at `off`; the
binary is of 2026-12-30, whose Java reader still made five passes over spring-di for the JVM's two):

| | a JVM | its first tier alone | the binary |
|---|---|---|---|
| `CounterTest` of `examples/java/rust-calls-java`, interpreted | 3.2 / 21 | | 0.9 / 1.1 |
| the same, a component | 6.9 / 38 | 4.7 / 10 | 2.0 / 2.0 |
| the same, JVM classes | 7.1 / 40 | 5.7 / 9 | 1.7 / 1.8 |
| a test with a mock, a component | 15.3 / 108 | 14.6 / 26 | 5.2 / 7.2 |
| `examples/java/spring-di`, a component | 50 / 238 | 61 / 79 | 23 / 36 |

The first tier alone is what a project of few sources compiles with now (`TestRuns.compileOptions`).

## Plan

1. `TestRuns` starts the binary `CompilerBinary` finds, under the parameters the `wasm` goal has (`rontolisp.engine`,
   `binary`, `binaryReleases`), a JVM where there is none: the same output, messages and status. `auto` downloads one only
   once a compile was long in the JVM (`SLOW_COMPILE_SECONDS`), and the status it reads that from is the `wasm` goal's own.
2. The interpreter's runs too, unless a test that computes for long is slower there: the binary interprets what a JIT
   compiles in a JVM. Measure one, and `examples/java/spring-boot-test`, whose interpreted run is one or two minutes.
3. Measure the example as a component and as JVM classes by a binary of the tree (the JVM: 153 s, 664 CPU s, 3.8 GB and
   279 / 882, 3.5), and the memory. Then the times in `doc/{en,ja}/java/testing.md` and the example's README.
