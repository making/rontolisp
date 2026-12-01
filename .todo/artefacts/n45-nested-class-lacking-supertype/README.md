# A nested class whose supertype the subset lacks: measured, and the file withdrawal kept

What `.kb/java-frontend.md`, "A NESTED class whose supertype is gone goes alone", was
decided with (2026-12-01). Nothing of AssertJ, Byte Buddy or a JDK is here: the probes are
written here, AssertJ and Byte Buddy were given to the front end and run under JDK 25, and
what came back is class and method names, counts, sizes and times.

- `jdk/run.sh`: JDK 25 runs the test methods of the corpus case
  `a-project-s-own-assertj-from-its-sources-jar-says-what-it-says-under-a-jdk` (`p/OwnTest.java`)
  directly (`Run.java`) with AssertJ 3.27.7 and Byte Buddy 1.18.3 on the class path, logging
  the classes loaded (`loaded-*.txt`) and the invocations of the methods of AssertJ's
  `Configuration`, `ConfigurationProvider` and `Assumptions` (JFR `jdk.MethodTiming`,
  `timing-*.txt`); `plain` as the case runs, `service` with `service/q/Custom` (a
  `Configuration` of the program's own) registered as AssertJ's service.
  - `plain`: `ConfigurationProvider.<init>()` 1, `Configuration.applyAndDisplay()` and
    `apply()` 0; 223 AssertJ classes, no Byte Buddy class, no `Assumptions`.
  - `service`: `applyAndDisplay()` 1, `apply()` 1,
    `Assumptions.setPreferredAssumptionException` 1, `Assumptions.<clinit>` 1; 598 classes,
    367 of them Byte Buddy's.
- `shadow/Shadow.java`: a nested class inheriting a member type of its own name (JLS 6.4.1);
  `jdk.out` JDK 25's lines, `subset-before.out` / `subset-after.out` the subset's.
- `unqualified/Unqualified.java`: an unqualified call in a class nested in a class loader,
  the class around the loader declaring a method of the name (JLS 15.12.1); `jdk.out`,
  `subset-before.out` (the outer class's method was called), `subset-after.out` (refused,
  as what the subset lacks is in a program's own file).
- `numbers.txt`: the reach of the AssertJ case, the two rules compared on it, the Java
  examples, pgjdbc and `jdbc-postgresql` with `AnyCertificate` nested in `Tls`.
