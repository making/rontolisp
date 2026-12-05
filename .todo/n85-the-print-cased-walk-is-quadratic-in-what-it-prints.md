# n85. The print-cased walk is quadratic in what it prints

Difficulty: Medium

`%pc-walk` (`LispPreludeLibrary`, `%print-cased`'s recursive half) builds a list's text by
concatenating each element's onto it, so a print under a printer control off its default is
quadratic in its length. Measured 2026-12-05: a 20,000-element list printed by
`princ-to-string` under `(let ((*print-case* :downcase)) ...)` takes 33.4 s on wasm, 16.7 s on
the JVM, 5.2 s on the interpreter; the same print at the default `:upcase` takes the raw fast
path, 0.09 s on wasm.

The `%print-object-str` walk had the same defect and now writes each piece to one string
stream per print (`LispMacroExpander.printObjectStrDefuns`: `%pos-text`, `%pos-put`, the
counters declared within 10^9; `.kb/clos.md`, "print-object"). `%pc-walk` is its twin
(`.kb/pretty-printer.md`, "Both walks carry length+level in lockstep"); `%pc-instance` the
twin of `%pos-instance`.

- Callers that take `%pc-walk`'s string: `%print-cased`, `%pc-readable-raw`, the
  `%print-object-str` walk's leaves in a program with a route and a control. Keep the string
  at the entry and write inside.
- A `write-string` to a stream value is expanded where it is written (~90 B of JVM code a
  site, a frame at each branch): one helper for the writes, as `%pos-put`.
- Byte-identical text on four backends: ci-spec's corpus program names `*print-level*`, so
  `CiSpecE2eTest` (native binary) walks every printer control; the standalone case
  `instances-follow-the-printer-controls-in-a-program-with-no-method` pins `%pc-instance`.
- A test that fails first: extend a per-backend printer-control test with a long list under a
  `@Timeout` (as `WasmLispCompilerIntegrationTest#compileAndRunPrintObjectForANestedObject`).
