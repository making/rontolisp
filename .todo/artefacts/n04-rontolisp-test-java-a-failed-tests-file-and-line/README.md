# n04: `rontolisp test` of Java files: a failed test's file and line

What `.kb/java-frontend.md`, "Tests of a program", "A failure's frame", was taken with
(2026-11-28, JDK 25.0.5.1, surefire 3.6.0, JUnit Jupiter 6.0.3, AssertJ 3.27.7, wasmtime
51.0.0). Nothing of a JDK, of JUnit or of AssertJ is here: programs written here and what
running them printed.

- `probes/lines/`: twenty failing tests of every place a failure is made (a check of AssertJ,
  an assertion of JUnit's, the code under test, a helper of the class and of the class
  above, a lambda, a chain over three lines, a wrapped exception, a nested class, soft
  assertions, a parameterized run, a failure caught and thrown again, a `finally`, a
  `@BeforeEach`). `surefire.out` is `mvn -o -q test` of the project (its trace lines are
  the oracle); `interp.out`, `jvm.out`, `wasm.out`, `comp.out` the four legs of
  `rontolisp test --java-source-path src/main/java --java-source-dep
  org.junit.jupiter:junit-jupiter-params:6.0.3 src/test/java`, each line under a problem
  the innermost frame of `src/test/java` of surefire's trace.
- `probes/javac/Lines.java`, `Lines.jdk.txt`: the line a JDK's frame names for a throw from
  an expression written over lines, eighteen shapes (`javac -d classes Lines.java && java
  -cp classes Lines`).
- `probes/soft/`: the line AssertJ writes under each soft failure (`.todo/n28`).
- `probes/small/`: one test of one check, the smallest run of `sizes/`.
- `sizes/sizes.txt`: the bytes before and after, and the other design's on a `.wasm`.
- `tools/`: `extract.py SPEC NAME DIR` writes a `standalone:` case of `java-spec.yaml`;
  `run.sh LEG DIR` runs it on a leg (`J` the jar); `oracle.sh DIR` on the JDK through the
  test tree's `JavaTestOracle` (`W` the checkout, `CP` its test class path);
  `setstdout.py SPEC NAME FILE` writes a case's `stdout:`; `sizes.sh OUT JAR...` (`PROBES`
  this directory's `probes`, run from the checkout).
