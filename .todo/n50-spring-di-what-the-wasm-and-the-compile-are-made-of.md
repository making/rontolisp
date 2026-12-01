# spring-di: what is left of its tables, of its class objects, of the compile and of the start-ups

Difficulty: High

`examples/java/spring-di`, measured 2026-12-01 (`.kb/java-frontend.md`, "Spring Framework's
spring-context", "Resources", "The library", "A class as a value";
`.kb/wasm-function-body-size.md`, "Keeping the dispatch ladder bounded"): Preview 1
6,978,027 B, the component 6,932,476, the JVM jar 3,947,065, `--native` 38,050,576
(7,294,582, 7,248,202, 4,092,122 and 39,208,688 before a reflective call's arguments were
read by one function, a jar's `.kt` was no resource, and past 256 classes a class object
told its loader and a computed resource). Start-up, median of 9 to its end: the JVM jar
0.71 s (0.77 before, a JDK 0.55), Preview 1 0.24 s with wasmtime's cache and 1.72 s without,
the component 0.24 / 1.75 s, `--native` 0.15 s. The compile (Preview 1) 65 s.

Goal unchanged: the outputs, the compile and the start-up as small as a rule stated against a
JDK's behaviour allows, every other program byte-identical where it uses none of a change, the
four backends and `--native` printing `Hello, Spring!`. Measure the start-up before and after
each change (JVM jar, Preview 1 and the component with and without wasmtime's cache,
`--native`). `--native` needs `rontolisp-native/build.sh` run in the worktree first.

**Trap first** (`.todo/n52`): the arity-1 dispatch ladder is paged at 138 KB only because it
is past the 128 KiB gate. A change removing many arity-1 lambdas (the class objects' tests,
the JDK constructors' makers) can make it flat, which Cranelift compiles on one core: the
class objects' tests as one table made the no-cache start-up 1.73 -> 2.80 s for -2.6 KB of
wasm (the JVM jar -52 KB). Settle that item, or keep a cut's arity-1 lambdas, before cutting
them.

Left, ranked by what the measurement says each can give (KB of Preview 1's code):

1. **The class objects** (2,072 `Class.new` in the top level, 167 KB with what else it holds,
   their names 2 literals each; their tests 54 KB of lambdas and as many cases of the
   arity-1 ladder): made from a text by place, each class's name read once.
2. **`%class-members`'s 303 JDK classes** (stubbed -264 KB: their code 88 KB, their members'
   texts 130 KB of data, their 462 constructors 40 KB): the arm of a class a line of one
   text, as `%jdk-named-methods` is; a constructor's maker a number of `%jdk-methods`.
3. **The start function** (110 KB: some 9,600 literals built before `main`, 22 % of wasm's
   own run): a table of the ones named once read by a loop (of 10,662 before, 6,301 named
   once, 1,281 twice).
4. **The annotation tables** (`%class-annotations` 66 KB, `%class-annotated` 29,
   `%class-annotation` 17): the JDK members' `@IntrinsicCandidate`, `@Deprecated`,
   `@CallerSensitive` as a call each.
5. **`%jdk-methods`** (58 KB, 1,383 arms of some 42 B): the chain of tests (11 B an arm; a
   dense `case` read by a `br_table`), a boolean's `(if x t :false)`, an unboxing.
6. **`%class-constructor`** (36 KB, a `Constructor.found` and a maker an arm) and the
   `%class-of` functions (18 KB: `Annotation`'s 6.9 KB, `Enum`'s 2.9, `SpelNodeImpl`'s 1.9
   test every class; by the structure's tag past 64 classes, as `Object`'s is).
7. **The JVM jar's start-up** (0.71 s; JFR, 1 ms, 110 samples of the main thread a run):
   `Jdk14Logger.getLogger` 5.3 %, class loading (`Arrays.copyOf` 4.5 %), Commons Logging's
   configuration file looked up by a walk of the resource table (3.4 %), `Long.valueOf`
   2.5 %.
8. **The compile** (65 s, JFR of the main thread: the lowering 35 % -- `lowerReached` 18,
   `classObjects` 11 --, `CompileFrontend.expand` 18 %, the wasm backend 41 % --
   `shakeCore` 13, `WasmRefTypeFolder` 7 --; `JdkArms.number` walks every arm per number,
   1.1 %).
9. **Wasm's own run** (guest profile, 100 us: 24 ms of the 0.25 s): UTF-8 character
   indexing (`FUNC_STR_BUILD` 13 %, `FUNC_STR_CHAR_COUNT` 13, `FUNC_STR_CHAR_BYTE_OFFSET` 13,
   `FUNC_STR_CHAR_AT` 5), the literals 22 %. Without the cache the start-up is Cranelift's,
   in parallel, so its largest functions (`.todo/n52`).
10. **Not by a static rule**: SpEL, ASM's reader and writer and CGLIB (some 1 MB of wasm,
    none of it run by a JDK for this program), and the resources a computed name carries
    (Spring's XSDs 140 KB, a DTD 23 KB, a `pom.xml` 32 KB) are reached through values the
    program decides where it runs.

Partial progress is expected: rewrite this file with what is left and the numbers.
