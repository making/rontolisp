# Bulk character I/O: `read-sequence` into a string

**Invariant: `(read-sequence buf stream)` with a CHARACTER buffer -- a `make-string` result
or any rank-1 `:element-type 'character` array -- moves a BLOCK of storage units per host read
on all four backends, never one read per character. Reading a file into a string costs about
what reading the same file as BYTES costs; it may not cost a microsecond per character.** A
cost invariant with an exact behavioral contract: the block arm must answer, element for
element, what the per-character loop answered -- one code point per slot whatever its encoded
width, a sequence split by the end of a block completed rather than lost, `:start`/`:end`
honoured, and the stream left exactly where the last character ended.

The character sibling of `.kb/binary-sequence-io.md`, and the last mechanism between a
program and its text: the ACCUMULATE was fixed first (`.kb/string-accumulate-cost.md`,
`.todo/704`), and what was left of `uiop:read-file-string` was this
(`.todo/721`).

## The seam: one expansion, one declining primitive per backend
- `LispMacroExpander.expandReadSequence` (shared by all three front ends) calls
  `(%read-sequence-chars seq stream start end)` inside the same `or` the packed primitive
  sits in, AFTER it: the primitive answers the fill position, or **NIL = declined**, and the
  `or` falls through to the `read-char` loop. `LispNames.READ_SEQUENCE_CHARS`, in
  `PackageRegistry.CL_INTERNALS`. The BYTE-ONLY expansion (`compiler.SequenceIoNarrowing`)
  omits the call entirely -- no character buffer can reach such a site.
- **Never overshoots, by construction**: each round asks for exactly as many storage units
  (UTF-16 units on the JVM and the interpreter, BYTES on wasm) as there are code points still
  wanted. A code point is one unit or two (one byte to four), so N units hold at most N of
  them, and the buffer fills before the units run out only when every one of them was a code
  point of its own. No `fd_seek` and no shared buffer is needed -- which is what makes the
  same design fit all three backends and both WASM targets. The one byte wasm can read past
  what it consumes is the byte that shows the last sequence malformed ("Malformed input"
  below); it goes into the fd's byte pushback.
- **A sequence split by the end of a block** is completed rather than dropped: one more read
  behind a `mark(1)` on the JVM and the interpreter (a high half followed by anything else is
  its own character and the unit after it is put back, exactly as `read-char` does); on wasm
  a follow-up `fd_read` of ONE byte at a time into the block's four spare bytes, until the
  sequence is complete, malformed, or cut short by end of file (one U+FFFD).
- **Interpreter** (`Environment`, beside `%read-sequence-packed`): `Environment.readCodePoints`
  over the `BufferedReader` table entry (a file OR a string input stream) or the
  standard-stream designator, storing through `LispString.setCharAt`. A Gray instance, a
  socket, a served request body, a binary stream, a source literal and any non-string buffer
  decline.
- **JVM** `JvmIoRuntimeBuilder.buildReadSeqChars` -> `_readSeqChars`, called by
  `JvmSequenceCharsCompiler`. The buffer is the mutable character vector -- an `ArrayList`
  whose slot 0 is the LENGTH-4 header and whose elements follow from slot 1
  (`.kb/adjustable-arrays.md`) -- and each element is stored as `int[1]{cp}`, the runtime
  CHARACTER. Minted only when the program mentions `read-sequence` (`usesCharSequenceIo` in
  `JvmLispCompiler`, threaded into `Ctx`); otherwise the primitive compiles to
  `aconst_null`.
- **wasm-GC / `--component`** `WasmCharIoRuntimeBuilder` -> `_read_seq_chars`, index
  `FUNC_READ_SEQ_CHARS` appended after `FUNC_RENAME_FILE` (it becomes `FX_FUNC_LAST`; no index
  above shifts), signature `TYPE_CALLABLE_BASE + 3`, called by `WasmSequenceCharsCompiler`.
  The buffer test is one `_charvec_p` call -- the marker invariant keeps its single owner --
  plus "the data slot is the element array" (a string view and a displaced view decline) and
  "rank 1". Bytes stage through a 64 KiB block plus four spare bytes reserved at `HEAP_PTR`
  and popped after (the `_open` discipline). Bytes the fd's pushback holds (a peek's, or a
  byte read past a malformed sequence) are read first, a character at a time through
  `_read_char`, which takes them before the fd. A negative i31
  (a string input stream) declines, so `with-input-from-string` keeps the element loop there.
  A program with no `read-sequence` gets a declining STUB body.
- **A range outside the buffer DECLINES rather than trapping** on every backend, so the loop
  signals exactly the error it always did.

## Malformed input
**Every character stream over a file, a socket or standard input decodes malformed UTF-8 by
Java's rule on all four backends**: a byte that leads no sequence (`80..C1`, `F5..FF`) is
one U+FFFD; a sequence a byte outside its continuation range interrupts is one U+FFFD for
the bytes before that byte, which then starts the next character; a sequence end of file cuts
short is one U+FFFD; the second byte is `A0..BF` after `E0`, `90..BF` after `F0`, `80..8F`
after `F4`; and a complete three-byte surrogate encoding (`ED A0..BF xx`) is ONE U+FFFD. The
last rule is Java's, not the Unicode recommended practice (which narrows `ED`'s second byte to
`80..9F`, making `ED A0 80` three U+FFFDs) -- chosen because the JVM backend's plain
`FileReader` and the Clojure oracle's `slurp`/`reader` answer it. `octets-to-string` keeps its
own lenient rule (`.kb/characters-code-points.md`).

Checked 2026-10-08/09, the bytes `41 E9 42 FF`: interpreter and JVM `(65 65533 66 65533)`,
both WASM legs `(65 37055)` (the lead byte took whatever followed it, unchecked). The item's
premise that the interpreter already answered Java's rule was half true:
`runtime/RontoCharFileReader` (the interpreter's `open`, and the JVM's in a program naming
`file-position`) narrowed `ED` like the Unicode practice, so `ED A0 80` was three U+FFFDs
there and one on the JVM's `FileReader`; and `runtime/RontoIoFileStream` (`:io`, interpreter
and JVM) took continuation bytes unchecked like wasm. Both now decode by the rule above.

- **wasm: one decoder, `WasmUtf8StreamDecoder.emitDecode`**, a byte at a time over a fetch
  callback: `_read_char` and `_peek_char` fetch through `emitNextByte` (the fd's pushback,
  else one `fd_read`), `_read_seq_chars` from its block. `_read_line` is a `_read_char` loop
  that re-encodes each character, so a line is a well-formed string. String input streams keep
  the lenient decoder: their bytes are a string's own encoding.
- **The fd byte pushback replaced peek-char's code-point slot**: `PUSHBACK_KEY_ADDR` holds
  `(fd + 1) << 3 | count` (0 = empty), `PUSHBACK_BYTES_ADDR` 1..4 bytes, the front in the low
  byte. Writers: a decode pushes back the byte that interrupted a sequence; a peek pushes back
  EVERY byte it took (at most four: a three-byte prefix and the interrupting byte), so the next
  read decodes the same bytes to the same character. `file-position` subtracts the count
  (exact now, where the slot subtracted the parked code point's UTF-8 length -- wrong after a
  U+FFFD); a seek and a `close` drop it. ONE descriptor at a time: a push for another fd
  replaces the bytes, the trade the code-point slot already made (interleaved reads of two
  malformed streams can lose one byte there).

## The standard input's buffer (wasm)
**Invariant: every runtime reader of a WASI descriptor reaches `fd_read` through ONE function,
`_fd_read` (`WasmStdinBufferRuntimeBuilder`, `FUNC_FD_READ_BUFFERED`), which serves fd 0 out of
one 8 KiB buffer and passes every other descriptor through. A refill is ONE host read asking for
the whole buffer and taking what the host has, so a program reading a line from a terminal or a
pipe waits for that line and no more.** Readers: `emitNextByte` (`_read_char`, `_peek_char`,
`_read_line`), `_read_seq_chars`, `read-byte`, the packed `read-sequence`; since they share it,
mixing them on stdin keeps the input's order. A read of 8 KiB or more finding the buffer empty
goes to the host directly. `load`'s whole-file read keeps the raw import (never fd 0).
- **The buffer is a region the layout reserves** (`stdinBufferBase`, above the literal staging
  block: position and end cells, then the bytes), only for a program naming a reader
  (`STANDARD_INPUT_READERS`) or resolving names at run time; otherwise `_fd_read` is `fd_read`
  itself and no address moves. The gate decides speed only: every reader takes the same
  `_fd_read` either way. A program reading nothing shakes `_fd_read` out and is byte-identical
  (measured: `(print (+ 1 2))`, a `format` / hash-table program, a Java hello, both targets).
  A reading program grows by ~225 B.
- **Trap: not the bump heap.** A refill staged at `HEAP_PTR` (reserve, read, pop) writes over the
  line `_read_line` builds above `HEAP_PTR` WITHOUT reserving it (`LENGTH: ... is not of type
  SEQUENCE`).
- Files stay one byte a host call: their descriptor offset is `file-position`'s answer and a file
  read costs ~0.25 us a byte on both targets (1 MB of `read-line`: 0.29 s P1, 0.30 s component),
  where the component's standard input cost 20 us a byte.
- Numbers (2026-11-30, wasmtime 51, 10 MB of lines, s, before -> after; JVM class for scale):
  `read-char` loop P1 4.34 -> 0.40, component ~204 (20.4 s a MB) -> 0.62; `read-line` loop P1 4.54
  -> 0.54, component ~232 -> 0.93; Java `InputStreamReader.read()` P1 5.68 -> 0.93, component ->
  1.09 (JVM 0.43); Java `BufferedReader.readLine` P1 5.73 -> 1.29, component -> 1.52 (JVM 1.09);
  `read-sequence` into a 64 KiB string unchanged 0.67. Before, a P1 `read-line` of 6 bytes made 7
  `fd_read` calls (`WASMTIME_LOG=wasmtime_wasi=trace`).
- Pinned by `WasmLispCompilerIntegrationTest#theStandardInputIsReadABlockAtATimeAndALineNoFurther`
  (the readers mixed in order, a line answered through a FIFO before the next is written on both
  targets, and 20,000 bytes in at most 8 traced host reads on P1).

## The numbers
Checked 2026-09-12 (JDK 25, wasmtime 47, Linux x64) on a large UTF-8 file: the block-decoding
rewrite took the character read from microseconds per character to tens of nanoseconds on the
interpreter and wasm-GC, and the JVM arm improved by a smaller factor, and
**`uiop:read-file-string` is at parity with the byte detour on all three** -- the
`--component` leg shares the Preview 1 read path. What is left in `read-file-string` above the
raw read is the `with-output-to-string` accumulate it is built out of, and on the interpreter
that is most of the remaining time.

**The JVM's premise was different and is worth remembering**: its character arm was never
microseconds per character -- a `BufferedReader.read()` plus a boxed store is
hundreds of nanoseconds -- so the gap there was small to begin with, and most of what remains
after the fix is the accumulate. The block arm still paid for itself on that leg.

**The remaining accumulate does not shrink further at the Lisp level**: `.todo/786` tried
replacing the `with-output-to-string` accumulate with a `make-string` buffer that doubles,
to cut three character-touches to two, and measured it SLOWER on every backend it could
test -- `make-string`'s mandatory `:initial-element` fill costs more than the touch it was
meant to save. Numbers and why: `.kb/string-accumulate-cost.md`, "The 'sized-once'
alternative is not a win".

## Tests
ci-spec `read-sequence-over-a-file-decodes-a-block-of-characters-at-a-time` (all four
backends: the non-BMP character sits ON the block boundary of every one of them);
ci-spec `file-character-streams-decode-malformed-utf-8-as-the-jvm-does` (all four: read-line,
read-char, peek-char, read-sequence completing past its block, file-position, `:io`);
`MalformedUtf8FileDecodingTest` (both runtime decoders against `InputStreamReader`, every
sequence of up to three boundary bytes); `WasmLispCompilerIntegrationTest`
`#fileCharacterStreamsDecodeMalformedUtf8AsTheJvmDoes` and
`#everyBoundaryByteTripleDecodesAsJavasDecoderOnEveryCharacterRead` (every triple run
together, 65,856 bytes, through the five read paths on both wasm targets);
`readSequenceOverACharacterBufferDecodesABlockAtATime` in `LispEvaluatorTest` /
`JvmLispCompilerTest` / `WasmLispCompilerIntegrationTest`, which also pin the COST
invariant by protocol state instead of a clock: a direct `(%read-sequence-chars (make-string 2)
in 0 nil)` over a file stream answers `2` (a decline answers NIL), and on the JVM a
`read-sequence` in a defun compiles to exactly one `_readSeqChars` call (the shared
expansion carries the arm). Neither catches a block arm that engages but reads one unit per
host call; that is left to review.

**The wall-clock cost pins were removed 2026-10-23.** `evalReadSequenceIntoAString...`,
`compileReadSequenceIntoAString...` and the wasm `readSequenceIntoAString...` bounded the
string leg by `500 + 6 * bytes` ms. Measured 2026-10-23 (local Mac, compiled class): JVM block
arm 16 ms, the per-character `read-char` loop 56 ms; interpreter 12 ms against 473 ms. Both
loops stay under the bound's 500 ms floor, so neither pin could fail on the regression it
named. The JVM
pin failed CI 22 times between 2026-10-07 and 2026-10-23 (string leg 507-938 ms against a
0-13 ms byte leg, i.e. a ~500 ms absolute budget on a loaded 4-vCPU runner with methods
CONCURRENT) with no product change; the wasm pin had flaked before its 2026-09-24 pooling.

Related: `.kb/binary-sequence-io.md`, `.kb/string-accumulate-cost.md`,
`.kb/string-index-cost.md`, `.kb/read-load-streams.md`, `.kb/adjustable-arrays.md`.
