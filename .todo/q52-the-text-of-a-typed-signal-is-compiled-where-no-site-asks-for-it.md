# The text of a typed signal is compiled where no site asks for it

Difficulty: Low

Partial (2026-12-28): the three-shape arm and scan are implemented and tested on
`todo/q52`, but the httpbin Worker's raw module grew 5 B, so nothing is pushed.

`%signal-text` (`LispMacroExpander.signalTextDefun`) now emits one of three cons arms
(`SignalFallbackArm`, chosen by `signalFallbackArm`):

- `INITARGS` (the `~s` arm): a site builds a `(type initarg ...)` list — the scan now
  matches the site's `suppliedFormatControl` (literal initarg pairs and a `FORMAT-CONTROL`
  slot), or a runtime helper / `signalCanSignalTypeError` / `--dynamic`. Fixes the
  pre-existing JVM/wasm divergence where a report-less class without the
  `FORMAT-CONTROL` slot given `:format-control` printed `Condition of type C was
  signalled.` (the interpreter already listed the initargs).
- `TEXT` (plain `Condition of type C was signalled.`): only a non-literal supplied
  `:format-control` can hold a cons at run time; a program with no signal site keeps
  baseline bytes.
- `NONE`: every fallback is a string or NIL.

The readers were walked: `signalText` has three sites in `expandTypedSignal` (report NIL,
routeReport fallback, object signal's string concatenation), plus `%signal-text` emitted
by `conditionReportDefuns` (the interpreter always uses `INITARGS`); the scan runs over
`out` before expression expansion, and `wasm-export`-added forms are not visible to the
direct reader probe (`SigProbe` saw `TEXT` for httpbin's `worker.lisp`, the CLI compiled
`NONE`).

Measured 2026-12-28, Preview 1, raw / `gzip -9`, base `9ac3552eae` vs change (same
worktree path):

| program | before | after |
|---|---|---|
| `examples/console/error-handling.lisp` (`--optimize`) | 20,507 / 10,234 | 20,366 / 10,166 |
| ci-spec `a-handler-signals-the-condition-it-holds-again` (`--optimize`) | 28,230 / 13,228 | 28,181 / 13,192 |
| hello-clack Worker | 161,808 / 90,776 | 161,808 / 90,776 |
| hello-ningle Worker | 614,494 / 297,885 | 614,494 / 297,885 |
| httpbin Worker | 72,757 / 37,885 | **72,762 / 37,866** |
| httpbin-clack Worker | 167,078 / 93,552 | 167,078 / 93,552 |
| spring-di (`--optimize=size`) | 1,033,206 / 625,236 | 1,033,099 / 625,011 |

httpbin grows 5 B raw: its `%signal-text` is shaken, but the two dead string literals
dropped from the NONE arm were in the packed data image, and the LZ4 stream got 5 B
longer (pre-shake core is 327 B smaller). Post-merge (`origin/integration`, workers also
shrink from the merge's other changes) sizes are 161,743 / 614,413 / 72,762 / 167,054.

Remaining:

1. Make httpbin's raw module not grow: prune dead literal strings from the packed image
   (the tree shaker's data ranges) or otherwise keep the NONE arm's image byte-stable,
   then re-measure the six programs (raw must not grow).
2. Re-run the full corpus size comparison if the change touches shared emission.
3. `LispMacroExpanderTest#signalTextKeepsOnlyTheFallbackShapesItsSitesBuild` pins the
   shapes (fails before, passes after); `WasmTreeShakerCorpusTest` and
   `JvmDeadMethodEliminationCorpusTest` passed. ci-spec was not changed; the standalone
   uncaught reports and the initargs-list fix were run with the built jar on the four
   backends: a-handler-signals-the-condition-it-holds-again, uncaught-failing-report-is-
   the-report, uncaught-initargs-past-the-handler-bind-handlers, uncaught-nil-message-
   report agree, and a report-less class without the FORMAT-CONTROL slot given
   :format-control now lists its initargs on JVM/wasm like the interpreter. The native
   binary was not built.

Local commits on `todo/q52` (not pushed): `aea40029c0` (change + test), `9647ff9048`
(merge `origin/integration`), `fbd5ce7f30` (.kb).
