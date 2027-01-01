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

- **What a program that throws one exception still carries** (2027-01-01; `init/size/Throws.java` of
  the artefacts, raw / gzip -9: 4,761 / 2,805 B `--optimize=closed`, 5,911 / 3,202 by default; 6,852 /
  3,898 and 8,205 / 4,370 on `e02dc879a`, 9,375 / 4,823 and 10,658 / 5,161 on the tree of 2026-12-25). No
  layout nothing makes is left, a wrong argument count is reported as a raw failure
  (`.kb/error-handling.md`, "A program that signals its raw failures itself"), and a thrown object's text
  takes no string stream. Left, by function (B): `%signal-text` 179, the guard under which a report that
  fails is a text too; `FUNC_TILDE` 133, an error's text stored as a format control and undone by its
  report; `%condition-report-str` 132; `%java-uncaught-thrown-line` 97. The rest the program's own line
  takes: `FUNC_STRING_CONCAT` 376, `FUNC_PRINC_TO_STR` 316, `FUNC_SUBSEQ` 295,
  `FUNC_STR_CHAR_BYTE_OFFSET` 264, `FUNC_WRITE_STR_GC` 225, `FUNC_STR_CHAR_COUNT` 173.
- **What an unchecked operation of a library let through** (2027-01-01) is used as it is: a value read
  through a type argument is tested where a JDK casts it only in a program whose own source can put
  another value there (`.kb/java-frontend.md`, "A value read through a type argument"). In any other
  a value read as a `boolean` is a `NullPointerException` (a `ClassCastException` is +2 B in every
  module that unboxes one), an unboxing as `int` and a call of an interface's method trap on wasm (the
  tests forced on 12 examples are +1,222 B raw, +538 gzipped, together), a call of a lambda of another
  count is a `ClassCastException` once its arguments are evaluated. It waits for a library that lets
  one through. In a program that is tested, 7 of `raw/Reads.java`'s 161 contexts differ: one array of
  references is not told from another (six), `String.replace` takes an `Integer` (an intrinsic's
  parameter declared `Object`).
- **`Object.toString()` of a class overriding `hashCode()` alone** writes the identity hash on
  the four backends, a JDK's `hashCode()`'s (the artefacts' `raw/Digits.java`): the last arm of
  `%java-to-string`, `JavaLowering.toldCall`'s and `super.toString()`. An arm a class would be 1 to 4
  of them in the examples (`NumberFormat`, `DecimalFormatSymbols`, `SecretKeySpec`) and up to some 60 in
  hello-mvcfn-spring and rest-controller (2027-01-02, the lowered forms): ask `%hash`, which those hold, for
  the number instead, and measure both.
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
