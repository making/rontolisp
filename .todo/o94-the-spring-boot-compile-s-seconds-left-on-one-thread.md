# The Spring Boot compile's seconds left on one thread

Difficulty: High

## Why

`mvn package` of `examples/java/spring-boot-webmvc` by the native binary is 44% to 48% of
the build it was, one execution after the other in the JVM
(`.kb/spring-native-lessons.md`, "The build's time"). Its wall is one compile's, and a
compile is still one thread after another: what a user waits for at every change of a
controller.

## Where it stands (2026-12-23)

The Worker's compile by the native binary of `70390f766`, three binaries started together
in three rounds (load 24 to 95): 214, 342 and 235 s. Kept since, the modules the same
bytes:

- the lowering's first pass keeps a call's bodies and passes by the bodies its sweeps
  lowered (`.kb/java-frontend.md`, "The lowering's passes"): its thread's CPU 29.5 ->
  26.6, 49.0 -> 44.2 and 33.9 -> 30.0 s;
- the clock derivation's checks read a compiled call's arguments off their array
  (`.kb/startup-image.md`, "The run", its cost): the start-up run's thread about 1 s
  shorter of 35.

A compile's wall does not show 4 s: one phase moves by a tenth between two compiles (the
binary before and after started together at load 38 falling to 12: 213.7 and 204.8, 219.5
and 213.4, 199.3 and 205.8 s, the fold's untouched walk 40.3 and 47.4 s in the last).

**The 30 s are a build option's, not a phase's**: a binary built with a profile
(`--pgo`) is 32 to 37 s sooner in the same three rounds, every phase of it: o97 holds
its plan.

By phase and what each is made of, the binary's own samples:
`.kb/spring-native-lessons.md`, "What a phase is made of".

## Plan

What is left, each measured (s of the phase's main thread at load 12 to 30); a candidate
is kept only where the modules are the same bytes (the Worker and the component, the
examples' corpus).

1. The lowering's first pass, 26.6 s against the kept pass's 10:
   - the functions over the class objects 9.5 s, made again at each of 15 rounds over
     6,300 class objects on average. An arm left as the round before made it must be
     shown to reach nothing new, or the kept pass's order changes
     (`.kb/java-frontend.md`, "What the tables over the class objects read");
   - the library's resource asked for 14,553 names 0.9 s: an index of the library's files
     made where the jar is built answers it (a pattern more in `resource-config.json`:
     the native and the Web Image checks);
   - the parse of the files registered 2.3 s, one after another as the classes are met.
2. `WasmRefTypeFolder` 5.6 s on one thread: the walks 3.7 s, the decode of each walked
   body 1.3 s. A sweep on threads needs every write of a walk held back until the sweep
   ends (the joins, `reads`, `calls`, `live`, `dirty`, `targeted`, the loop sets, a
   callee's sets made on first use); bodies decoded ahead on threads would take the 1.3 s
   alone.
3. The fold's walk 48 s on one thread, flat (`widened` 6.3%, `recorded` 5.4%, `enter`
   4.6%). Its answer is its order's.
4. The backend behind the expansion 17.6 s on one thread, some fifty walks none above
   2 s (`injectMvSpillGlobal` 2.0, `QuotedSharing.of` 1.7 of which the identity set's
   growth 1.0, `DefvarGuards.collect` 0.85, `ReadBeforeStore.collect` 0.74). Measured:
   `QuotedSharing.of` on a thread of its own beside the scans in front of Pass 1 gave the
   phase 0.4 to 1.1 s of its 1.3 to 1.7, and was not kept
   (`.kb/startup-image.md`, "The backend's read-only scans on threads"). The code of the
   defuns 9.4 s, over shared tables.
5. The start-up run 35 s: the clock's derivation still about 4 s of it (33 M integers
   asked by their identity because their number is 0, 1 or 3: a derived integer told by
   its class would need `LispInteger` to be no record), `CompiledForms.arguments` 4.9 s of
   its own.
6. `PackageRegistry.splitQualified` 9.9 CPU s over the threads: `indexOf(':')` over names
   that hold no colon, asked again at every walk.

## Exit

Done when the Worker's compile by the native binary is 30 s shorter than by the binary of
`70390f766`, the two under one load, in three pairs, the modules the same bytes; or each
item is measured and recorded as not worth its blast radius.
