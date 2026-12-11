# The Spring Workers' closed compile in half the served corpus's limit

Difficulty: High

Goal: `examples/cloudflare-workers/rest-controller`'s `Application` and `WebMvcApplication`
(`@EnableWebMvc`) compile at `--optimize=closed` with half of the served corpus's 300 s a
compile to spare for a loaded host, on a JVM and by the native binary. The modules the same
bytes.

Left: `@EnableWebMvc` by the binary. Measured 2026-12-11 (`.kb/startup-image.md`, "The image",
Cost; 64 cores, five compiles at once): `@EnableWebMvc` 138-149 s on a JVM, by the binary
151-153 s at load 13 and 153-167 s at load 15-22; `rest-controller` 121 s and 115-127 s. The
binary's compile has a 1 GiB heap floor (`cli/CompileHeap`); a larger floor or another
collector gains nothing worth its RSS.

Candidates, by measurement (JVM and binary, RSS too):

- The front end's class objects (`JavaLowering.classObjects`): their tables are made again at
  every round of every lowering, 11 s of the front end's 32 on a JVM. Make them once the
  lowering is over, or again only for what a round changed -- what a round's tables reach
  must still be lowered in that round.
- The front end's seven lowerings of the whole program: a lowering runs again while one
  declares a class or finds one made, and the last three find 146 changes in 15 s. Lower
  again only what a change reaches, or find the made classes before the lowering that emits.
- `@EnableWebMvc` keeps the program as it came (4,313,863 B against 4,367,223 started): its
  start-up run (7 s), fold (27-32 s on a JVM, 37-41 s by the binary) and second backend are
  spent for nothing. Only a decision that gives the same module counts. Compiling the program
  as it came beside the start-up run gains it nothing: the started one still waits on the
  fold.
- The fold: `StartupFold.widened` past its first test is 7.5 s on a JVM (a value's copy, sets
  and sort at each join of a value past what it keeps). `StartupFold` is another item's
  analysis: only what leaves its answers as they are.
- The backend: `WasmInliner.merge` decodes the caller again for each callee moved into it
  (2 GB of the main thread's 43 GB; the binary's collector is ~13% of its compile).
- The fold's budget is wall clock: at load 45-50 the binary's fold passed it (base and
  this alike), which `@EnableWebMvc`'s bytes survive and `rest-controller`'s would not.

Not a raised limit or budget, not a test taken out.
