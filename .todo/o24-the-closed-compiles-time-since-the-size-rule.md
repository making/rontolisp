# The closed compile's time since the size rule runs the backend twice

Difficulty: High

Goal: a closed `--no-wasi` Java program whose start-up ran where it is compiled compiles in
about the time of one backend run, as before the size rule (`.kb/startup-image.md`, "The
image": the size rule), and at least with half of the served corpus's 300 s a compile to
spare for a loaded host: `examples/cloudflare-workers/rest-controller`'s `Application` and
`WebMvcApplication` (`@EnableWebMvc`), on a JVM and by the native binary. The module kept is
the same bytes (the rule's answer does not move).

Measured 2026-12-11: one more backend run where a start-up ran, after the other --
`rest-controller` 118 -> 156 s on a JVM (3.6 GB) and 175 s by the native binary;
`@EnableWebMvc`'s 189 s and 236 s. On a loaded host the `spring` profile's closed leg of
`FetchSpecE2eTest#javaHttpServer` is the first to time out. Each backend run at the size
levels has had one pass more since (`am.ik.wasm.WasmOutliner`, 4 to 9 s on these modules:
`.kb/optimize-dead-code-elimination.md`, "A run of instructions, once"): take the baseline
again.

Candidates, chosen by measurement (before/after, JVM and binary, RSS too, into
`.kb/startup-image.md`):

- The two backend runs at once: what of `WasmLispCompiler` and what it reaches is per thread
  or per process; the RSS against CI's examples job (16 GB, two forks).
- What both runs share done once (the definitions the fold left alone).
- One run skipped where an estimate before the backend decides for certain, never moving the
  rule's answer.
- A bottleneck before or in either run (profile first).

Not a raised limit, not a test taken out. Byte-identical: the Java examples, the Java Worker
examples, the served corpus's closed leg, `size-report`.
