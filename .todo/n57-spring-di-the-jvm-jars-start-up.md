# spring-di: the JVM jar's start-up

Difficulty: Medium

`examples/java/spring-di`'s JVM jar starts in about 0.65 s, a JDK 0.55 s, the jar with an AOT
cache 0.31 s (`.kb/jvm-aot-cache.md`). Where the start-up goes, the layout by what runs (out of
a compiler's reach), short method names (not made): `.kb/jvm-method-size-limits.md`. Made: a
test compiled as a branch, the handler depth by a call, a `setq` for effect, a goto to a return
(-20 ms, class verification 144-155 -> 127-134 ms; the table in
`.kb/jvm-method-size-limits.md`, "The start-up's idioms"). Verification follows the
instructions verified (1,886,790), not the frames; what is left, each lever a few percent:

- **A structure slot read's instance check** (11,342 inline sites, some 25 instructions each,
  about 15 % of the instructions): a shared check call instead is fewer instructions to verify
  and a call per read in the interpreter; weigh both in turn.
- **A predicate answering an int in a test** (`equal` 984, character compares 922, some 2,700
  sites in all, two frames and 8 bytes each): take the int to the branch.
- **The walk in classes of code**: `ConstantPool::resolve_string_constants_impl` 64 of 2,145
  ptrace samples of the program's thread (3 %): the Java library's hot run-time functions
  (`%JAVA-STRING-HASH`, `%JAVA-MONITOR-*`) in classes of some 2,000 strings. A second predicate
  placing the spliced libraries' defuns with the run-time helpers; weigh its bytes.
- **`%java-string-hash`**: 8 % of JFR's samples; 20,000 hashes of 50 characters take 70 ms in
  the jar (a JDK under 1 ms). A declared range on its locals changes nothing: the cost is the
  character read.
- **`LogFactory.getLog`** (JFR 1 ms, 5 runs, 522 samples: 78, 15 %): spread over the string
  hash (`%JAVA-HASH-CODE`), the reachability metadata's `ResourceTable.search` and
  `LogManager.addLogger`'s maps and monitors.
- **25,023 `Long.valueOf`**, 8,501 closure environments' `Integer.valueOf` of a function id.

Measure in turn with the build before each change, the JVM jar at least 25 runs, the load
recorded; verification by HotSpot's counter (`.kb/jvm-method-size-limits.md`). The probes
(ptrace samples of the program's thread, JFR's samples by dispatch) are in
`.todo/artefacts/n50-spring-di-what-the-wasm-and-the-compile-are-made-of/probes/`; the methods
moved or renamed in a built jar (`Remap.java`), the runs in turn (`inturn.py`), a class file's
bytes by part (`cfsize.py`), a jar's frames and code bytes (`frames.py`) and the counter's
medians (`perfc.sh`) in `.todo/artefacts/n57-spring-di-the-jvm-jars-start-up/probes/`.
