# spring-di: what is left of its tables, of its start function, of the compile and of the JVM's start-up

Difficulty: High

`examples/java/spring-di`, measured 2026-12-01 (`.kb/java-frontend.md`, "Spring Framework's
spring-context", "The tables over the class objects are segmented", "A class's test and a
dispatch over many classes are one search", "A class as a value", "Static initialization",
"The lowering's time"; `.kb/jvm-method-size-limits.md`, "A class's String constants";
`.kb/jvm-self-tail-calls.md`, "The copies are bounded"): Preview 1 7,294,582 B, the
component 7,248,202, the JVM jar 4,092,122 in 24 classes, `--native` 39,208,688. Start-up,
median to its end: the JVM jar 0.81 s (0.98 s before a class's test and a dispatch over many
classes were one search), Preview 1 0.25 s with wasmtime's cache and 1.80 s without, the
component 0.25 / 1.80 s, `--native` 0.16 s, a JDK 0.55 s. The compile (Preview 1) 66 s.

Goal unchanged: the outputs, the compile and the start-up as small as a rule stated against a
JDK's behaviour allows, every other program byte-identical where it uses none of a change, the
four backends and `--native` printing `Hello, Spring!`. Measure the start-up before and after
each change (JVM jar, Preview 1 and the component with and without wasmtime's cache,
`--native`). `--native` needs `rontolisp-native/build.sh` run in the worktree first.

Left, ranked by what the measurement says each can give:

1. **`%jdk-methods`** (150 KB, 1,383 arms, some 110 B an arm) and **`%class-members`** (136 KB
   of code and the JDK members' texts in data; stubbed -210 KB and -294 KB): measure what an
   arm is made of.
2. **The tables of class names**: `%class-constructor` (36 KB: 499 arms making an object, 247
   `unknown`, 86 of data) and the `%by-class` functions (68 KB: `getClassLoader()` 21,789 B, a
   resource by a computed name 22,926 B for its URL and as much for its stream; an `equal` a
   class, at most 128 to an arm): a class's answer read by its place in a text, as
   `%classes-by-tag` reads it, would leave one test of the text. `%class-of` (18 KB in 27
   functions, an arm a class) could answer from `%obj-which`'s clause, the class object by
   its place.
3. **The start function** (152 KB, 12,140 literals, 35,201 uses): 7,723 named once, 1,305
   twice; a table of the ones named once, read by a loop, some -46 KB (a use 6 B more, the
   global and its initialization 17 B less).
4. **The JVM jar's start-up left** (0.81 s; JFR's samples of Java code, 1 ms: 124 a run, 274
   before the searches): the regex engine's Unicode tables decoded where the program runs
   (`%regex-uni-numbers`, `-decode`, `-run-value`) 8.6 %, `Arrays.copyOf` 6.8 %,
   `%java-string-hash` 2.6 %; before the searches, C1 alone 0.75 s, interpreted 0.99 s,
   without verification 0.77 s, class loading and linking about a third (the verifier over
   methods whose handlers cover long ranges of many locals: `AbstractBeanFactory.doGetBean`
   2,553 instructions under 5 handlers, 33 locals), the String walk of classes of at most
   2,000 strings 8.6 %, inflating the jar's classes 5 %. A lower String limit was weighed
   before the verifier's share fell (1,000: no faster, +13 % bytes): weigh it again.
5. **The compile** (66 s; JFR of the main thread before the closures: the lowering 55 %,
   `CompileFrontend.expand` 17 %, the wasm backend 27 %): the walks of the classes nothing
   makes lazy, which keep their order (`JavaInitOrder.decide`), `classObjects` 13 %
   (`jdkNamedLines`, `classMemberFunctions`), the lowering's seven passes.
6. **Wasm's own run** (wasmtime's guest profile, 100 us: some 30 ms of the 0.25 s, the rest
   loading the module, which its size decides): UTF-8 character indexing
   (`FUNC_STR_CHAR_BYTE_OFFSET`, `FUNC_STR_CHAR_COUNT`, `FUNC_STR_BUILD`) 38 % of the guest's
   samples, `%hash%2` 6 % before the searches.
7. **Not by a static rule**: SpEL, ASM's reader and writer and CGLIB (some 1 MB of wasm, none
   of it run by a JDK for this program) are reached through values the program decides where
   it runs.

Partial progress is expected: rewrite this file with what is left and the numbers.
