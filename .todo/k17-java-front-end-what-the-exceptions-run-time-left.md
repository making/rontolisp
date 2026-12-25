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

- **What a program that throws one exception still carries** (2026-12-25; `init/size/Throws.java`
  of the artefacts, raw / gzip -9: 9,375 / 4,823 B `--optimize=closed`, 10,658 / 5,161 by
  default, 20,105 / 10,278 and 23,697 / 11,124 that morning, 33,093 raw 2026-12-05; `Fib`
  2,126 / 1,277). A module that is Java alone signals its raw failures itself and carries no
  print-object walk, no operand report and no list or structure printing
  (`.kb/error-handling.md`, "A program that signals its raw failures itself"), so the lead this
  item held for it -- the value printers calling the generated leaf, over a reentrant to-string
  capture -- is a question of Common Lisp programs alone. Left, measured in that module (code
  6,634 B, data 2,228 B):
  - `_subseq` 509 B, `_string_concat` 479, `_str_search` 470 (`%java-uncaught-line` asks whether
    the text begins with `java.`), `%condition-report-str` 412, `_princ_to_str` 339, `_tilde` 308
    (an error's text is stored as a format control and undone by the report), `%signal-text` 230,
    `%check-stream-runtime` 157.
  - About 600 B of the data are layouts nothing refers to: `usedLayoutTags` keeps every tag that
    is neither a class's nor a structure's (`%PATHNAME`, `%SYNONYM-STREAM`, `%STREAM`,
    `%READTABLE`, `%RANDOM-STATE`) and, behind a landing pad, those the fixed landings build
    (`TYPE-ERROR`, `PROGRAM-ERROR`, `UNBOUND-VARIABLE`), which here build none. Every module
    holding an instance has them, Common Lisp's too.
  - In a Spring Worker, the wrong-argument-count report: `_arity_err` 340 B, its message
    pieces, and in each of five per-arity dispatchers (314-378 B) the code that tells the
    callee's shape. A lambda of another count is, in Java, one called through an interface it
    does not implement: a raw failure would do. The report switched off (`arityReport` null)
    takes 1.7 KB more off hello-mvcfn-spring's Worker (547,759 B: 545,893 with
    `_prin1_to_str` alone, 544,150 with both), but a dispatcher's no-match arm is then
    `unreachable` and has to raise (`emitDispatchCases`, "End default block"; the spread
    `_arity_chk` likewise).
  - `%java-no-receiver` makes a text out of the signature each generated dispatcher hands it
    (`run() has no implementation for its receiver`); a JDK's answer is `ClassCastException`,
    which needs neither (not measured).
- **What an unchecked cast let through** is not yet a `ClassCastException` everywhere
  (`deviations.md`, the artefacts' "raw/"): a call through an interface a class implements too
  (`%java-no-receiver`) and of a lambda of another count are a `RuntimeException`, a value read
  as a `boolean` a `NullPointerException` (`%java-unbox-boolean`), all on the four backends; an
  unboxing as `int` and a call of an interface's method trap on wasm alone.
- **`Object.toString()` of a class overriding `hashCode()` alone** writes the identity hash on
  the four backends, a JDK's `hashCode()`'s (the artefacts' `raw/Digits.java`).
- **Not run with a native binary** since a module of Java alone signals its raw failures itself:
  the "Verify native image" selection. Its Java programs passed through the JVM's CLI
  (`FetchSpecE2eTest#javaHttpClient`, 2026-12-26: 139 passed; the 5 of its `--native` leg
  need a build that carries the precompile shim).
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
