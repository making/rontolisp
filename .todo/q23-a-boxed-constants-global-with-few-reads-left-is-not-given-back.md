# A boxed constant's global with few reads left is not given back

Difficulty: Low

`am.ik.wasm.WasmI31Constants` makes `i32.const K; ref.i31` an immutable global where its reads pay for the entry
(`.kb/optimize-dead-code-elimination.md`, "A boxed constant once"). The passes behind it take reads away -- a function
dropped, a box unboxed at its reader, a run outlined --, and a global whose reads no longer pay stays.

Measured 2026-12-26, `--optimize=size`, the finished modules' `(ref i31)` globals counted off `wasm-tools print`, a
global of `s` bytes of constant and `u` reads of `g` bytes each costing `7 + s + u * g` against `u * (3 + s)`:

| module | globals that no longer pay | bytes |
|---|---|---|
| hello-clack | 10 | 38 |
| hello-ningle | 20 | 100 |
| spring-di | 14 | 43 |
| httpbin, `examples/java/http` | 1 | 7 |

## Plan

1. Write such a global's value back at its reads and drop the global, in `WasmIndexOrder` (it counts the uses, drops an
   unnamed global already and knows the index width) or right in front of it. The reads inside other globals'
   initializers count too: `ref.i31` is a constant expression there.
2. Pins: `WasmIndexOrderTest`; `WasmTreeShakerCorpusTest` (no module grows). Record the sizes, raw and gzip: a constant
   written out twice may compress worse than the global did.
