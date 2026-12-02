# spring-di: the JVM jar's start-up

Difficulty: Medium

`examples/java/spring-di`'s JVM jar starts in 0.71-0.75 s, a JDK 0.55 s (2026-12-02, median of
11-15 in turn, a host loaded 3-6). Measured levers, none made:

- **C2's compile requests walk the String constants of the requesting method's class**
  (`.kb/jvm-method-size-limits.md`, "A class's String constants"): 1,000 strings a class
  -31 ms, +178 KB; every method of no String constant in a class of its own -45 ms, +118 KB.
  A jar's bytes for its start-up: decide the trade, or place the hot run-time helpers apart.
- **JFR** (1 ms): `Jdk14Logger.getLogger` 5.3 %, class loading, Commons Logging's
  configuration file looked up by a walk of the resource table, `Long.valueOf`.
- **The class objects made where first asked** (wasm's since 2026-12-02,
  `.kb/java-frontend.md`, "A class as a value") cost a JVM +20-30 ms: a record is read
  interpreted, some 15 us an object against 0.3 for a form making one. On the JVM a
  character read `(char-code (char s i))` boxes the character in an `int[1]` and reads it
  back (`_charRef`, `newarray`, `_ckChr`, `Long.valueOf`): a read of a code that skips the
  box would make every text the run time reads cheaper, the records' among them.

Measure in turn with the build before each change, the JVM jar at least 15 runs (its
start-up moves 30-50 ms where a change makes run-time helpers hot). The probes of the walk
(ptrace samples of a child JVM's thread, the compile requests against a class's String
constants, JFR's samples by dispatch) are in
`.todo/artefacts/n50-spring-di-what-the-wasm-and-the-compile-are-made-of/probes/`.
