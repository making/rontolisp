# spring-di: what is left of its tables over the class objects, and of the compile

Difficulty: High

`examples/java/spring-di`, measured 2026-12-01 (`.kb/java-frontend.md`, "Spring Framework's
spring-context", "The tables over the class objects are segmented" and "Generic types,
records and the annotations of members" hold every number this file names): Preview 1
8,890,233 B, the component 8,856,250, the JVM jar 4,018,839, `--native` 50,046,128
(9,268,353 / 9,233,723 / 4,054,257 / 53,520,632 before the JDK's generic signatures became a
text); the compile 72-76 s against 86-90 s before, the two run in turn on 64 cores at a load
of 6. Of the 6.36 MB of functions, the
tables over the class objects (`%class-*`, `%array-*`, `%jdk-*`, `%declared-methods`,
`%by-class*`) are 1.09 MB, Spring and what it depends on 2.4 MB (1.56 MB of it methods no JDK
run of the program calls), the JDK's library 1.05 MB.

Goal unchanged: the outputs and the compile as small as a rule stated against a JDK's
behaviour allows, every other program byte-identical where it uses none of a change, the
four backends and `--native` printing `Hello, Spring!`.

Left, ranked by what the measurement says each can give:

1. **The tables of one answer a class object as data** (`%array-of` 157 KB in 10 functions,
   `%class-modifiers` 43 KB, `%class-annotated` 41 KB, `%declared-methods` 38 KB,
   `%class-constructor` 36 KB, `%by-class1` 30 KB, `%class-enclosing` 13 KB ..): an arm is an
   i31 compare now, some 20 B; the answers by the place the kind holds (one text or vector a
   table) instead of arms, and `%array-of`'s records (quoted lists of the supertypes' array
   names) shared or made where the program runs. Mind the JVM's 64 KB of a method; measure
   each Java example. Beside them the dispatchers on an object's structure, an arm a class:
   `%simple-name` 65 KB, `%class-name` 64 KB, `%string` 23 KB, `%equals` 17 KB, `%hash` 16 KB.
2. **`%jdk-methods`** (360 KB) and `%class-members` (181 KB, the JDK's constructors 134 KB at
   most): measure what an arm costs first.
3. **The compile**: the lowering's seven passes (29 % of it, each lowering everything
   again); one thread does all of it, where the backend's passes over each function
   (`WasmRefTypeFolder` 7 %, the peepholes, the inliner) could run on several;
   `expandTopLevelDefinitions` 8 % and the whole-program walks of 0.1-2 % each
   (`injectMvSpillGlobal`'s `mentionsPrinterVariable` walks the program a printer
   variable, 1.7 %).
4. **Not by a static rule**: SpEL, ASM's reader and writer and CGLIB (1 MB of wasm, none of
   it run by a JDK for this program) are reached through values the program decides where
   it runs.

Partial progress is expected: rewrite this file with what is left and the numbers.
