# The interpreter reports reflection only under the flag

Difficulty: Low

Since 2026-12-17 (`--java-reflection-report`, `.kb/java-frontend.md`) the interpreter writes
`warning: ... answers as unregistered` and `warning: Class.forName("..") found no class` lines
to standard error on every run, with no flag; a compiled program writes them only when compiled
with the flag. A JDK writes nothing there. Measured on a probe asking
`Class.forName` of a computed name inside a `try`, as Spring's `ClassUtils.isPresent` does for
every optional library it looks for: the JDK prints `false` / `true` and nothing on standard error;
the interpreter prints a warning line before each answer. A Spring application run on the
interpreter so writes one line per class it probes for and does not find.

1. The interpreter (CLI and the REPL's evaluator) reports only when `--java-reflection-report`
   is given, as the compiled targets do; standard error with no flag is the JDK's.
2. Pin it by extending the existing test that pins the report
   (`aJavaProgramReportsReflectionOnUnkeptClassesOnceEach`): the interpreter's standard error
   with no flag is empty, with the flag it holds the lines.
3. `doc/{en,ja}` and `.kb/java-frontend.md` say the flag applies to every target.
