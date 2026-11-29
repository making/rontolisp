# n28: AssertJ's line under each soft failure

What `.kb/java-frontend.md`, "Soft assertions" (the line under each failure) and "A
failure's frame" (a check's own failure names its caller), was taken with (2026-11-29, JDK
25.0.5.1, surefire 3.6.0, JUnit Jupiter 6.0.3, AssertJ 3.27.7, wasmtime 51.0.0). Nothing of
a JDK, of JUnit or of AssertJ is here: programs written here and what running them printed.

- `probes/copies/`: `mvnw -o -q test` of the project. `surefire.out` is `CopiesTest`: what
  `errorsCollected()` answers (copies or not, by class; cause, suppressed, trace, compared
  values), a failure made in one place and collected in another, messages ending with line
  breaks, `check`, `assertAlso`, a thread, a method reference, requirements, a proxied
  assertion class, initializers, a failure with no message, `decorateErrorsCollected`
  overridden. `traces.out` is `-Dtest=TracesTest`: the traces of what `failWithMessage`
  throws from a class, a class above, a lambda, a helper, another assertion class, the main
  code; `AssertJMultipleFailuresError`'s text of each kind of failure, and a line already
  there.
- `probes/plain/`: programs that are no run of tests (`jdk.out`, `Unrun.jdk.out`: `javac`
  and `java` with AssertJ on the class path; `interp.out`: `rontolisp Main.java`). `Unrun.java`
  printed the same on the four legs as on the JDK.
- `probes/slow/`: a check of the program's that sleeps in an `@Timeout` test, and one that
  does not (`jdk.out`: n04's `tools/oracle.sh`; the four legs by `tools/run.sh`). A `let`
  of a special variable around the check was refused by the component backend here.
- `sizes/sizes.txt`: the bytes before and after.

The soft case of `java-spec.yaml` was checked as n04's `tools/` do it: `extract.py`,
`oracle.sh` for its stdout, `run.sh` on the four legs.
