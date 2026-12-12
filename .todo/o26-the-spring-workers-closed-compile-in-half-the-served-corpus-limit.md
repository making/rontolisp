# The Spring Workers' closed compile in half the served corpus's limit

Difficulty: High

Spring's native-image route is the reference for this item: `.kb/spring-native-lessons.md`.

Goal: `examples/cloudflare-workers/rest-controller`'s `Application` and `WebMvcApplication`
(`@EnableWebMvc`) compile at `--optimize=closed` with half of the served corpus's 300 s a
compile to spare for a loaded host, on a JVM and by the native binary. The modules the same
bytes.

Left: `@EnableWebMvc` by the binary, and on a JVM past load 20. Measured 2026-12-12
(`.kb/startup-image.md`, "The image", Cost; 64 cores): five compiles at once, load 10-17, by
the binary 156-165 s, on a JVM 141-148 s; six at once, load 21-35, 168-170 s and 155 s; six
binaries at once, load 11-12, 146-150 s. `rest-controller` 101-133 s. The binary's collector
is 18-22 s of it (57 GB allocated); a 2 GiB floor gains 0-3 s for 0.5 GB.

Candidates, by measurement (a JVM's main thread, JFR, `@EnableWebMvc`):

- The class objects (`JavaLowering.classObjects`): made 24 times, 0.5 s each, one of them
  kept, the other 23 for what they reach and the flags they set. A lowering whose class
  version has already moved is thrown away whatever it makes, so there only what reaches or
  sets is needed -- but the parts mix the two: `placed` makes class values, and the text
  tables (`dispatched`, `armText`: 2.35 of the 5.9 GB the class objects allocate) are read
  back.
- The seven lowerings (4.8 s each; `lowerReached` 48 times, 17 s): a lowering runs again
  while one declares a class or finds one made; the last three find 146 changes.
- `@EnableWebMvc` keeps the program as it came: its start-up run (3 s), fold (19-27 s) and
  second backend are spent for nothing. Only a decision that gives the same module counts.
- The fold (`StartupFold`, another item's): 23.5 s of the main thread, `join` 851 of its
  2,185 samples, `widened` 713.
- The pruner's synthesized entries (`LibraryDefunPruner.rootSynthesized`, 3.2 s before the
  fork): each round walks every live form again for 16 walks. A round over the forms gone
  live since needs each walk to be an "any form" fact, which `Spellings.walked` does not say.
- The backend: some 100 whole-program walks of `compileProgram` outside the shake (22 s a
  thread), the outliner 4.3 s, the ref-type fold 3.8 s (a body decoded each walk, by design).
- The fold's budget is wall clock: at load 45-50 the binary's fold passed it, which
  `@EnableWebMvc`'s bytes survive and `rest-controller`'s would not.

Not a raised limit or budget, not a test taken out.
