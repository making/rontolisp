# spring-di: the JVM jar's start-up

Difficulty: Medium

`examples/java/spring-di`'s JVM jar starts in 0.72 s, a JDK 0.55 s, the jar with an AOT cache
0.31 s (2026-12-03, median of 25 in turn, a host loaded 6-25). Where the start-up goes, the
layout by what runs (-0.18 s, out of a compiler's reach), short method names (not made):
`.kb/jvm-method-size-limits.md`; the AOT cache: `.kb/jvm-aot-cache.md`. Made: the JVM's list
walks without a branch a parameter (`.kb/lambda-lists.md`). Verification is 26 % of the
start-up and grows with the loaded code and its stack-map frames (207,008 frames, 4.17 MB of
code, nearly all loaded), so what is left is bytes and frames, each lever a few percent:

- **Idioms in the code**: 13,000 `%JAVA-NPE` null tests inline (a branch and a frame each);
  some 2,000 `_hcDepthTl` increments and decrements (32 B and two frames each, a call would
  be 3 B); 27,600 `putstatic _g$$pctMV-SPILL`; 28,000 `Long.valueOf`. Census:
  `javap -p -c` over the jar's classes, counting the members invoked.
- **The walk in classes of code**: `ConstantPool::resolve_string_constants_impl` 64 of 2,145
  ptrace samples of the program's thread (3 %): the Java library's hot run-time functions
  (`%JAVA-STRING-HASH`, `%JAVA-MONITOR-*`) in classes of some 2,000 strings. A second
  predicate placing the spliced libraries' defuns with the run-time helpers; weigh its bytes.
- **`%java-string-hash`**: 8 % of JFR's samples; 20,000 hashes of 50 characters take 70 ms in
  the jar (a JDK under 1 ms). A declared range on its locals changes nothing: the cost is the
  character read.
- **JFR (1 ms, 5 runs, 558 samples)**: `LogFactory.getLog` 17 % (`Jdk14Logger` making each
  logger, `LogManager.addLogger`); `%JAVA-CLASSES-BY-TAG` 6 %.

Measure in turn with the build before each change, the JVM jar at least 25 runs, the load
recorded. The probes (ptrace samples of the program's thread, JFR's samples by dispatch) are in
`.todo/artefacts/n50-spring-di-what-the-wasm-and-the-compile-are-made-of/probes/`; the
methods moved or renamed in a built jar (`Remap.java`), the runs in turn (`inturn.py`) and a
class file's bytes by part (`cfsize.py`) in `.todo/artefacts/n57-spring-di-the-jvm-jars-start-up/probes/`.
