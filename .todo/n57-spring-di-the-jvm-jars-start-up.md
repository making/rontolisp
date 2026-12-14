# spring-di: the JVM jar's start-up

Difficulty: Medium

`examples/java/spring-di`'s JVM jar starts in about 0.59-0.60 s, javac's classes of the same
program 0.54-0.56 s (2026-12-09, 64 cores, load 4-5). Without verification the jar is the
sooner (0.478 against 0.511 s): the gap is class verification, which follows the instructions
verified (1,324,099) and the frames (95,271). Made, measured and left: the table and bullets
of `.kb/jvm-method-size-limits.md`, "The start-up's idioms". What verification weighs is
branches, frames and type checks: 15,436 frames fewer took 5 ms, 44,624 straight-line
instructions fewer nothing (the two-string `%string-concat` call, not made). So the
instruction levers left are under the noise, by that measure (2026-12-09):

- **A predicate answering an int in a test**: 2,148 sites make a t/nil and test it at once
  (`_equal` 1,082, an `iand` 844), 2 frames and 4 instructions each: some 4,300 frames, about
  1.5 ms by the rate above.
- **A `let` chain's store and reload of one value** (`astore; aload; astore; aload`, 6,592
  sites) and **a two-cell `Object[]` filled inline** (4,587): straight-line, as the concat.

What may still pay:

- **The walk in classes of code**: `ConstantPool::resolve_string_constants_impl` 58 of 1,678
  ptrace samples of the program's thread (3.5 %, three runs, 2026-12-09).
- **`%java-string-hash`**, **`LogFactory.getLog`**, **25,373 `Long.valueOf`**: as
  `.kb/jvm-method-size-limits.md` and `.kb/characters-code-points.md` describe; not measured
  since 2026-12-05.

Measure in turn with the build before each change, the JVM jar at least 25 runs, the load
recorded; verification by HotSpot's counter. The probes: the runs in turn (`inturn.py`), a
class file's bytes by part (`cfsize.py`), a jar's frames and code bytes (`frames.py`), its
instructions (`Insns.java`) and the counter's medians (`perfc.sh`) in
`.todo/artefacts/n57-spring-di-the-jvm-jars-start-up/probes/`; ptrace samples of the program's
thread in `.todo/artefacts/n50-spring-di-what-the-wasm-and-the-compile-are-made-of/probes/`.
The jar, after `mvn prepare-package` in `examples/java/spring-di` wrote the metadata of its
`RuntimeHintsRegistrar`: `java -jar target/rontolisp-*-exec.jar examples/java/spring-di/src/main/java/com/example/spring/Application.java --java-source-path examples/java/spring-di/target/spring-aot/main/resources --java-source-dep org.springframework:spring-context:7.1.0 -o App.jar`.
