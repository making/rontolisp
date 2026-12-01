# spring-di: its start-up on the JVM, its dispatch on an object's structure, what is left of its tables and of the compile

Difficulty: High

`examples/java/spring-di`, measured 2026-12-01 (`.kb/java-frontend.md`, "Spring Framework's
spring-context", "The tables over the class objects are segmented", "A class as a value",
"Static initialization"; `.kb/jvm-method-size-limits.md`, "A program past one class's pool is
split", its start-up bullet): Preview 1 7,580,966 B, the component 7,546,716, the JVM jar
3,834,039, `--native` 41,112,312 (8,260,412 / 8,226,331 / 3,933,622 / 44,605,096 before the day's
last three cuts: a table answering a literal of each class object a text, `getClass().getName()`
read off the class object, that object found by the tag of the object's structure). Start-up,
median of 5 runs to its line: the JVM jar 3.10 s (2.48 s before, by the split's layout: see 1),
Preview 1 0.26 s with wasmtime's cache and 1.83 s without (RSS 1.75 GB; 0.29 s, 1.93 s and
2.1 GB before), the component 0.26 / 1.82 s, `--native` 0.16 s (0.18), a JDK 0.55 s. The
compile (Preview 1) 66.7 s.

Goal unchanged: the outputs, the compile and the start-up as small as a rule stated against a
JDK's behaviour allows, every other program byte-identical where it uses none of a change, the
four backends and `--native` printing `Hello, Spring!`. Measure the start-up before and after
each change (JVM jar, Preview 1 and the component with and without wasmtime's cache).

Left, ranked by what the measurement says each can give:

1. **The JVM's start-up is the classes' size, through the JIT**: the same jar starts in 3.10 s
   with the default split, 1.72 s with parts of 12K pool entries (the jar +12 %), 1.40 s with
   the class held to 15K too; 1.10 s with C1 alone, 1.36 s interpreted, 17 s compiling five
   times sooner (`-XX:CompileThresholdScaling=0.2`): each compilation costs the main thread
   time outside Java code, and where the methods land moves it by chance (parts of 30K 2.69 s,
   40K 2.15 s). Find what a compilation pays per class (a lock, a walk of the class's methods or
   pool) before weighing the size: a fix there costs no byte.
2. **Dispatch on an object's structure**: each dispatcher is an arm a class, a test of the tags
   of the structures below it: the virtual calls' `%v` 313 KB of wasm in 749 functions, the
   interface tests (`%is`) 82 KB, `%string`/`%equals`/`%hash` 56 KB. The table `getClass()`
   reads (`%classes-by-tag`) answers a class by its object's tag: a dispatcher could read its
   answer by the class's place, on every backend; measure what a call costs.
3. **`%jdk-methods`** (152 KB, 1,383 arms, some 110 B an arm) and **`%class-members`** (105 KB
   of code and the JDK members' texts in data; stubbed -210 KB and -294 KB): measure what an
   arm is made of.
4. **`%class-constructor`** (36 KB: 499 arms making an object, 247 `unknown`, 86 of data) and
   **`%by-class1`** (30 KB: `getClassLoader()` by a name, an `equal` an arm of 1,200).
5. **The start function** (152 KB, 12,140 literals, 35,201 uses): 7,723 named once, 1,305
   twice; a table of the ones named once, read by a loop, some -46 KB (a use 6 B more, the
   global and its initialization 17 B less).
6. **The compile** (66.7 s; JFR of the main thread before the closures: the lowering 55 %,
   `CompileFrontend.expand` 17 %, the wasm backend 27 %): the walks of the classes nothing
   makes lazy, which keep their order (`JavaInitOrder.decide`), `classObjects` 13 %
   (`jdkNamedLines`, `classMemberFunctions`), the lowering's seven passes.
7. **Not by a static rule**: SpEL, ASM's reader and writer and CGLIB (some 1 MB of wasm, none
   of it run by a JDK for this program) are reached through values the program decides where
   it runs.

Partial progress is expected: rewrite this file with what is left and the numbers.
