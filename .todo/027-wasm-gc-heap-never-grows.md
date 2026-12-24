# 27 - WASM GC backend: linear-memory string heap (OOB on large allocation / never freed)

Difficulty: Low

**Status (2026-12-25): the implementation is complete. What remains is only the removal of this file
and its history row (status `completed`, model `claude-opus-5-6`); the removal waits for the user's
decision. Nothing here is left to implement.**

Done, in 252c61cd2 and 2084fe0f8:

- `getenv` and the program arguments are read at the size they have (they were cut to fixed 16 KiB
  windows: a value was wrong from byte 57,329, an argument from byte 24,566).
- `read-line` was guarded in its loop already; the write of an empty line's quotes at the very end of
  the memory was not, and trapped.
- A computed `load` reads block by block and grows as it goes (450 KB trapped on Preview 1, 4.5 MB on
  the component too).
- Every guard is a call of one function, `_grow`.

Pinned by `WasmLispCompilerIntegrationTest#heapGrowsForStringsLargerThanInitialMemory`,
`uiopImageTheCommandLineCompilesAndRuns`, `loadMultipleForms` and `ReadLineValuesFixture`. The rules
and the numbers are in `.kb/wasm-gc-strings.md` ("HEAP_PTR is a stack pointer; identity is a counter").

The one part of the title that still held, a string stream's record and an input stream's copy of its
source, is done as well (`.kb/wasm-gc-strings.md`, "String streams").
