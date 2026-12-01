# spring-di: its dispatch on an object's structure, what is left of its tables, of the compile and of the JVM's start-up

Difficulty: High

`examples/java/spring-di`, measured 2026-12-01 (`.kb/java-frontend.md`, "Spring Framework's
spring-context", "The tables over the class objects are segmented", "A class as a value",
"Static initialization", "The lowering's time"; `.kb/jvm-method-size-limits.md`, "A class's
String constants"): Preview 1 7,575,040 B, the component 7,538,495, the JVM jar 4,140,479 in 24
classes, `--native` 40,976,872. Start-up, median of 5 runs to its end: the JVM jar 0.98 s (3.24 s
before its classes held at most 2,000 String constants, 1.23 s before a resource's computed name
was a shared function's argument), Preview 1 0.25 s with wasmtime's cache and 1.83 s without, the
component 0.25 / 1.79 s, `--native` 0.17 s, a JDK 0.55 s. The compile (Preview 1) 64 s.

Goal unchanged: the outputs, the compile and the start-up as small as a rule stated against a
JDK's behaviour allows, every other program byte-identical where it uses none of a change, the
four backends and `--native` printing `Hello, Spring!`. Measure the start-up before and after
each change (JVM jar, Preview 1 and the component with and without wasmtime's cache).

Left, ranked by what the measurement says each can give:

1. **Dispatch on an object's structure**: each dispatcher is an arm a class, a test of the tags
   of the structures below it: the virtual calls' `%v` 313 KB of wasm in 749 functions, the
   interface tests (`%is`) 82 KB, `%string`/`%equals`/`%hash` 56 KB. The table `getClass()`
   reads (`%classes-by-tag`) answers a class by its object's tag: a dispatcher could read its
   answer by the class's place, on every backend; measure what a call costs.
2. **`%jdk-methods`** (152 KB, 1,383 arms, some 110 B an arm) and **`%class-members`** (105 KB
   of code and the JDK members' texts in data; stubbed -210 KB and -294 KB): measure what an
   arm is made of.
3. **The tables of class names**: `%class-constructor` (36 KB: 499 arms making an object, 247
   `unknown`, 86 of data) and the `%by-class` functions (68 KB: `getClassLoader()` 21,789 B, a
   resource by a computed name 22,926 B for its URL and as much for its stream; an `equal` a
   class, at most 128 to an arm): a class's answer read by its place in a text, as
   `%classes-by-tag` reads it, would leave one test of the text.
4. **The start function** (152 KB, 12,140 literals, 35,201 uses): 7,723 named once, 1,305
   twice; a table of the ones named once, read by a loop, some -46 KB (a use 6 B more, the
   global and its initialization 17 B less).
5. **The compile** (64 s; JFR of the main thread before the closures: the lowering 55 %,
   `CompileFrontend.expand` 17 %, the wasm backend 27 %): the walks of the classes nothing
   makes lazy, which keep their order (`JavaInitOrder.decide`), `classObjects` 13 %
   (`jdkNamedLines`, `classMemberFunctions`), the lowering's seven passes.
6. **The JVM jar's start-up left** (0.98 s; C1 alone 0.75 s, interpreted 0.99 s, without
   verification 0.77 s; ptrace samples of the program's thread, the item's `psample.py`):
   class loading and linking about a third (the verifier's own share 0.2 s, over methods whose
   handlers cover long ranges of many locals: `AbstractBeanFactory.doGetBean` 2,553
   instructions under 5 handlers, 33 locals), the String walk of classes of at most 2,000
   strings 8.6 %, inflating the jar's classes 5 %. A lower String limit was weighed before the
   verifier's share fell (1,000: no faster, +13 % bytes): weigh it again.
7. **Not by a static rule**: SpEL, ASM's reader and writer and CGLIB (some 1 MB of wasm, none
   of it run by a JDK for this program) are reached through values the program decides where
   it runs.

Partial progress is expected: rewrite this file with what is left and the numbers.
