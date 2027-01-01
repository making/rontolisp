# Bulk binary I/O: `read-sequence` / `write-sequence` over a packed buffer

**Invariant: `(read-sequence buf stream)` / `(write-sequence buf stream)` with a PACKED buffer --
a packed float array of any rank (`LispFloatArray`: 4/8 bytes) or a packed
`(unsigned-byte 8|16|32)` vector (`LispIntVector`: 1/2/4) -- moves the elements as raw
LITTLE-ENDIAN IEEE-754 / two's-complement bytes in ONE native transfer on every backend, with
identical bytes everywhere.** Rank-n fills row-major; `:start`/`:end` count elements, `:end` nil =
total size; an out-of-buffer range signals or traps; a trailing partial element at EOF is neither
stored nor counted. The general-array and character-vector contracts are UNTOUCHED.

Little-endian and raw so a Lisp buffer can be a numpy / C / llama2.c file with no per-element
decode. No `:byte-order` knob; a big-endian file (MNIST idx) keeps its `read-byte` decoder.

The CHARACTER buffer has a bulk arm of its own, in the same declining shape one `or` further
along: `.kb/character-sequence-io.md`.

## The seam: one expansion, one declining primitive per backend
- `LispMacroExpander.expandReadSequence` / `expandWriteSequence` (shared by all three) call
  `(%read-sequence-packed seq stream start end)` / `%write-sequence-packed` inside an `or`: the
  primitive answers the fill position / the sequence, or **NIL = declined**, and the `or` falls
  through to the old element loop. That loop resolves its default `end` INSIDE its own `let` --
  `(length seq)` on a rank-2 packed array would signal. Gray streams, string streams, sockets,
  text streams and general arrays decline. `LispNames.READ_SEQUENCE_PACKED` /
  `WRITE_SEQUENCE_PACKED`, in `PackageRegistry.CL_INTERNALS`.
- **A call whose sequence is `(the (simple-array (unsigned-byte 8) (*)) x)` has the byte arm alone**
  (`LispMacroExpander.declaredByteVector`), as one `compiler.SequenceIoNarrowing` proves has; that
  pass sees top-level forms only. `java.lisp` says so at its writers and its file reader: a Java
  `byte[]` is that vector on every backend (spring-di 847,181 -> 846,113 B, gzip 501,230 -> 500,677,
  2027-01-01).
- **Interpreter** (`Environment`, beside `read-byte`): the `PackedBuffer` record views the value
  as (width, size); an `InputStream`/`OutputStream` table entry or a standard-stream designator is
  handled. `readNBytes` + `ByteBuffer.order(LITTLE_ENDIAN)`, one bulk `get`/`put` into the
  width's own array at every width (a `LispIntVector` is a `byte[]`/`short[]`/`int[]` since
  2026-09-26, no element loop); a stdout write updates `atLineStart`.
- **JVM** `JvmIoRuntimeBuilder.buildSeqPacked` -> `_readSeqPacked` / `_writeSeqPacked`, called by
  `JvmSequencePackedCompiler`. Buffer is a `float[]`/`double[]` with the `[rank, dims..., data...]`
  header (data offset `1 + rank`), an octet vector's bare `byte[]` (one bulk transfer, offset 0),
  a quantized matrix's holder (its array past the header, one transfer), or a `long[]` with its
  width header (offset 1, an element loop). Helpers are
  minted only when the program has both a packed buffer and a `read-sequence`/`write-sequence`
  (`usesPackedSequenceIo` in `JvmLispCompiler`, threaded into `Ctx`); otherwise the primitives
  compile to `aconst_null`.
- **wasm-GC / `--component`** `WasmPackedIoRuntimeBuilder` -> `_read_packed` / `_write_packed`,
  indices `FUNC_READ_PACKED`/`FUNC_WRITE_PACKED` appended after `FUNC_PATH_DIRFD` (no index
  shifts), signature `TYPE_CALLABLE_BASE + 3`, called by `WasmSequencePackedCompiler`. Buffer is a
  `TYPE_FARRAY` (under `--simd` a `TYPE_VBLOCK` through `_v_set`/`_v_get`) or a bare
  `TYPE_I8ARR`/`TYPE_I16ARR`/`TYPE_I32ARR`; stream is an i31 fd. Elements stage through
  a 64 KiB `CHUNK_BYTES` reserved at `HEAP_PTR` and popped after (the `_open` discipline -- the
  component adapter may `cabi_realloc` there); short `fd_read`/`fd_write` are refilled/drained to
  completion. `--no-gc` has no streams.
- **A WIDE element stream declines too** (`.todo/919`): the packed arm moves raw octets, so an
  `(unsigned-byte 16)` stream read into a `(unsigned-byte 8)` buffer must go element by element.
  Interpreter: the primitive answers nil for a wide handle; compile paths: the expansion's packed
  call is guarded by `%wide-width` when the program opens a wide stream (`read-load-streams.md`).
- A socket is handled for a READ into an octet vector (interpreter `SocketSupport.readFully`,
  JVM `_sockReadSeq`) and declines otherwise; the WASM targets never reach the primitive, their
  `read-sequence` on a socket is rewritten onto the socket dispatch ([tcp-sockets.md](tcp-sockets.md),
  "What has come, in one read").

## Bulk f16/bf16 bit widening
- `rontolisp:widen-float-bits` / `narrow-float-bits` (`eval/FloatBitsWidening`): an f16/bf16
  checkpoint is read as `(unsigned-byte 16)` bits through the bulk path above, then widened into
  an existing `#f`/`#d` array chunk by chunk, not held as its own array type.
- **Chunk size 1 Mi elements (2^20) -- a memory requirement, not style.** The JVM backs an
  `(unsigned-byte 16)` vector with `long[]` (`.kb/packed-integer-vectors.md`), so a whole
  1.1B-element checkpoint's bits cost 8.8 GB of staging + 4.4 GB destination there (2.2 GB of
  staging on the interpreter, whose `LispIntVector` is a `short[]` at that width since
  2026-09-26). `dst`/`:start` exist so a caller writes successive offsets of one destination.
  GGUF/safetensors readers MUST chunk.
- **Deliberately a plain scalar loop, not `jdk.incubator.vector`**: the JVM's `long[]` backing
  has no `ShortVector.fromArray`/`convertShape(S2I)` path; re-open only if a caller measures itself
  bandwidth-bound here. Correctness pinned against
  `Float.floatToFloat16`/`float16ToFloat` over all 65536 f16 bit patterns. The WASM encode
  (`WasmFloat16Compiler.emitFloat16Encode`) is IEEE 754's binary32 -> binary16 conversion
  written from the two formats (2026-11-18): at most 2^-25 a zero, 2^16 and up an infinity,
  else the 24-bit significand shifted down by 13 plus one per exponent below 2^-14, rounded
  to nearest even, and ADDED to the exponent field so a carry lands on the next exponent. A
  NaN's payload is what a JDK answers (quiet, the payload's top ten bits). The same
  arithmetic in Java agreed with `Float.floatToFloat16` on all 2^32 inputs; the emitted code
  is pinned by `WasmLispCompilerIntegrationTest#float16BitsRoundsEveryRegimeAsFloatToFloat16Does`
  (random patterns and every kind of tie; no NaN, whose sign wasm leaves to the engine).

## Tests
ci-spec `read-sequence-and-write-sequence-over-packed-buffers-move-raw-little-endian-elements`;
`readWriteSequencePackedBuffers*` in `LispEvaluatorTest` / `JvmLispCompilerTest` /
`WasmLispCompilerIntegrationTest`; `float16-bits`/`widen-float-bits` tests.
