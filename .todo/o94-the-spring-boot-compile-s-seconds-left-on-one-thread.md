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
  shorter of 35;
- a symbol keeps its package split, the walk for the literals two sites share and the
  image's walk for the texts it spells meet a form's own conses
  (`.kb/spring-native-lessons.md`, "What a phase is made of", the kept walks): against
  `ae2f3ec29` in three pairs at load 121 to 283, 11 to 16 s of wall, the main thread's
  CPU 266.1 -> 256.3, 236.5 -> 228.0, 272.5 -> 253.1 s.

**The 30 s are a build option's, not a phase's**: a binary built with a profile
(`--pgo`) is 32 to 37 s sooner in the same three rounds, every phase of it: o97 holds
its plan.

By phase and what each is made of, the binary's own samples:
`.kb/spring-native-lessons.md`, "What a phase is made of".

## Plan

What is left, each measured (s of the phase's main thread at load 12 to 30 unless said); a
candidate is kept only where the modules are the same bytes (the Worker and the component,
the examples' corpus).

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
   body 1.3 s. Measured 2026-12-23 (`.kb/wasm-ref-type-fold.md`, "Measured 2026-11-05 (its
   heap)"): a body is decoded five times a fold (329,024 decodes of 65,995 bodies), and a
   cache of decoded bodies saves in proportion to the heap it holds (4 MB of code 55% of
   the decoded bytes, some 140 MB): not taken. Left: fewer walks (a set's growth walks
   all its readers again), or a sweep on threads, which needs every write of a walk held
   back until the sweep ends (the joins, `reads`, `calls`, `live`, `dirty`, `targeted`,
   the loop sets, a callee's sets made on first use).
3. The fold's walk 48 s on one thread, flat (`widened` 6.3%, `recorded` 5.4%, `enter`
   4.6%; its identity tables 651 samples of 10 ms on its thread by the tree `ae2f3ec29`).
   Its answer is its order's.
4. The backend behind the expansion 17.6 s on one thread, 2.6 s less since in the pairs
   above (`QuotedSharing.of`'s set a form's own, the splits), some fifty walks none above
   2 s (`injectMvSpillGlobal` 2.0, the `usesSymbol` walks 1.0, the census
   of symbols 0.95, `DefvarGuards.collect` 0.85, `anyNameResolvable` 0.8, asked of the
   same program at seven places of `compileProgram`, `ReadBeforeStore.collect` 0.74). The
   code of the defuns 9.4 s, over shared tables.
5. The start-up run 35 s: the clock's derivation still about 4 s of it (`given`, 435
   samples over the two runs' threads, some 98 M calls; 33 M integers asked by their
   identity because their number is 0, 1 or 3: a derived integer told by its class would
   need `LispInteger` to be no record), `CompiledForms.arguments` 4.9 s of its own (its
   samples carry no line), `ValueCountRegister.clear` 290 samples over the two threads.
6. `StartupImage.Image.correspond` 1.0 s of `Image.<init>`'s 3: an identity map of every
   cons the run resolved to the program's, grown and rehashed, of which only the lambda
   forms' pairs are read. A form's own set is not the same answer where two resolved
   forms share a cons (the walk stops at a cons the first form paired).

## Exit

Done when the Worker's compile by the native binary is 30 s shorter than by the binary of
`70390f766`, the two under one load, in three pairs, the modules the same bytes; or each
item is measured and recorded as not worth its blast radius.
