# A first request's bodies compiled whole: the tools of the first round (2026-12-22)

What `.kb/startup-image.md` ("The first request": "The bodies compiled whole"),
`.kb/optimize-dead-code-elimination.md` ("The arms of a dispatch, a table of functions") and
`.kb/wasm-tail-calls.md` ("Engines") were measured with, beside the o29 artefacts'
`first-request.mjs`, `trace-report.py` and `compare.sh` and the o86 artefacts' `steady.mjs`.

| Tool | Reads | Answers |
| --- | --- | --- |
| `tools/trace-top.py TRACE LISTING [TOP]` | a `--trace-wasm-compilation-times` run of `first-request.mjs`, the compiler's `[func-size]` listing | the functions the first `GET` compiled, the largest machine code first; the totals of the `_dispatch` functions |
| `tools/fdiff.py BEFORE AFTER [LISTING]` | two modules | the sections and the functions whose bytes differ, the functions appended |
| `tools/arms.py WAT FUNC...` | `wasm-tools print` of a module | the arms behind each `br_table` of a function, by shape |
| `tools/dispatch-bench.py N OUT.wat` | -- | a module of N targets and five dispatchers over an index: a `br_table` of tail calls, `return_call_indirect` through a typed and through a `funcref` table, `table.get; ref.cast; return_call_ref`, and the `funcref` table behind a bound (`select`), as `WasmTabledArms` writes it; `bench_<name>(iterations, mode)` for one target, sixteen in turn, every target by a stride |
| `tools/dispatch-bench.mjs MODULE ITERATIONS [ROUNDS]` | that module | the least time of each dispatcher under node (`--liftoff-only` for the baseline tier); under wasmtime, `wasmtime run --invoke bench_<name> MODULE ITERATIONS MODE` |
