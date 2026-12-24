# WASM: `load` at run time keeps the text of each file it read in linear memory

Difficulty: Low

`_load` (`WasmReadRuntimeBuilder`) reads the file above `HEAP_PTR`, advances past it for the reader and never goes
back, so where no host resets the arena every `load` leaves its file there. Measured 2026-12-25, wasmtime 51.0.0,
Preview 1, `(dotimes (i n) (load "one.lisp"))` over a file of 1,015 bytes: 70 MB of RSS at 20,000 rounds, 159 MB at
100,000. `read-from-string` had the same leak and pops its text now.

Plan:

1. A failing test first: a loop of `load` whose memory stays flat, beside
   `WasmLispCompilerIntegrationTest#loadMultipleForms`.
2. After the last form, set `HEAP_PTR` back to where the text began if it still is where the text ended, the test
   `_read_str` makes: a loaded form may have interned a name above the text, or loaded another file. On the exits for a
   malformed form too.
3. The invariant in `.kb/wasm-gc-strings.md` ("HEAP_PTR is a stack pointer; identity is a counter") says that `_load`
   does not pop its text.

Exit: the loop is flat on Preview 1 and as a component; a program without a run-time `load` compiles to the same bytes.
