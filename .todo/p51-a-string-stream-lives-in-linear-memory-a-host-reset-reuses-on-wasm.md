# WASM: a string stream's record lives in linear memory, which a host's reset hands out again

Difficulty: Medium

A string stream is a negative handle on a record bump-allocated at `HEAP_PTR`
(`WasmStringStreamRuntimeBuilder`): `[kind=1][slot][len]` for output, `[kind=0][cursor][end]`
(and `[start]`) over a linear copy of the whole source for input. Nothing pops either, and
`__ronto_alloc_reset` pops both. Measured 2026-12-25, wasmtime 51.0.0 and node, `--no-wasi
--emit-js-glue` (the glue brackets every call with mark / reset):

- **Wrong answer.** An input stream over `first line\nsecond line\nthird line`, opened in one
  exported call and kept in a `defvar`: the next call's `read-line` answers `"first line"`, the one
  after it NULs and the bytes of that call's own `:string` argument, the third EOF. The
  interpreter answers the three lines.
- **Trap.** An output stream kept the same way: `write-string` in the next call is `array element
  access out of bounds`.
- **Leak, where no host resets** (Preview 1, a component). RSS of 1,000 / 100,000 / 400,000 rounds
  over a 1,000-character text: `with-input-from-string` 58.7 / 149.0 / 446.5 MB,
  `read-from-string` 66.7 / 149.0 / 443.4 MB, `with-output-to-string` flat (its record is 12 bytes).
  Through the glue the memory stays at 256 KB over 101,000 calls.

## Plan

1. Failing tests first: a stream of each kind kept across two exported calls (the node-driven export
   tests), and a bounded-memory loop of `with-input-from-string`.
2. Keep the record off the linear memory: a slot of the module-global table output streams already
   use, holding the cursor / end / start (or slot / len) beside the bytes. An input stream needs no
   copy at all where its source is an immutable string: hold the source's `$str_bytes`.
3. The readers of the input record are `_read_line`, `_read_char`, `_peek_char`, `listen` and the
   `file-position` pair; `_close` frees the slot. A stream dropped without `close` holds its slot for
   good: `read-from-string` opens one per call and has to free it.
4. Raw and gzip -9 of hello-clack, httpbin and hello-java before and after; none may grow.

`.kb/wasm-gc-strings.md` ("String streams", "The host arena API pops to the intern high-water")
holds the current representation.
