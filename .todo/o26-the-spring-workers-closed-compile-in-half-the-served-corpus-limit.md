# The Spring Workers' closed compile in half the served corpus's limit

Difficulty: High

Goal: `examples/cloudflare-workers/rest-controller`'s `Application` and `WebMvcApplication`
(`@EnableWebMvc`) compile at `--optimize=closed` with half of the served corpus's 300 s a
compile to spare for a loaded host, on a JVM and by the native binary. The modules the same
bytes.

Measured 2026-12-11, the size rule's two compiles at once (`.kb/startup-image.md`, "The
image", Cost; 64 cores, load 5-11, four compiles at once): `Application` 122 s on a JVM and
164 s by the binary, `@EnableWebMvc` 160 s and 205 s. The binary gains least from the two
threads: its serial collector is a quarter to a third of its compile, and the two share it.

Candidates, by measurement (JVM and binary, RSS too):

- The binary's collector for a compile: `-Xms2g` made `@EnableWebMvc`'s compile 162 s at
  3.3 GB (213 s at 1.44 GB without), `-Xms4g` 176 s at 5.7 GB; `-Xmn1g` changed nothing.
  Where it is set (the binary's default, or a compile's alone) decides what every other
  program the binary runs pays in RSS: measure an interpreted server and a small compile
  beside the Spring ones.
- Less allocation: 42 GB on the main thread for `rest-controller` (JFR's top sites:
  `WasmLispCompiler.shakeCore`, `am.ik.wasm.WasmCodeModel.decodeInstr`, `LispCons.toList`,
  `StartupFold.widened`, `DeadTypeBranchPruner$Env.withVars`).
- The program as it came compiled beside the start-up run and the fold, not after them: the
  fold (19-36 s on a JVM, 56 s by the binary, past its 60 s budget at load 18-20) then costs
  no wall time. First what the start-up run and the fold write that a backend reads
  (`cli/ForkedCompile` forks what two backend runs share, no more).
- The Java front end (40-45 s on a JVM).

Not a raised limit or budget, not a test taken out.
