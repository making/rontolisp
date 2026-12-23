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
  image's walk for the texts it spells meet a form's own conses, the Java parser's failed
  guesses are one exception made once, the objc, appkit and usocket splices upcase a name
  only under their own packages (`.kb/spring-native-lessons.md`, "What a phase is made
  of", the kept walks).

By the tree with all of them against `70390f766`, three binaries started together in
three rounds at load 10 to 74: 2 to 20 s of wall, 14 to 22 s of the main thread's CPU
(289.9 -> 270.4, 340.6 -> 338.9, 326.2 -> 317.1 s). A round of three binaries at once
moves a compile's wall by up to 20 s either way: a comparison is the main thread's CPU by
phase over three rounds, then the wall.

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
   - the parse of the files registered 2.3 s, one after another as the classes are met
     (its failed guesses' exceptions, a fifth of it, gone 2026-12-23).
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
4. The backend behind the expansion 17.6 s on one thread, 2.0 to 2.6 s less since
   (`QuotedSharing.of`'s set a form's own, the splits), some fifty walks none above 2 s
   (`injectMvSpillGlobal` 2.0, the `usesSymbol` walks 1.0, the census of symbols 0.95,
   `DefvarGuards.collect` 0.85, `anyNameResolvable` 0.8, asked of the same program at
   seven places of `compileProgram`, `ReadBeforeStore.collect` 0.74). The code of the
   defuns 9.4 s, over shared tables.
5. The start-up run 35 s: the clock's derivation still about 4 s of it (`given`, 435
   samples over the two runs' threads, some 98 M calls; most asks are of 0 and 1, the
   numbers of up to 2,379 and 36 derived integers: `.kb/startup-image.md`, "The run", its
   cost), `CompiledForms.arguments` 4.9 s of its own (its samples carry no line),
   `ValueCountRegister.clear` 290 samples over the two threads.
6. `StartupImage.Image.correspond` 1.0 s of `Image.<init>`'s 3: an identity map of every
   cons the run resolved to the program's, grown and rehashed, of which only the lambda
   forms' pairs are read. A form's own set is not the same answer where two resolved
   forms share a cons (the walk stops at a cons the first form paired).
7. `PackageResolver.resolveUnqualified` 450 samples of 10 ms over all threads (2026-12-23,
   load 50 to 100): the two case retries' `toLowerCase`/`toUpperCase` 120 of them (a new
   string each for a name of mixed case, as the Java lowering's are; 76 samples of
   `toUpperCase` the retry's once the splices upcase no more), `isClSymbol`'s set probe 71,
   `owns` 31. A package that holds no member of the other case cannot answer a retry; what
   says so is a flag its member and export tables keep, which every way a name enters
   them would have to set.

## Exit

Done when the Worker's compile by the native binary is 30 s shorter than by the binary of
`70390f766`, the two under one load, in three pairs, the modules the same bytes; or each
item is measured and recorded as not worth its blast radius.
