# spring-di: what is left of its tables, of its class objects, of the compile and of the start-ups

Difficulty: High

`examples/java/spring-di`, measured 2026-12-02 (`.kb/java-frontend.md`, "Spring Framework's
spring-context", "The tables over the class objects are segmented", "A class as a value";
`.kb/wasm-function-body-size.md`, "Keeping the dispatch ladder bounded"): Preview 1
6,897,783 B, the component 6,852,132, the JVM jar 3,917,157, `--native` 37,487,504
(6,978,027, 6,932,476, 3,947,065 and 38,050,576 before `%class-members`' arms of the JDK's
classes were lines of a text, a table's arms of one body one arm and the `getClass()` of a
class of many classes under it read by the tag table). Start-up, median of 9
to 15 to its end: the JVM jar 0.69-0.72 s (a JDK 0.55), Preview 1 0.24 s with wasmtime's
cache and 1.57 s without, the component 0.24 / 1.53 s, `--native` 0.14 s. The compile
(Preview 1) 62 s.

Goal unchanged: the outputs, the compile and the start-up as small as a rule stated against a
JDK's behaviour allows, every other program byte-identical where it uses none of a change, the
four backends and `--native` printing `Hello, Spring!`. Measure the start-up before and after
each change (JVM jar, Preview 1 and the component with and without wasmtime's cache,
`--native`), in turn with the same build of the change before, the JVM jar's at least 9 runs:
its start-up moves 30-50 ms where a change makes run-time helpers hot (`.kb/java-frontend.md`,
"The class objects made from a text before `main`"). `--native` needs
`rontolisp-native/build.sh` run in the worktree first.

**Traps first.** (a) `.todo/n52`: the arity-1 dispatch ladder is paged at 138 KB only because
it is past the 128 KiB gate; removing many arity-1 lambdas (the class objects' tests, the JDK
constructors' makers) can make it flat, which Cranelift compiles on one core (the class
objects' tests as one table: no-cache start-up 1.73 -> 2.80 s). (b) A loop a JVM runs at
start-up over thousands of entries runs interpreted, every array and string access a run-time
helper, and makes those helpers hot: the class objects made from a text cost the JVM jar
+40-50 ms (`.kb/java-frontend.md`, same passage).

Left, ranked by what the measurement says each can give (KB of Preview 1's code):

1. **The class objects** (2,072 `Class.new` in the top level, 167 KB, their simple and
   canonical names 67 KB of data; their tests 54 KB of lambdas). Made from texts before
   `main` it was Preview 1 -147 KB, `--native` -676 KB, the JVM jar -88 KB, the wasm
   start-ups 6-41 ms sooner, and the JVM jar's +40-50 ms: measured and not made (the patch is
   `item1-class-objects-text.patch` of this item's artefacts, applying to the tree it was
   measured on). The way left: an object made where first asked -- `(%class-object place)`
   read wherever a variable was (978 of the 2,072 are named by code), `%classes-by-tag` built
   of the names, `%jdk-types` when a member of the JDK is reflected, made once under a lock
   (threads of the JVM and the interpreter) -- so a JVM makes only what the program reaches.
   Count first how many objects a run of spring-di reaches.
2. **`%class-members`' constructors of the JDK** (180 arms of `%class-members%placed%rest`;
   stubbed with what only they reach, Preview 1 -36,397 B, but the makers reach the
   library's constructors, which `newInstance` needs): the descriptions on the class's line
   (some 40 B of wasm a constructor, a `Constructor.found` and its types' vector), the
   makers by the kind where any is held; a maker a number of `%jdk-methods` meets trap (a).
3. **The arms of short bodies alike** (`(vector)`, `(cond)`, a call of one argument: under
   the 24 characters `JavaLowering.merged` takes, where an `or`'s test costs what the body
   saves): the place mapped to a body by a text (`%java-text-placed`), each body once, as
   `textual` does for literals, where the text's bytes are fewer than the tests'.
4. **The start function** (104 KB: some 9,300 literals built before `main`, 11 B each, and a
   global each): no loop sets a global by its index, so a table read by `_lit_init` leaves
   each literal a call and a `global.set` (some 5 B), and a table's entry keeps the bytes
   of a literal the shake would take whole (`.kb/wasm-gc-strings.md`, "A literal is one
   object"): some 25-35 KB, gated by the count of literals, made after the shake.
5. **The annotation tables** (`%class-annotations` 61 KB, `%class-annotated` 29,
   `%class-annotation` 17): the JDK members' marker annotations are only some 240 entries
   (`@IntrinsicCandidate` 72, `@FunctionalInterface` 39+39): their calls as one function
   each give little.
6. **`%jdk-methods`** (58 KB, 1,383 arms of some 42 B): the chain of tests (11 B an arm; a
   dense `case` read by a `br_table`, which the wasm backend does not emit for `case` yet,
   `.todo/n53`), a boolean's `(if x t :false)`, an unboxing.
7. **`%class-constructor`** (33 KB, a `Constructor.found` and a maker an arm) and the
   `%class-of` functions of fewer than 64 classes (8 KB: `SpelNodeImpl`'s 1.9 KB,
   `BeansException`'s 1.1, `Converter`'s 0.9 test each class).
8. **The JVM jar's start-up** (0.69 s): ptrace samples of the program's thread put 9.5 % of
   them, some 60 ms a run, in C2's compile requests walking the String constants of the
   requesting method's class (`.kb/jvm-method-size-limits.md`, "Weighed again": 1,000
   strings a class 0.698 against 0.729 s, +178 KB); JFR: `Jdk14Logger.getLogger` 5.3 %,
   class loading, Commons Logging's configuration file looked up by a walk of the resource
   table, `Long.valueOf`.
9. **The compile** (62-65 s, JFR of the main thread: the lowering 33 % -- `lowerReached`
   17, `classObjects` 11 --, `CompileFrontend.expand` 19 % -- `referencedBySurfaceForm` 8,
   `LibraryDefunPruner.prune` 8 --, the wasm backend 41 % -- `shakeCore` 12,
   `WasmRefTypeFolder` 6 --; no method above 3 % of its own).
10. **Wasm's own run** (guest profile, 100 us: 23 ms of the 0.23 s): UTF-8 character
    indexing (`FUNC_STR_BUILD` 16 %, `FUNC_STR_CHAR_BYTE_OFFSET` 14, `FUNC_STR_CHAR_COUNT` 13),
    the literals. Without the cache the start-up is Cranelift's, in parallel, so its largest
    functions (`.todo/n52`).
11. **Not by a static rule**: SpEL, ASM's reader and writer and CGLIB (some 1 MB of wasm,
    none of it run by a JDK for this program), and the resources a computed name carries
    (Spring's XSDs 140 KB, a DTD 23 KB, a `pom.xml` 32 KB) are reached through values the
    program decides where it runs.

Partial progress is expected: rewrite this file with what is left and the numbers.
