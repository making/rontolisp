# The emitted WASM module's linear-memory layout

Every address a Preview 1 module writes must come from a region the PROGRAM sized, not from a
constant chosen when the compiler was written. Layout low to high (`WasmLispCompiler.compile`):

| region | base |
| --- | --- |
| low scratch cells | 0..255 — `HEAP_PTR_ADDR`=84, `TIME_SCRATCH_ADDR`=128, `ENV_COUNT_ADDR`=136, `RT_INTERN_BASE_ADDR`=152, `PATH_LEN_ADDR`=212, `PATH_PTR_ADDR`=248, `RANDOM_SEEDED_ADDR`=252 |
| static data (interned strings, then the character tables, then at the size levels the room of the dispatches' constants: two bytes a label of a table over keys, 16 KiB at the most) | `DATA_BASE_OFFSET` (256); `COMPONENT_DATA_BASE_OFFSET` (0x60000) under `--component` |
| env/argv scratch, written by the HOST via `environ_get`/`args_get` | `scratchBase` = 16-aligned `staticEnd` |
| the standard input's buffer (`_fd_read`), only in a program naming a reader | `stdinBufferBase` = 16-aligned end of the literal staging block |
| initial runtime intern hash table (`_intern`; a grown one lives on the heap) | `rtInternBase` = `max(RT_INTERN_MIN_BASE, 16-aligned end of the block above)` |
| bump heap (every runtime string, grows upward) | `heapBase` = `rtInternBase + max(RT_INTERN_REGION_SIZE, 8 * initial slots)` (the max only in an interning module) |

- The env/argv block used to be four FIXED 16 KiB regions in page 3 (`ENV_PTRS_ADDR` 0x30000,
  `ENV_BUF_ADDR` 0x34000, `ARGV_COUNT_ADDR` 0x38000, `ARGV_BUF_ADDR` 0x3C000). A program with
  more than ~192 KB of interned strings grows across them and the host's writes land INSIDE the
  program's own static data.
- **That failure has no symptom of its own**: nothing traps, some unrelated constant reads back
  wrong, and WHICH one moves with the layout — a one-byte change anywhere moves or hides the
  damage. On the ci-spec corpus it landed in the `char-downcase` fold table and most affected
  cases failed with `char-upcase` still perfect beside it.
- The fix is structural: the block sits just above the static data, the intern table and heap
  just above the BLOCK, so neither growth direction can reach it at any program size.
  `WasmArgvRuntimeBuilder.build` / `WasmGetenvRuntimeBuilder.build` add `SCRATCH_*_OFFSET` to
  that base, keeping the historical 16 KiB spacing and the 16 KiB ceiling on one environment
  (`.kb/time-environment-builtins.md`).
- The block is reserved ONLY for a program that can reach `%host-argv` (Preview 1 only),
  `%host-getenv` or `%host-environ` off `--component`; anything else keeps `SCRATCH_UNUSED_BASE` (0x30000) and is
  emitted byte-for-byte as before, staying on the four-page floor
  `WasmLinearMemoryHeadroomTest` pins.
- One region is still fixed and still correct, `--component`-only (static data starts at
  0x60000, so the block lands above it): `SOCK_FD_ADDR` (0x40018). The served component's
  canonical-ABI window at 0x10000 is gone (2026-11-26, `.kb/wasi-component.md`, "Shared-memory
  map").
- Trap when writing a test for this class: assert through the VARIABLE
  `uiop:*command-line-arguments*`, not `(uiop:command-line-arguments)` — the defvar seeds at
  LOAD time, and a later read sees GC-array copies the clobber can no longer reach.

## Tests
- `WasmLispCompilerIntegrationTest#preview1ArgvDoesNotCorruptStaticDataItGrewPast`, and its two
  ancestors one region lower, `#preview1GetenvDoesNotCorruptNewline` and
  `#preview1TimeDoesNotCorruptNilLiteral` (which are why `DATA_BASE_OFFSET` is 256, not 128)
- `WasmLinearMemoryHeadroomTest`
