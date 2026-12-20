# What a Spring Boot component's start does after its reflection is kept

Difficulty: Medium

Measured 2026-12-21 (`examples/java/spring-boot-webmvc`, a component of one thread, wasmtime
51.0.0, guest profile of the first request): with the methods a class object lists kept
(`Class.publicListed`, `Class.declaredListed`), the first request takes 2.2-2.3 s at `closed`
(5.8-6.2 before) and 7.5-9.4 s at the default level (14.3). What is left at `closed`:

- `ConcurrentHashMap.spread` -> `%java-string-hash`, 22%: a string's hash is computed again at
  each `hashCode()` (a JDK keeps it in the string), and Spring's maps ask it of every key.
- `%class-annotations%placed%2` under `Executable.getDeclaredAnnotations`, 20%: a method's
  annotations are read off the text of the table at each question
  (`AnnotationsScanner.getDeclaredAnnotations`, which Spring caches by `Method`, and a copy is a
  new key only where `equals` says so).
- The start-up run where the program is compiled (`startupImage`) did not move: 28.7-37.3 s
  of Boot's compile, under load, both before and after.
- The default level is still above its 4.5-5.1 s of 2026-12-14; most of what is left there is
  its GC heap (o67).
- The kept lists cost a program asking reflection some code whatever its size:
  `examples/java/reflection` +100 B (Preview 1), +104 (component), +261 (`size`), +56
  (`closed`); 15 programs of the java-spec corpus +88 B a build on average. Where a class's
  members are vectors of its arm, not a text to read, keeping them saves little.

Plan; measure first:

1. Count the calls of `%java-string-hash` and the distinct strings of a start; what a kept hash
   would cost where a string is made (a wasm string has no spare slot) against a table keyed by
   the string.
2. Count the annotation questions by member and whether each is the same again; keep the
   answer on what the class object keeps, as the methods are, if it is.
3. The interpreter's profile of the start-up run (`StartupImage.Run`), for 1 and 2 there.
4. The lists kept only where the members tables are texts (a native of `Class` the lowering
   answers, as `methodsTyped0`), if the passes it may add cost less than the bytes it saves.

Keep: the answers of java-spec's reflection cases and of `FetchSpecE2eTest#javaHttpServer`'s
Spring programs, no wasm larger, a program asking no such question byte-identical.
