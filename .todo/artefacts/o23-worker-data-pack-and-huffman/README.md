# Worker data section: LZ4 against static-Huffman LZ77 (measurement prototype)

Not a product lever: the numbers are in `.kb/optimize-dead-code-elimination.md` ("The
initial memory, packed") and the decision stays open in `.todo/o23-the-restcontroller-worker-as-small-as-it-goes.md`.

## Files

- `HuffmanTablePack.java` — the same prototype with a table-driven wasm decoder: one
  15-bit lookup table per tree built at start-up into an `i32` GC array (2 x 2^15 entries),
  `sym | len << 16`; the header and bitstream are `HuffmanPack.java`'s. Mode
  `huff-lz4-table` replaces an LZ4-packed module's decoder and segment.
- `HuffmanPack.java` — prototype in package `am.ik.wasm` (uses the worktree's
  `WasmSections`, `WasmWriter`, `WasmCodeModel` package internals). `huff` packs the
  active segments of a finished module directly; `huff-lz4` replaces the packed segment
  and decoder of an LZ4-packed (`WasmDataPack`) module with Huffman ones, so the data
  image is the one an in-pipeline pack would see (WIDE layouts).
- `force-data-pack.patch` — the local flag that made `--no-wasi` compile through
  `WasmDataPack` in the compiler pipeline (`-Drontolisp.debug.force-data-pack=true`);
  not committed.

## Format

LZ77 greedy hash matcher (the wasm data pack's window 65535, chain 32), match length
capped at 258; literals and match length/distance are canonical Huffman coded with
per-module code lengths (286 literal/length symbols, 31 distance symbols; length and
distance bases/extra bits from RFC 1951 section 3.2.5, distance code 30 added for
32769..65536). The packed segment is a 468-byte header (code lengths and the base/extra
tables) followed by the bit stream. The wasm decoder reads it as a GC byte array, counts
and sorts the codes at start, decodes symbol by symbol bit-at-a-time, copies matches by
`memory.copy` with the overlap doubling, drops the segment and calls the start function.

Basis: RFC 1951 (public spec) and the module bytes measured here; no OpenJDK or GraalVM
source consulted.

## Reproduce

With the worktree compiled (`./mvnw compile`) and the flag patch applied:

```bash
javac -d proto-classes -cp target/classes HuffmanPack.java
# raw Worker, LZ4 packed in-pipeline:
java -Drontolisp.debug.force-data-pack=true -cp target/classes am.ik.rontolisp.cli.RontoLispCli ... --no-wasi --host-output --optimize=closed --emit-worker-entry -o worker.wasm
# Huffman on the same WIDE image:
java -cp proto-classes:target/classes am.ik.wasm.HuffmanPack huff-lz4 worker.wasm huff.wasm
```

First-request CPU: a fresh `node` process compiles the module, wraps `worker(module)` and
the first `fetch` in `process.cpuUsage()`, and the median of runs is taken.
