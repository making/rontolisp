# The served `async-handlers` program lost its closed leg

Difficulty: Low

`async-handlers` (`src/test/resources/java-http-server-spec.yaml`) is what pins a handler
handing work to a pool at `--optimize=closed` (`sendAsync`, `supplyAsync`, a pool of a
request's own and one the requests share, `orTimeout`; `.kb/java-frontend.md`, "One thread",
"Pinned by"). Since it was marked `hostTimer: true` (2026-12-08) so that its reactor leg is
skipped where node has no JSPI -- its handlers fetch, and the glue wraps `env.fetch` in
`WebAssembly.Suspending` -- `FetchSpecE2eTest#javaHttpServer` skips its closed leg everywhere
("--host-timer and --host-sockets keep the threads' scheduler") and compiles its reactor leg
`--host-timer`, which it did not need.

Measured 2026-12-08 (node 24.22.3, JSPI): with the mark taken out, `-Dtest=FetchSpecE2eTest
-Drontolisp.fetch-spec.only=async-handlers` passes every leg it runs, the closed leg's 8
requests among them (the native leg skipped: no runner pair in the build).

Fix: a mark of its own for "the reactor legs need JSPI" (a program whose module awaits a promise
of the host, a fetch), skipped with the others where `HostBoundaryRuns.jspiAvailable()` is false,
documented in the corpus's header and `FetchSpecE2eTest.Served`'s javadoc; `async-handlers`
takes it in place of `hostTimer`. Check the skip with a node that has no JSPI first on `PATH`
(a script whose `-e` probe fails), and run the native-image verify's `FetchSpecE2eTest`
(`-Drontolisp.binary`, `-Drontolisp.native.required=true`), since the class is in that
selection.
