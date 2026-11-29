# n32. `examples.yaml`: a `cli:` entry's legs name no program

Difficulty: Low

Found in m12 (2026-11-29): `ExamplesE2eTest.Example.invocation` puts the `cli` list IN
PLACE of the program's path (it is the deps.edn command line, `-M:invoice`), so
`cloudflare-workers/hello-jdbc/Visits.java`, whose `cli` is its build flags
(`--host-sockets --host-random --host-output`), compiles nothing on its `wasm-reactor` leg:
the CLI, given no file, reads standard input, sees its end and exits 0, which
`assertCompiled` takes for a compile (reproduced by hand: no `prog.wasm`).

- Give an entry its compile flags apart from `cli` (a field of their own, appended to the
  leg's flags), move hello-jdbc's there, and make a compile leg check that its output
  exists.
- Check the other `cli` entries are command lines naming their program.
