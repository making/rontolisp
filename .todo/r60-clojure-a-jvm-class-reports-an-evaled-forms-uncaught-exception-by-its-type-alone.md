# Clojure: a JVM class reports an `eval`ed form's uncaught exception by its type alone

Difficulty: Medium

```clojure
(eval '(throw (RuntimeException. "boom")))
```

as a JVM class ends with `Unhandled condition: Condition of type C%E-EXCEPTION was signalled.`;
the interpreter, and the same class where the program itself throws, report
`java.lang.RuntimeException: boom` (2027-01-02). A refusal of the run-time library under `eval`
(`(eval '(first 5))`) keeps its text, and a `catch` around the `eval` reads the exception right
(`(str e)` is `java.lang.RuntimeException: boom`), so only the uncaught report loses the
`:report` of a condition class the compiled program defines and the forms lowered at run time
signal. See `.kb/error-handling.md`, "An uncaught condition reports ONE line", and
`.kb/jvm-run-time-lowering.md`.

Done when the class reports the line the interpreter does, pinned in a test that runs the class
(`ClojureClassFilesLoweringTest`), and programs lowering nothing as they run are byte-identical.
