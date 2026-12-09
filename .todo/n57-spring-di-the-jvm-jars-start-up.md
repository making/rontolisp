# spring-di: the JVM jar's start-up

Difficulty: Medium

`examples/java/spring-di`'s JVM jar starts in about 0.59-0.60 s, javac's classes of the same
program 0.54-0.56 s (2026-12-09, 64 cores, load 4-5). Without verification the jar is the
sooner (0.478 against 0.511 s): the gap is class verification, which follows the instructions
verified (1,324,094) and the frames (95,269). Made, measured and left: the table and bullets
of `.kb/jvm-method-size-limits.md`, "The start-up's idioms". What is left, each lever a
percent or two:

- **A two-string `%string-concat`** (3,434 sites, some 12 instructions inline each): the
  quote cuts and the concatenation a shared call over the two normalized operands.
- **A `let` chain's store and reload of one value** (`astore; aload; astore; aload`, 6,592
  sites): a single-use local sunk where it is stored.
- **A two-cell `Object[]` filled inline** (4,587 sites): a shared constructor call.
- **A predicate answering an int in a test** (`equal`, character compares): take the int to
  the branch.
- **The walk in classes of code**, **`%java-string-hash`**, **`LogFactory.getLog`**,
  **25,373 `Long.valueOf`**: as `.kb/jvm-method-size-limits.md` and
  `.kb/characters-code-points.md` describe; none measured again.

Measure in turn with the build before each change, the JVM jar at least 25 runs, the load
recorded; verification by HotSpot's counter. The probes: the runs in turn (`inturn.py`), a
class file's bytes by part (`cfsize.py`), a jar's frames and code bytes (`frames.py`), its
instructions (`Insns.java`) and the counter's medians (`perfc.sh`) in
`.todo/artefacts/n57-spring-di-the-jvm-jars-start-up/probes/`; ptrace samples of the program's
thread in `.todo/artefacts/n50-spring-di-what-the-wasm-and-the-compile-are-made-of/probes/`.
The jar: `java -jar target/rontolisp-*-exec.jar examples/java/spring-di/src/main/java/com/example/spring/Application.java --java-source-path examples/java/spring-di/src/main/resources --java-source-dep org.springframework:spring-context:7.1.0 -o App.jar`.
