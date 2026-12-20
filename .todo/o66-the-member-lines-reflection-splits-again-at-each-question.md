# The member lines reflection splits again at each question

Difficulty: Medium

A Spring Boot component spends three quarters of its start on reading the same text again.
Measured 2026-12-21 on 141c3dbb7 (`examples/java/spring-boot-webmvc` as a component of one
thread under wasmtime 51.0.0, guest profile, 1,793 samples): 74.5% of the start is under
`EventListenerMethodProcessor` -> `ClassUtils.getMostSpecificMethod` -> `Class.getMethod` ->
`publicTyped` -> `publicListed`, 45.7% of it in `%java-split-text` itself.

`Class.publicListed()` (`src/main/resources/am/ik/rontolisp/java/library/java/lang/Class.java`) asks `members0(this, 3)` at every
call, which splits the class's line of the lowering's member tables (`Method.linedAll`,
`jdkAll`: `text.split(";")`, then `split(" ")` of each entry) and makes every `Method` anew; a
name that is not there asks the classes above too. Nothing is kept between two questions. The
code is the same at every level and target: the first request of an instance takes 12.6-13.0 s at
the default level, 14.4-14.8 at `size`, 5.7-5.8 at `closed`, where the same application took 4.5-5.1 s
(default) on 2026-12-14. With the start-up run where it is compiled (`startupImage`) the module
does not pay it, but the compile does (the interpreter's run of it, 38-50 s of Boot's compile).

Plan; measure first:

1. The questions a start asks (`members0`, by class and kind) and how many are the same one
   again; the time left when each is asked once.
2. Keep what a class's line was read into: the listed methods on the class object (a JDK keeps
   them too, and `getMethods()` hands out copies), or the split entries. Which one is smaller in
   the module, and what either adds to the heap of a start-up's image (`.kb/startup-image.md`: a
   constant reader's calls are evaluated by the fold, `StartupFold.constantCall`).
3. A question by name need not make the `Method`s of other names: the entry is found by its
   first word.

Keep: the answers of the reflection cases of java-spec and of the Spring programs of
`FetchSpecE2eTest#javaHttpServer` (`-Drontolisp.fetch-spec.profiles=spring`), no wasm module
larger (Java examples, size report, Workers), a program asking no such question byte-identical.
