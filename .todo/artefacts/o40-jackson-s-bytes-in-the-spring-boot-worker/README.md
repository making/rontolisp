# Jackson's bytes in the Spring Boot Worker: what the probes asked

Nothing here was read off a JDK's or GraalVM's sources. `probes/PoolNi.java` was run on JDK
25.0.5.1 (`javac` then `java PoolNi`, `outputs/jdk.out`) and as a native image of Oracle
GraalVM `native-image` 25.0.5.1 (`native-image --initialize-at-build-time='PoolNi$AtBuild,PoolNi$Kept'`,
`outputs/native-image.out`), 2026-12-16.

| Probe | Asks | Decided |
| --- | --- | --- |
| `PoolNi` | whether `intern()` of a string made of a literal's text answers the literal, by where the literal's code ran: a class initialized at build time that uses its literal only there, one that keeps its literal in a field, a method no run calls, a method `main` calls first | the image's start-up holds in `String.intern()`'s table only the strings something else holds (`.kb/startup-image.md`, "The table `String.intern()` answers from holds what something else holds") |
| `Refused` (`refused/Holder.java`; `outputs/refused.jdk.out`, JDK 25.0.5.1 alone, 2026-12-16) | the words reflection refuses a member of another package's class with, by its access: methods, fields and constructors of no access modifier (static, final, volatile among them), a private and a protected method | a member of no access modifier is refused "with package access", any other "with modifiers" and its modifiers (`AccessibleObject.checkAccess`) |

The two answer alike but for the literal only a build-time initialization used: a JDK
initializes the class where `main` first touches it, and pools the literal; the image never
runs that code, and a string made of the text interns to itself.

## The tools (2026-12-16)

Read off the module's own diagnostics, not off any JDK's or GraalVM's sources. The Worker is
compiled by the CLI of the pom's `worker` execution with `-Drontolisp.startup-image.fold.stats=true`,
`.fold.reached=reached.txt`, `.fold.edges=edges.txt` and `-Drontolisp.wasm.debug-func-sizes=true`
(its standard error, `build.err`), and once more with `--dump-ir` (`ir.lisp`).

| Script | Reads | Answers |
| --- | --- | --- |
| `tools/dominated.py EDGES BUILD.ERR NAME...` | the calls the fold found, the functions' sizes | what only NAME reaches, held unreached alone and all together: functions and bytes of code (the todo's bound of the four dispatchers) |
| `tools/exist.py IR REACHED` | the program the image hands on, the reached functions | the Java structures no instance of which the image holds or reached code makes (`IR.none.txt`, `F` where none of a structure including them either) |
| `tools/keepers.py IR REACHED` | the same, after `exist.py` | the names that still keep each of those: an accessor, a predicate, a maker, and in which function |
| `tools/owned.py IR` | the program dumped (`--dump-ir`) | the places whose line of `%class-members`' text is a library's class's (`IR.owned`), and each table's kind tests of them |
| `tools/arms.py IR OWNED FUNC...` | the same, and `owned.py`'s places | each table's top-level arms split by whether they test those places alone: the characters of each kind |
| `tools/kept_whole.py IR REACHED FUNCSIZES` | the program dumped, the reach, the build log's `[func-size]` lines | the functions the reach calls unreached that the module holds, their code bytes and whether a reached defun's form (code / quoted data), an unreached defun or no form at all names each (`IR.namers.txt`) |

`tools/sexp.py` reads the dumped program, a form at a time.
