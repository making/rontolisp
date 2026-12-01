# spring-di: what is left of its tables over the class objects, and of the compile

Difficulty: High

`examples/java/spring-di`, measured 2026-12-01 (`.kb/java-frontend.md`, "Spring Framework's
spring-context" and "The tables over the class objects are segmented", hold every number this
file names): Preview 1 9,268,353 B, the component 9,233,723, the JVM jar 4,054,112, `--native`
53,520,632 (12,114,043 / 12,133,023 / 4,103,871 / some 82.5 MB before getMethods' lists became
one text and the tables asked a class object's kind); the compile 91 s on 64 cores (101 s).
Of the 6.76 MB of functions, the tables over the class objects are 1.67 MB, Spring and what
it depends on 2.4 MB (1.56 MB of it methods no JDK run of the program calls), the JDK's
library 1.05 MB.

Goal unchanged: the outputs and the compile as small as a rule stated against a JDK's
behaviour allows, every other program byte-identical where it uses none of a change, the
four backends and `--native` printing `Hello, Spring!`.

Left, ranked by what the measurement says each can give:

1. **`%class-generic`'s arms of the JDK's classes** (202 of its 211; 669 KB of IR, 418 KB of
   wasm): the JVMS signature texts `jdk-members.txt` already holds, read where the program
   runs (JVMS 4.7.9.1) instead of forms, the classes they name made where the program is
   compiled as now and named by their place. -455 KB at most (the table stubbed).
2. **The tables of one answer a class object as data** (`%array-of` 155 KB, `%class-modifiers`
   41 KB, `%class-annotated` 39 KB, `%declared-methods` 36 KB, `%class-enclosing` 13 KB ..):
   an arm is an i31 compare now, some 20 B; the answers by the place the kind holds (one
   text or vector a table) instead of arms, and `%array-of`'s records (quoted lists of the
   supertypes' array names) shared or made where the program runs. Mind the JVM's 64 KB of
   a method; measure each Java example.
3. **`%jdk-methods`** (360 KB) and the JDK's constructors of `%class-members` (134 KB at most):
   measure what an arm costs first.
4. **The compile**: the lowering's seven passes (29 % of it, each lowering everything
   again); one thread does all of it, where the backend's passes over each function
   (`WasmRefTypeFolder` 7 %, the peepholes, the inliner) could run on several;
   `expandTopLevelDefinitions` 8 % and the whole-program walks of 0.1-2 % each
   (`injectMvSpillGlobal`'s `mentionsPrinterVariable` walks the program a printer
   variable, 1.7 %).
5. **Not by a static rule**: SpEL, ASM's reader and writer and CGLIB (1 MB of wasm, none of
   it run by a JDK for this program) are reached through values the program decides where
   it runs.

Partial progress is expected: rewrite this file with what is left and the numbers.
