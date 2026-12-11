# The Spring Workers' closed compile in half the served corpus's limit

Difficulty: High

Goal: `examples/cloudflare-workers/rest-controller`'s `Application` and `WebMvcApplication`
(`@EnableWebMvc`) compile at `--optimize=closed` with half of the served corpus's 300 s a
compile to spare for a loaded host, on a JVM and by the native binary. The modules the same
bytes.

Left: `@EnableWebMvc` by the binary, and on a JVM at a higher load. Measured 2026-12-11
(`.kb/startup-image.md`, "The image", Cost; 64 cores, five compiles at once, load 9-14):
`rest-controller` 119 s on a JVM and 122 s by the binary, `@EnableWebMvc` 145 s and 170 s;
`@EnableWebMvc` two at once at load 15-21, 155 s and 171 s. The binary's compile now has a
1 GiB heap floor (`cli/CompileHeap`; 217 s without), and its collector is still ~20 s of it
(12 whole-heap collections at the floor; 2 GiB gained 1 s).

Candidates, by measurement (JVM and binary, RSS too):

- The Java front end's seven lowerings of the whole program (40 s on a JVM): a lowering
  runs again while one declares a class or finds one made, and the last three find 146
  changes in 15 s. Lower again only what a change reaches, or find the made classes before
  the lowering that emits.
- `@EnableWebMvc` keeps the program as it came (4,313,863 B against 4,367,223 started): its
  start-up run (7 s), fold (28 s on a JVM, 38 s by the binary) and second backend are spent
  for nothing. Only a decision that gives the same module counts. Compiling the program as
  it came beside the start-up run gains it nothing: its two backend runs take the same 46 s
  on a JVM, so the started one still waits on the fold.
- The backends' whole-program scans, per thread on a JVM: `expandTopLevelDefinitions` 5.9 s,
  `injectMvSpillGlobal` 3 s (`mentionsPrinterVariable` walks each form for each printer
  variable), `QuotedSharing.of` 1.2 s, then a tail of 0.2-0.6 s scans.
- The fold's budget is wall clock: at load 45-50 the binary's fold passed it (base and
  this alike), which `@EnableWebMvc`'s bytes survive and `rest-controller`'s would not.

Not a raised limit or budget, not a test taken out.
