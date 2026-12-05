# k17. Java front end: what is left of the exceptions' run time (from j88, j99, k06)

Difficulty: High

**Important -- licence and naming: read `.kb/java-frontend-provenance.md` before writing
anything.** No JDK jar, source, Javadoc text or test is copied or translated; a message is
matched by running a program under a JDK.

The state: `.kb/java-frontend.md`, "Exceptions" and "Static initialization". An error the run
time raises out of a lazy static initialization ends it as the language does, and the report
of one nothing caught names the `ExceptionInInitializerError` in every program -- where the
program holds no such error, by a mark the initialization's end sets and a `finally` puts
aside (`.todo/artefacts/k17-java-front-end-what-the-exceptions-run-time-left/`). Left of it,
both in `deviations.md`, each waiting for a program that needs it: a later use after a
`finally` swallowed such an error, in a program that holds none, raises `NoClassDefFoundError`
with no cause (nothing holds the error's text; holding it is the 31 KB of wasm a handler
costs); an eager initialization raises such an error before `main`.

- **A program that throws one exception is 33,093 B of wasm** (`Fib` 2,687 B; the
  artefacts' `README.md`, "walk/"). The print-object walk every such program carries
  (`%print-object-str`: a `type-error`'s datum is any value) writes to one stream and is
  5.1 KB of code; what else a raw failure's report needs is the value printers (1.7 KB
  each), `%condition-report-str` and its report lambdas (2.7 KB), `%signal-text` (1.0 KB).
  The lead this item held -- the value printers calling the generated leaf for an instance
  they meet, so that no compiled program carries the walk -- needs wasm's to-string capture
  made reentrant first: `_princ_to_str` writes into linear memory at `HEAP_PTR` under one
  global flag, and Lisp code run in the middle of it (a method, a report) would start and end
  a capture of its own there (`.kb/clos.md`, "print-object"). The JVM's printers build Java
  strings; their render path (`_renderPath`, `_renderDepth`) would be saved around the call,
  and the call's own unwinding restored. The interpreter keeps the walk either way, so the
  printers would have to stop where it does (an array of rank other than 1 is not walked).
  Also: the prelude keeps a function a program names in ANY position
  (`LispPreludeLibrary.process`, `symbolNames`): `'bit` in `type-of`'s and `java.lisp`'s
  comparisons keeps `bit` in `examples/java/shop` (131 B).
- **`StackOverflowError`** where a backend can (`.kb/interpreter-stack.md`); it waits for a
  program that needs it.
- **A `NullPointerException` the run time raises has no message**; a JDK's names the null
  expression by its class file's names (`"<local4>"` under the source launcher). Matching
  `javac -g`'s text needs the expression at the raising site.
- **The location line under an uncaught exception names a statement, one frame**
  (`  at Uncaught.java:4 in Uncaught.check(int,int)`), after the causes: the pipeline's
  line, not a JDK's `\tat Uncaught.check(Uncaught.java:4)` frames under each exception. An
  `ExceptionInInitializerError` out of the class the program starts at has no line (the
  wrapping `throw` is generated, at no position); a thread's report has none. An
  expression inside a statement is not located (`JavaLowering.located`).
- **Two traces of ONE exception at once can take each other's marks** (`Throwable.traces`;
  each trace hands its own number down, so traces of different exceptions, a trace inside
  another included, do not meet). Two threads printing the same exception, or exceptions
  sharing a cause, could write a circular reference twice or a line as one. A set of
  identities per trace costs each program that reports an exception 2.4 KB more (measured:
  `.kb/java-frontend.md`, "Exceptions").
