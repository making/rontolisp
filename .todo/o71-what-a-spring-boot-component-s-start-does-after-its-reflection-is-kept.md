# What a Spring Boot component's start does after its reflection is kept

Difficulty: Medium

Measured 2026-12-21 (`examples/java/spring-boot-webmvc`, a component of one thread, wasmtime
51.0.0, guest profile of the first request): with the methods a class object lists kept
(`Class.publicListed`, `Class.declaredListed`), the first request takes 2.2-2.3 s at `closed`
(5.8-6.2 before) and 7.5-9.4 s at the default level (14.3). The default level is still above
its 4.5-5.1 s of 2026-12-14; most of what is left there is its GC heap (o67).

## Done (2026-12-21)

1. **Measured** (`spring-boot-webmvc` closed component, instrumented jar, first request):
   `%java-string-hash` 150,000+ calls, 4,473 distinct strings by 150,000 (~97% hits).
   A memo in an eq table (`:java-hash-cache`) cut the first request CPU 2,130 -> 1,100 ms
   (-48.4%) but the `--no-wasi` Spring Workers' raw grew +239 (hello-mvcfn-spring, 926,895 ->
   927,134) and +241 B (rest-controller, 2,145,963 -> 2,146,204) -- reverted
   (not adopted; size is the priority).
2. **Adopted: the annotations line is read once per class object.** Counted: 4,700
   `%java-line-field` calls (441 samples of 2,373, 18.6%), 4,900 `%java-text-line` calls (183,
   7.7%), 1,100 `%java-jdk-annotations` calls with 533 distinct (line, member, what).
   `%java-annotation-line` keeps the line in a vector by the class object's place (8,192
   slots, nil until asked, `T` for none; `StartupImage.forgetCaches` leaves the global nil).
   Closed component first request CPU 2,200 -> 1,615 ms (-26.6%; 4 alternating rounds in
   turn, load 9.9-43.7), wall 2,198 -> 1,627 ms; component raw 5,568,256 -> 5,567,313 B.
   `--no-wasi` closed modules (the three Spring Workers and Boot) keep the plain read
   (`CompileFrontend.withoutAnnotationLineCache`): with the helper their raw grew 2,441 B
   (the callee/constant merges over the changed functions); gated, raw/gzip -9 identical to
   the merged head. Pinned: `JavaLoweringTest#aLibraryClassAnnotationsLineIsKeptPerClass`,
   java-spec reflection, `FetchSpecE2eTest#javaHttpServer` (`spring`).

## Left (todo stays open)

1. **A string's hash cache that is size-neutral** (the rejected memo above): an eq table's
   proxy/call costs 239-241 B raw on the Workers; keeping the hash where the string is made
   costs no wrapper but a string has no spare slot (see `wasm-gc-strings.md`). Measure one.
2. **The interpreter's profile of `StartupImage.Run`** (plan 3): not taken; only the compile
   wall/CPU of the Workers was observed under load, not split by phase.
3. **The kept method lists only where the members tables are texts** (plan 4): not measured;
   the lists still cost programs asking reflection some bytes (`.kb/java-frontend.md`,
   "Invariant (2026-12-21): a class object keeps the methods its first question listed").

Keep: the answers of java-spec's reflection cases and of `FetchSpecE2eTest#javaHttpServer`'s
Spring programs, no wasm larger, a program asking no such question byte-identical.
