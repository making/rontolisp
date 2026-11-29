Probes of a run of tests against the project's own AssertJ 3.27.7 (JDK 25, JUnit 6.0.3).
Every behaviour of AssertJ here was asked of AssertJ running under a JDK (`probes/jdk`,
output in `jdk-*.txt`) or of its public API (`javap`); its sources were given to the front
end only.

- `probes/jdk`: compiled with `javac -cp assertj-core-3.27.7.jar:opentest4j-1.3.0.jar`, run with
  and without opentest4j (`jdk-choice.txt`); `Loads` defines the class path in a loader
  that prints what `Class.forName` asks (`jdk-loads*.txt`); `Logged`, `Watched` hand
  `AssertionErrorCreator` a logging `ConstructorInvoker` and a watched
  `MultipleFailuresError`; `Launch` runs `probes/run` on the JUnit Platform
  (`jdk-checks.txt`).
- `probes/run`, `probes/reflect`, `probes/soft`, `probes/size`: `rontolisp test
  --assertj-from-source-path --java-source-dep org.junit.jupiter:junit-jupiter-params:6.0.3
  --java-source-dep org.assertj:assertj-core:3.27.7 p/X.java` (`-o` for the sizes,
  `sizes.txt`).
