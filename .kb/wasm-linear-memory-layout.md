# The emitted WASM module's linear-memory layout

Every address a Preview 1 module writes must come from a region the PROGRAM sized, not from a
constant chosen when the compiler was written. Layout low to high (`WasmLispCompiler.compile`):

| region | base |
| --- | --- |
| low scratch cells | 0..255 — `HEAP_PTR_ADDR`=84, `TIME_SCRATCH_ADDR`=128, `ENV_COUNT_ADDR`=136, `RT_INTERN_BASE_ADDR`=152, `PATH_LEN_ADDR`=212, `PATH_PTR_ADDR`=248, `RANDOM_SEEDED_ADDR`=252 |
| static data (interned strings, then the character tables, then at the size levels the room of the dispatches' constants: two bytes a label of a table over keys, 16 KiB at the most) | `DATA_BASE_OFFSET` (256); `COMPONENT_DATA_BASE_OFFSET` (0x60000) under `--component` |
| the literal staging block (`_lit_stage`), only in a program lowering a literal `:string` argument | 16-aligned `staticEnd` |
| the standard input's buffer (`_fd_read`), only in a program naming a reader | `stdinBufferBase` = 16-aligned end of the literal staging block |
| initial runtime intern hash table (`_intern`; a grown one lives on the heap) | `rtInternBase` = `max(RT_INTERN_MIN_BASE, 16-aligned end of the block above)` |
| bump heap (every runtime string, grows upward) | `heapBase` = `rtInternBase + max(RT_INTERN_REGION_SIZE, 8 * initial slots)` (the max only in an interning module) |

- **What the host writes has the size the host says.** The environment and the command line
  (`environ_get` / `args_get`, `WasmHostStrings`, behind `_getenv` and `_argv`): the count and the
  byte size into `ENV_COUNT_ADDR` / `ENV_BUFSIZE_ADDR` (shared, each call reads its own answer at
  once), then the pointers and the strings above `HEAP_PTR` -- 4-aligned, the memory grown to hold
  them, `HEAP_PTR` not advanced. A string is framed in place, a quote over the byte in front of it
  and one over its NUL, and goes to `_str_fresh`.
- A window the compiler chose overflows, wherever it stands. Four fixed 16 KiB regions in page 3 put
  the host's writes inside the static data of a program with more than ~192 KB of it; the same four
  above the static data put them in the stdin buffer, the intern table and the heap. Measured there
  on 2026-12-25 (wasmtime 51.0.0, Preview 1; the component reads neither this way and was right): an
  argument wrong from its byte 24,566 on, a variable's value from 57,329 on; with 60 KB of
  environment `read-line` trapped after a `getenv` and interned symbols lost their identity, with
  101 KB `intern` never ended.
- **That failure has no symptom of its own**: nothing traps, some unrelated constant or symbol reads
  back wrong, and WHICH one moves with the layout.
- One region is still fixed and still correct, `--component`-only (static data starts at
  0x60000): `SOCK_FD_ADDR` (0x40018). The served component's
  canonical-ABI window at 0x10000 is gone (2026-11-26, `.kb/wasi-component.md`, "Shared-memory
  map").
- Trap when writing a test for this class: assert through the VARIABLE
  `uiop:*command-line-arguments*`, not `(uiop:command-line-arguments)` — the defvar seeds at
  LOAD time, and a later read sees GC-array copies the clobber can no longer reach.

## Tests
- `WasmLispCompilerIntegrationTest#preview1GetenvDoesNotCorruptNewline` (a 100,000-byte value, the
  listing, a symbol interned at run time) and `#uiopImageTheCommandLineCompilesAndRuns` (a
  100,000-byte argument in front of 5,000 short ones, both wasm backends);
  `#preview1ArgvDoesNotCorruptStaticDataItGrewPast`; `#preview1TimeDoesNotCorruptNilLiteral` (why
  `DATA_BASE_OFFSET` is 256, not 128)
- `WasmLinearMemoryHeadroomTest`
