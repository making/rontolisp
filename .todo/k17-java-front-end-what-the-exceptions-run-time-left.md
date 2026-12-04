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

- **A program that throws one exception is 47,843 B of wasm** (`Fib` 2,687 B). Measured
  (`.kb/java-frontend.md`, "What a program that throws carries"): every print operator of
  such a program goes through the print-object seam, in `Throws` from six places, three of
  them the report arms a raw failure needs; with the other three gone, its IR compiled back
  is 46,861 B of 48,145. What only the walk (`%pos-walk`) reaches is 12.0 KB of code; the
  printer stays for the raw failures' report, which `%java-host-report` reads. The walk is
  needed wherever a printed value can be a cons or a vector holding an instance, and a
  `type-error`'s datum is any value, so the earlier lead ("only where a program prints such a
  cons") holds for no program with a checked accessor. Lead, the pipeline's: the native
  printers (wasm, JVM, interpreter) call the generated leaf for an instance they meet inside
  a cons or a vector, so no program carries the walk; its `*print-level*`,
  `*print-length*` and cycle guards (`%pos-on-path`, `%pos-chain-stop`) move with it. Also:
  the prelude keeps a function a program names in ANY position
  (`LispPreludeLibrary.process`, `symbolNames`): `'character` and `'bit` still keep two small
  functions.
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
- **Two threads tracing exceptions at once read each other's numbers**
  (`Throwable.traces`): a circular reference could be written twice, or a line as one. A
  set of identities costs each program that reports an exception 2.4 KB more (measured:
  `.kb/java-frontend.md`, "Exceptions"). Lead, not measured: a trace hands its own number
  down instead of reading the counter again, which leaves only the increment to race.
