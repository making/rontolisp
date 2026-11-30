# k17. Java front end: what is left of the exceptions' run time (from j88, j99, k06)

Difficulty: High

**Important -- licence and naming: read `.kb/java-frontend-provenance.md` before writing
anything.** No JDK jar, source, Javadoc text or test is copied or translated; a message is
matched by running a program under a JDK.

The state: `.kb/java-frontend.md`, "Exceptions" and "Static initialization". An error the run
time raises out of a lazy static initialization now ends it as the language does where the
program holds such errors anyway (a catch clause takes one, or it has threads), and marks the
class unusable everywhere (`.todo/artefacts/k17-java-front-end-what-the-exceptions-run-time-left/`).

- **A program that catches no error of the run time and starts no thread** lets such an error
  pass out of the initialization as itself: the report names it, where a JDK's is
  `java.lang.ExceptionInInitializerError` and `Caused by: <it>` (`deviations.md`; the artefacts'
  `FirstUncaught.java`), and a later use's `NoClassDefFoundError` text has no cause line.
  Holding the error there costs 31 KB of wasm. Lead, not made: the `finally` that marks the
  class also sets a flag the report reads (`%java-uncaught-line`'s variant, in such programs
  only). In such a program nothing but a `finally` stands between the error and the report, but
  one ending abruptly swallows it, and one throwing an object a catch takes replaces it: the
  flag would then wrap the next report. Clearing it where a catch clause is entered and at the
  start of a `finally` that can end abruptly bounds that; measure both and the cost. Also: an
  eager initialization raises such an error before `main` (`deviations.md`).
- **A program that throws one exception is 46,765 B of wasm** (`Fib` 2,868 B). 25 KB of
  it is the pipeline's, for any program that can build a condition with a `:report`: the
  print-object seam (`%pos-walk` and its helpers, 8.8 KB), the printer (7.7 KB) and the
  report through a string stream (8.5 KB). Leads, each the pipeline's and each measured
  before it is kept: `%pos-walk` only where a program prints a cons or a vector that can
  hold an instance; a report that is one string asked without a stream. Also: the prelude
  keeps a function a program names in ANY position (`LispPreludeLibrary.process`,
  `symbolNames`): `'character` and `'bit` still keep two small functions.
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
  `.kb/java-frontend.md`, "Exceptions").
