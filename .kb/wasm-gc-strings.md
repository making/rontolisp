# WASM GC backend: strings as wasm-GC byte arrays

Scope: the **GC WASM backend only** (`codegen.wasm`). Invariant: a string's BYTES live on the
wasm-GC heap (reclaimable), not in a linear-memory bump heap that only grew.

## Representation

```
TYPE_STRING (rec-group type 4) = struct { i32 id, i32 len, (ref null eq) data,
                                          (mut i32) ci, (mut i32) cb, (mut i32) cc,
                                          (mut i32) hash }
$str_bytes  (fixed type 36)    = (array (mut i8))          -- subtype of eq
```

- **id**: canonical identity compared with `i32.eq` -- the stable intern offset for a name, a
  counter for a runtime string (disjoint ranges: "HEAP_PTR is a stack pointer"). **len**: BYTE
  length, > the character count on non-ASCII.
- **data** holds the SAME quote-framed bytes linear memory held (`"foo"` is 5 bytes, a symbol bare,
  a keyword leading `:`), so `linear[id + i]` == `array[i]`. Discriminator
  `array.get_u data 0 == 0x22` (string) / `0x3A` (keyword); readers `ref.cast $str_bytes` first
  (`WasmEmitHelper.emitStrBytesArray`). Content is UTF-8 (`_charvec_to_str` normalizes).
- **ci / cb / cc**: the character-index cursor ("character `ci` starts at byte `cb`", seeded
  `(0, 1)`) and the character count (`-1` until counted) that keep scans linear rather than
  quadratic ([[string-index-cost]]). Every `struct.new` for TYPE_STRING pushes the seed through
  `WasmStringRuntimeBuilder.emitSeedCursor`.
- **hash** (`STRING_HASH_FIELD`, 2026-11-16): what `_hash` folded the bytes to the first time the
  string keyed a table or was asked its `%string-hash`, 0 before -- and for a string whose bytes
  fold to 0, folded again. The bytes never change, so it cannot go stale; a seventh i32 is no heap
  on wasmtime's 16-byte rounding (`.kb/wasm-gc-object-size.md`). `.kb/hash-tables.md`,
  "Representation".

## Character accessors
`FUNC_STR_CHAR_COUNT` (every `(length s)`), `FUNC_STR_CHAR_AT` (`(aref TYPE_STRING i)` directly;
`(char s i)`/`(schar s i)` go through `_str_char_ref`, which reads a mutable character vector's
ELEMENT via `_charvec_p` -> `_arr_get` without rendering it), `FUNC_STR_CHAR_BYTE_OFFSET`
(answers `len - 1`, the closing quote, at/past the count so subseq's end walk lands on the
terminator), `FUNC_TO_MUT_STR` (the flipped producers' mutable-result wrap,
`.kb/string-write-runtime.md`, emitted only when `Ctx.mutableStringProducers` says so). Neither
offset helper walks from byte 0.

**Per-character case fold is table-driven, not ASCII shifting**: `_char_upcase`/`_char_downcase`
(`WasmCaseFoldRuntimeBuilder`, `TYPE_LOOKUP = (i32) -> i32`) binary-search a compressed
`(from:u32, to:u32, delta:i32)` table in static data (~16 KB at Unicode 15: 690 upper, 674 lower
ranges) generated from `Character.toUpperCase(int)`, so WASM matches the other backends on every
Unicode letter ([[characters-code-points]]). Byte-level ASCII fold and equality stay correct
under UTF-8. **A string counted at its bytes is folded as bytes** (`emitSingleByteCaseConvert`,
2026-11-16, the head of `_string_upcase` / `_string_downcase`): every character is ASCII then, so
a letter of the other case moves by 32 into a new array and the answer keeps the count; any other
string takes the code-point core, which renders through the linear scratch and `_str_fresh`. ci-spec
`string-case-ops-full-unicode`.

## A literal is one object
A literal a function body names -- a string, a symbol, a keyword -- is a global: one
`(mut (ref null eq))` a literal (`QuoteGlobals.literalGlobal`, by offset and length), which
`_lit_init` fills before anything else runs, and a site is `global.get` (2026-11-16). Until then
a site called `_str_lit (off, len)`, a table of 1,024 slots direct-mapped by the offset: 17
instructions and a call where it was a byte loop and two allocations (2026-11-05: 34 such
evaluations were 44% of what a Proxy-Wasm filter ran per exchange, `.kb/proxy-wasm-sdk.md`),
and still 9% of a Starlark program's samples -- `:none` a method answers, `:%unset` for each
argument a call leaves out, a string argument (`.kb/starlark-frontend.md`, "A literal is a
global"). Measured first on the module edited as text, as the item asked: 1.67 -> 1.54 s.

- **Nothing can tell.** Nothing writes a `$str_bytes` in place (every `array.set` and `array.copy` into
  one is onto an array made in that function), a literal is never written (`.kb/string-write-runtime.md`),
  `eq` already compared ids, and the mutable fields are the cursor and the hash, caches of the same
  bytes. So a second evaluation also starts from the cursor the first left.
- **`_lit_init` is the module's start function** (`WasmBulkRuntimeBuilder.LIT_INIT`, its body
  `QuoteGlobals.literalInitBodies`): `i32.const off; i32.const len; call _str_lit; global.set g` a
  literal, `_str_lit` now `_str_build` and a count (`_str_build` itself at `--optimize=size`). The
  engine runs it at instantiation, behind the data segments and before any export -- a component's
  `--invoke`d export runs no `run`, and a reactor's host may call an export before `_initialize`, so
  neither is where a literal can be made. Its type is `() -> ()`: `TYPE_START`, but where that is
  `run`'s `() -> i32` (a plain component), where one is appended last of all (`voidTypeIndex`).
  A `--component --no-wasi` reactor's start section named `_start`; it names `_lit_init` now, which
  calls `_start` behind the literals.
- **A top-level form takes `_str_build`**, as it mostly runs once (`Ctx.topLevel`), a top-level loop
  too, **and so does a form that signals** (`error`, `cerror`, `warn`, `signal`: `Ctx.signalling`,
  `WasmExprCompiler.compileSignalling`): a message is named once, on the way out of the fast path,
  and costs its site what it always did. A literal first met after the bodies are compiled
  (`sealLiterals`) is built at its site too. A module whose literals are all there has no global and
  no start section: `hello_world` is as it was but for the hash field's seed (490 -> 494 bytes).
- **The shake takes a dead literal whole.** `WasmWriteOnlyGlobals` makes a `drop` of the store into
  a global no reachable body reads; `WasmPeephole` takes `call F; drop` of a pure producer as one
  `drop` a parameter (`_str_build` and `_str_lit` join `_t_sym` in `peepholePureNonNullCalls`), which
  the constants in front collapse into; the shaker drops the global, the bytes nobody cites any more,
  and a start function with nothing left in it together with its section
  (`WasmTreeShaker.dropUnreachable`, `emptyStart`). `--optimize=off` builds them all.
- **A literal read in one place that runs once, or on the way to a trap or a throw, is built
  there** (`am.ik.wasm.WasmColdLiterals`, behind the fold and in front of `WasmWriteOnlyGlobals`,
  which takes the global): some 6 bytes a literal, at every level that shakes. Which places those
  are says `WasmColdCode`, to the cold code's runs too
  ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A run of
  instructions, once"):
  - On the way to a throw: no path from the place leaves the arm it stands in by its end, a branch
    or a return. A throw that lands in the same function is no such path, so a literal on it is
    built each time.
  - Behind one: what stands behind a frame only catches leave (spring-di's default module -933 B).
  - Once: an arm that fills the global it found null (every quoted constant's build is one),
    `_start`, and what initializes a Java program's classes, known by name
    (`LispNames.isJavaInitialization`): `main` and a class's initializers run through function
    values, so no call shows it.
  - A function every call of which is such a place, or stands outside the loops of one that runs
    once, is as cold; one that is exported, named by a value or calls itself is not.
  - 2026-12-25, raw / gzip -9. `--optimize=size`: spring-di 1,176,433 / 641,198 -> 1,161,245 /
    645,401 (2,372 of the 4,013 literals it reads once), hello-mvcfn 221,356 / 112,746 ->
    219,161 / 113,061, hello-servlet 189,316 / 94,424 -> 188,167 / 94,569, hello-clack 414,189 /
    189,957 -> 409,548 / 189,866, hello-tiny-routes 431,371 / 197,664 -> 426,316 / 198,022,
    httpbin-clack 421,244 / 193,001 -> 416,629 / 193,204, httpbin 105,529 / 51,168 -> 104,345 /
    50,818, hello-ningle 879,418 / 380,021 -> 867,822 / 381,098, httpbin-ningle 887,883 / 384,241
    -> 876,469 / 384,751, zlib 55,070 / 26,706 -> 54,739 / 26,698; `hello_world` and `pi_approx`
    the same bytes.
    190 ci-spec cases at the default level 17,741,159 / 5,823,063 -> 17,649,008 / 5,799,007, none
    larger. The pass over spring-di's module, 64 cores under load: 2.2 s in a fresh JVM, 0.3-0.6 s
    warm.
  - Left as they are: a literal read once in a loop or a function that may run again (1,641 in
    spring-di), whose build each time is what the globals are there to save. Not done: a literal
    built at its site reading the global another place keeps, hello-mvcfn -366 and httpbin -127 but
    hello-clack +669, whose top-level chunks then share fewer runs.
  - Pin: `WasmColdLiteralsTest`.
- **The type fold is told the global is never null** (`WasmRefTypeFolder.fold(module,
  assignedAtStart)`, `QuoteGlobals.isLiteralGlobal`): a literal's declared null reaches nobody, so
  its set is the string `_lit_init` stored. Without it every literal read was "a string or nil" and
  the tests `_str_lit`'s result type had decided stayed (`bench-report/programs/string.lisp` +606
  bytes, `SEARCH` alone +401).
- **The bytes**: a site is 2-3 bytes where it was 7, a literal 5 of global and 9-10 of `_lit_init`,
  so a literal named at four sites or more is smaller and one named once -- most are: 112 of the 125
  in `examples/proxy-wasm/gateway.lisp` -- 10 larger. With every change of the day
  (`.kb/starlark-frontend.md`, "A literal is a global"): `gateway.lisp` 86,521 -> 87,690
  (`--optimize=size` 70,185 -> 71,313), `sdk-examples/http_headers.lisp` at size 7,280 -> 7,348,
  `size-report/programs/zlib` 155,109 -> 155,053, `bench-report/programs/string.lisp` 25,380 ->
  25,509, `sort.lisp` 21,748 -> 21,686, `clos.lisp` 8,020 -> 7,994, `hash.lisp` 10,568 -> 10,572.
- **Every literal a function names is built at start and stays live**, where the table held the
  last 1,024 evaluated: some 100 ns and 80 bytes of heap a literal, once. The ci-spec corpus as
  one module names 11,500 (115 KB of `_lit_init`, 15.4 MB of module).
- **`_lit_init` goes on in up to eight functions** (`LIT_INIT_MORE`, `LITERALS_PER_PART` = 16,384
  literals, some 160 KB a body, each part calling the next): `CiSpecE2eTest` refuses a module
  with a body over 256 KB (`.kb/wasm-function-body-size.md`), and the corpus was at 45% of it in
  one body. Not for the engine's sake: `wasmtime compile` of a start function over 100,000
  literals is 2.1 s and 449 MB, linear from 0.22 s and 68 MB over 12,000.
- **A literal is read from a table** (`am.ik.wasm.WasmLiteralTable`, in `shakeCore` in front of the
  data pack: after the shake, which takes a dead literal whole and cannot read a table). The start function's
  leading run of `i32.const off; i32.const len; call _str_lit|_str_build; global.set g`, and the run
  of each part it hands over to by a call nothing else names, becomes `call N; global.set g`; `N`
  decodes the next pair from a passive data segment the start function first makes an `(array i8)`
  of (`array.new_data`; nulled and `data.drop`ped behind the last literal). The builds are pure and
  the globals distinct, so the pairs go by offset: `len << 1 | (gap != 0)`, then the gap, ULEB128.
  A literal overlapping the one before (`StringTable.addTailOf`'s shared tail) keeps its four
  instructions. Answered only where the module is smaller: a few dozen literals and up.
  A pass behind it reads a body that names a segment (`array.new_data`, `data.drop`) through
  `WasmSections`' reader of a finished module alone; the shake would not renumber the index.
- **Its numbers** (2026-12-02): spring-di's start function was 101,138 bytes of literals, 8,860 at
  11.4 (offset 4.2, length 2.3, call 2, `global.set` 3); now 6 a literal and 1.5 of table (13,079).
  Preview 1 module 6,624,543 -> 6,589,810. `wasmtime run -C cache=n -C parallel-compilation=n`:
  21.26 -> 21.13 s, median of five, within noise. 17,000 literals in two parts 733,980 -> 649,934;
  zlib `--optimize` 147,826 -> 147,041; `targets.star` 215,752 -> 215,102; `gateway.lisp`
  `--no-wasi --optimize=size` 71,728 -> 71,529. The bench-report programs, `hello_world`,
  `pi_approx` and `dom_reactor` byte-identical.
- **At the size levels the literals are elements of one array** (`am.ik.wasm.WasmLiteralArray`,
  `WasmLiteralTable.rewrite(module, builders, smallest)`, 2026-12-30): a read is `i32.const i; call R`,
  `R` the array's one reader, and the start function fills the array in a loop over the passive
  segment, which holds a literal's length and gap alone. A global of its own costs a literal 9 B of
  declaration and store (27,505 + 27,402 B in spring-di) before its first read, and most are read
  once: an array read inline (7 to 9 B a place) had counted 20 KB worse there, behind a call it
  is 4. A read is a call: Macro on wasmtime 51, 3.71 -> 3.75 s of CPU, which is why the speed
  levels keep the globals.
  - **A literal `WasmColdLiterals` moved to its site is an element too**: `i32.const i` is shorter
    than its offset and length. It is built at start then, at these levels alone (spring-di's whole
    run 0.110 s of CPU before and after).
  - **One byte names 128 elements**, -64 to 63: element 0 is the place in the array the most reads
    are within reach of (`base`).
  - **It runs in front of the data pack, the index order and the outliner**, so that they see one
    shape for every literal, and `WasmLiteralArray.settle`, behind `WasmFrameParams`, gives a global
    back to each literal the finished module still names in so many places that its reads pay for the
    declaration and the store: which ones is known only once the runs that hold a read are functions.
  - **The array is weighed against the table as the passes behind leave it** (2027-01-01). Its reader has a
    one-byte index (`WasmLiteralArray.shortened`): `WasmIndexOrder` gives one to the function most places
    name, and as the pass adds it, it is the last, two bytes from 128 functions on. And where one instruction
    stands behind the reads of more than five places, each further one is 2 B less (`shared`): `WasmOutliner`
    puts the reader's call into the function they share. Of 1,059 reads the array had counted 3 B more than
    the table and finished 1,494 B smaller. Against the finished sizes of 29 modules near the break-even the
    estimate is off by 132 B (root mean square), 444 with the index alone, 316 with each literal counted once;
    it never took the array wrongly, and kept the table in five that lose 33 B at most. Ordering both modules'
    indices to weigh them decides as the one-byte index does in all 232 decisions of the corpus. Turned: 6 of
    the examples' 181 (-1,617 B), 19 of the corpus's 232 (-12,491 B, gzip -3,551), each smaller, and
    spring-boot-webmvc's Worker (11,472 reads; the table had been kept for 650 B), 2,496,632 -> 2,471,705 B.
  - A literal whose global something else writes keeps the global, stored from the array; one that
    overlaps the literal in front of it is built as before.
  - **A literal tells its own length** (2026-12-31, `WasmLiteralArray.Shape`): a text is framed in double quotes, so of
    the ones with no quote inside that stand one behind another the table has their count alone, and the loop looks for
    each one's end; the others (a symbol's bare name, a text with a quote in it, one of 1,024 bytes or more) keep their
    length. The loop is some 60 B longer, so the shape of fewer bytes is taken: from some 60 literals. spring-di's table,
    which no pack takes, 5,454 -> 634 B of 4,739 literals.
  - **In the order of their characters they pack better, and not in every program** (2026-12-31, not built): spring-di's
    4,695 literals below 200 bytes (144,703 B) in one block behind the rest are 2,184 B less of the packed memory, as
    they lie in that block 395 B; by length, then characters, the same as they are (168,760 for 168,508), a list of how
    many there are of each length 435 B. A break in the block is some 8 B, a hole left in the rest 14 B. Interned in
    that order in front of the code (`WasmLispCompiler`, pass 2) nothing has to be moved, but a text whose code is
    dropped leaves a hole among the others: spring-di -1,451 B (gzip +135), JMustache's `Shelf` -85, hello-servlet's
    Worker -35, but hello-clack's +112, `jzlib` +40, the shop +16. Moved behind the shake into the room they leave, the
    texts only literals cite: spring-di 906,478 / 539,961 -> 905,768 / 541,053, the shop 50,593 / 27,349 -> 50,563 /
    27,318, the room 112 pieces. gzip grows, for the numbers the bodies read their literals by no longer rise with the
    code.
  - spring-di 1,017,582 / 614,311 -> 987,815 / 606,178, hello-ningle's Worker 490,063 / 246,407 ->
    469,193 / 240,462, hello-clack's 144,116 / 80,065 -> 139,560 / 78,185.
- Pin: `WasmLiteralTableTest` (a run across two functions, an overlapping literal, the gate; the array,
  a held literal, one built at its site, the texts that tell their lengths, `settle`);
  `WasmTreeShakerCorpusTest` (the corpus module carries it and validates).
- Pin: `WasmLispCompilerIntegrationTest.aLiteralIsOneObjectAndAPieceOfAStringIsNoByteLoop` (fuel over
  10,000 rounds); ci-spec `eql-of-a-literal-and-a-literal-evaluated-twice` (a literal in a function
  and in a form that signals); `WasmTreeShakerTest` (`dropsStringsOnlyDeadBodiesInterned`, the empty
  start function), `WasmPeepholeTest` (a vouched call with an argument), `WasmRefTypeFolderTest`
  (`aGlobalTheStartFunctionAssignsIsNeverWhatItWasDeclaredWith`).

**A piece of a string is no byte loop either** (same pin). `_string_concat` is `array.new_default` and two
`array.copy`s, where it wrote both operands to the linear scratch and `_str_fresh` read them back: 57.9 M
against 740 M. `_princ_to_str` of an immutable string answers it (17.2 M against 430 M): the public
`princ-to-string` copies it in the wrap, and a piece is only ever concatenated. `_str_from_mem` builds its array directly,
at 14 instructions per byte where the scratch made it 35, and every string consumer's `_charvec_to_str` opens with
`ref.test TYPE_CELL`, 6 where it was 18.

**The host boundary copies eight bytes a round** where the level allows a speed-for-size trade
(not `--optimize=size`): `_str_from_mem` (`emitCopyFromMemoryWords`, every `:string` result, so
proxy-wasm's `get-buffer`) and `_str_to_mem` (every `:string` argument, so `set-buffer`), each
load's or store's offset its immediate. Measured 2026-11-06 on Endive over an 8 KiB body: 16 and
14 instructions a byte, 9 and 8.7; about 120 bytes each. `_str_build` and `_str_fresh` keep the
byte loop: what they copy is short, and every module carries them.

## A string is counted where its builder knows the count (2026-11-16)
`(length s)` walks the bytes of a string nobody counted (`_str_char_count`, eight
instructions a byte, then kept in `cc`), and a string built in a loop is a new one every
round: the count was 8% of a Starlark program of `"item" + str(i)` and `len`
(`.kb/starlark-frontend.md`, "Where the time is").

- `emitCountedRuntimeString` is `emitRuntimeString` with the count: `cc` is stored, and when
  it is the content's byte length -- every character one byte -- the cursor starts on the
  closing quote, where `cb == ci + 1` answers every index at once
  (`buildStrCharByteOffsetBody`). A count of -1 is the seed `(0, 1, -1)`.
- **A fixnum's text** (`WasmRuntimeBuilder.emitFixnumText`, the head of `_princ_to_str` and
  `_prin1_to_str`): the digits written straight into a `$str_bytes`, counted first, then
  from the last one back. The general path renders through the capture mode into the
  linear scratch and `_str_fresh` copies the bytes out one a round: 25% of that program.
- **`_string_concat`** adds its operands' counts when both have one.
- **A literal is counted when `_str_lit` builds it** (`buildStrLitBody`, the speed levels):
  once per object, and a literal is an operand of most concatenations. Not in `_str_build`:
  a module of top-level literals alone would carry `_str_char_count` for nothing.
- **A slice** (`_subseq`'s string arm, the trim family: `emitBuildCore`) is `array.new_default`
  and the bytes from one GC array to the other -- a loop up to sixteen, `array.copy` past
  them (a call into the engine costs more than the loop does for a few) -- with the count
  the bounds give (`end - start`; a trim leaves it to `length`). It went through the linear
  scratch and `_str_fresh` before, two byte loops whatever the length. The loop against
  `array.copy` was not measured apart here; the same loop in `_string_concat` and in a
  split's pieces measured no faster or slower than `array.copy` later the same day
  (`.kb/bulk-primitives.md`, "Measured"), so those call it whatever the length.
- Not counted: `_str_fresh` (what the capture mode renders: a float, a list), a string
  stream's text, the host boundary's.
- Sizes (`.wasm`, default level, with the hash table's site of `.kb/hash-tables.md` and
  the bulk copy of `.kb/sequence-op-runtimes.md`, made the same day): `bench-report/programs/string.lisp`
  24,843 -> 25,380, `sort.lisp` 20,654 -> 21,410, `size-report/programs/zlib` 151,982 ->
  152,940, `hello_world` 490 as before; a program with a literal inside a function carries
  `_str_char_count` where it did not ask for a length. Their run times do not move
  (`string.lisp` 0.74 / 0.73 s).
- Pinned by ci-spec `format-nil-princ-to-string-prin1-to` (a fixnum's text at both ends of
  the i31 range and past it, the length, an index and a slice of what is joined from such
  texts, a literal with characters of several bytes and a slice).

## A chain of concatenations is one string (2026-11-16)
`format nil` and a Starlark template lower to a chain of `%string-concat` whose leaves are
literals, `(%princ-piece x)` and `(%decimal-piece x)`: each link made a byte array and a
string, and each number its text first -- five pairs for `"~a-~d:~a"`.

- **`WasmStringConcatCompiler` flattens the chain** where the level trades size for speed
  and the body is no async resume: the operands of nested `%string-concat` forms, left to
  right (the order the chain evaluates them in), go four at a time to `_str_cat`
  (`WasmBulkRuntimeBuilder.CAT`, behind the bulk primitives of
  `.kb/bulk-primitives.md`; nil pads a call of fewer), the string so far the first piece
  of the next call. Taken for three pieces or more, or for two when one is a rendered
  value.
- **A piece is a string or a fixnum.** `(%princ-piece x)` -- and `(%decimal-piece x)`
  where it is that -- with no printer control and no `print-object` hook in play
  (`renderedOperand`: `expandPrintObjectHook` answers null, the program has no
  `%decimal-text`) hands `x` over as it is when it is an i31, and `_str_cat` writes its
  digits where they go; any other value is `_princ_to_str` at the site, where it is
  evaluated. `_str_cat` sums the lengths (and the characters, while every string has its
  count), makes one array, copies each string's content and writes each fixnum from its
  last digit back.
- **A piece is taken as it is when it is evaluated**: a mutable character vector is
  normalized at the site (the test inline, `_charvec_to_str` behind it), a value that is
  no fixnum rendered there. So what a later piece's evaluation writes is not read, as
  the chain did not read it.
- Measured (user seconds of the precompiled module): Starlark `strings.star` 1.00 -> 0.75
  s with its `str(i)` and template pieces lowered to `%decimal-piece`
  (`.kb/starlark-frontend.md`, "A sequence at a time"), `parts/s1` 0.34 -> 0.22,
  `parts/s3` 0.32 -> 0.20. The ci-spec corpus as one module: 15,644,945 -> 15,662,391 B
  (a rendered piece's i31 test and a string piece's normalization are inline; a link's
  call is gone), its 9,976 lines of output the same.
- Pinned by ci-spec `format-nil-princ-to-string-prin1-to` (`ci-fmt-chain`,
  `ci-fmt-mutable`: a fixnum at each end of its range and past it, a symbol, a float and
  a list among the pieces, characters of several bytes with the length, a string
  something wrote, two pieces and six) and `starlark-spec.yaml`
  `what-the-lowering-knows-answers-as-the-generic-paths` (`fast_text`).

## HEAP_PTR is a stack pointer; identity is a counter
Two disciplines share the linear scratch at `HEAP_PTR_ADDR`:
- **Transient (save on entry, pop on exit)** -- a runtime build assembles bytes at
  `start = HEAP_PTR`, calls `_str_fresh(start, len)` and does NOT advance. The COUNTER
  (`STRING_ID_CTR_ADDR` = 156, `WasmStringRuntimeBuilder.emitNextStringId`) is what keeps runtime
  strings and uninterned symbols `eq`-distinct.
- **Permanent (advance, never pop)** -- the interned-symbol pool: `_intern`
  (`WasmReadRuntimeBuilder.buildInternBody`) COPIES a first-seen token to stable storage.
- **Reserved for a parse** -- `_read_str` (`FUNC_READ_STR`, `read-from-string`) advances past the text
  it stages, so what the parse interns stacks above the bytes still unread, and pops the staging after
  it UNLESS a name was interned above. The stop index counts the popped bytes, so nothing may allocate
  before `WasmReadFromStringCompiler.compileEnd` has. `_load` pops its file's text the same way behind
  the last form or the text it answers; a form that throws through it leaves the text there. Pin:
  `WasmLispCompilerIntegrationTest#loadMultipleForms` (800 loads of 160 KB in 64 MB).
- **Every write above `HEAP_PTR` grows the memory first** (`WasmEmitHelper.emitGrowHeapTo`), a
  one-byte one too: an advance grows to its own top and no further, so `HEAP_PTR` can stand at the
  very end of the memory. Where the length is the input's, the guard is in the loop, in front of the
  host's read: `_load` and `_read_line` a block at a time (the quotes of an empty line trapped
  there). Test: `WasmLispCompilerIntegrationTest#heapGrowsForStringsLargerThanInitialMemory`.
- **The guard is a call of `_grow`** (`WasmBulkRuntimeBuilder.GROW`), not its test in line: 28 bytes
  and the address twice, at 4 to 42 sites a module. 2026-12-25, raw / gzip -9: hello-java 2,725 /
  1,586 -> 2,603 / 1,582, httpbin 119,255 / 54,248 -> 118,670 / 54,099, hello-clack 514,843 /
  228,633 -> 513,816 / 228,383; 20 programs of `examples/`, none larger. User time the same within
  3% (`princ-to-string`, `string-upcase`, `intern`, `write-string`, wasmtime 51.0.0), but for a call
  a character in `_read_line`: +15%, so that one is made only where size is preferred.
- **The counter counts DOWN from 0** (zero-initialized, no data segment): runtime ids run from
  `0xFFFFFFFF`, intern offsets (the pool included) are linear addresses growing up from
  `heapBase`, so the two meet only past 4 GiB minus the memory in ids. A counter counting up from
  `heapBase` meets the pool, which starts there too:
  `(eq (make-symbol "CI-U") (intern "CI-ZOT"))` was T on P1 and the component (ci-spec
  `string-identity-edges-string-and-macro-built-constants`). Readers of the id compare it for
  equality only (`I64_EXTEND_U_I32` in `WasmNameDispatchCompiler`); `linear[id + i]` holds only
  for an interned name. Every module lost the seed segment (2026-12-04, `examples/`: P1 -10..-155 B
  over 73 modules, component -10..-152 over 80, the large ones `_sym_name`'s id-only match;
  every run's output identical).

## The fixed helpers (`WasmStringRuntimeBuilder`)
- `_str_build(off,len)` (`FUNC_STR_BUILD`) -- id = off, for INTERNED names; two occurrences share
  the offset, so `eq`. **The boolean `t` does not build per site**: `emitTrue` calls `_t_sym`
  (`FUNC_T_SYM`), which lazily builds "T" ONCE into the last module global; quoted `'t` still goes
  through `compileStringLiteral`, id-equal. `_string_eq` and `_string_equal` answer it too
  (2026-11-06): every equal pair of strings `equal` or `string=` compared built a T before.
- `_str_fresh(off,len)` (`FUNC_STR_FRESH`) -- id = counter++, for RUNTIME strings. Four are built
  WITHOUT it: `_str_stream_contents`, `_string_concat`, `_str_from_mem` and `_iv_utf8_str`
  (`FUNC_IV_UTF8_STR`; one GC-to-GC `array.copy` for valid UTF-8, a two-pass lenient transcode
  otherwise), each stamping the counter id itself.
- `_str_to_mem(str,ptr)->len` (`FUNC_STR_TO_MEM`) -- the array->linear bridge for `open`/`load`,
  the reader input scratch, `intern`, the host `:string` boundary
  (`WasmExportCompiler.emitStringResult`; a staged import PARAMETER goes through
  `WasmImportCompiler.emitStagedMemoryParam`, which ADVANCES `HEAP_PTR` past its region so several
  coexist -- [[wasm-import]]), the fetch wire and `tcp` host.
- `_lit_stage(src,len,delta)->ptr` -- the ONE staging that touches neither helper: a host
  import argument that is a LITERAL is `memory.copy`d from the data segment into a block
  reserved above the static data, at the call site, so the bytes never become a GC array
  to be unbuilt one instruction later ([[wasm-import]], "A literal `:string` argument does
  not round-trip"). Conditional, sized by the widest site, and absent from a module that
  declares no `:string` import.
- `_write_str_gc(str,from,to,esc)` (`FUNC_WRITE_STR_GC`) -- appends straight from the GC array to
  `CAPTURE_CUR` in capture mode (so it can never alias the capture buffer) or stages into scratch +
  `_write_str`. `princ` passes `(1,len-1,0)`, a symbol `(start,len,0)`, **`prin1` `(1,len-1,1)`** --
  with `esc = 1` the CALLEE writes the frame quotes, which is what keeps them from being escaped as
  content. Scratch grows to `n*2+2`. The escape set is the reader's minus `\n`/`\t`. All-backend
  table: [core-representation.md](core-representation.md).

## String streams
The handle IS the stream's GC record (`WasmStringStreamRuntimeBuilder`): **nothing of a string stream
is in linear memory**, which a host's reset hands out again, and a dropped one is collected, closed or
not. One struct type a direction, so the arms of a direction the module never opens fold away
(`WasmRefTypeFolder`).
- OUTPUT, `TYPE_STR_OSTREAM` `{buffer, length}`: a `$str_bytes` appended with `array.copy` and DOUBLED
  when full (`_ostream_room`); `_close` lets go of it.
- INPUT, `TYPE_STR_ISTREAM` `{bytes, cursor}`: the source's own `$str_bytes`, no copy, since nothing
  writes a string's bytes in place. The cursor is a byte index, the end the closing quote's.
- A function that takes a stream designator asks for the record FIRST (`emitRecordArm`, one
  `br_on_cast_fail`), then for an i31 descriptor; anything else is the standard stream. `ref.test` plus
  `ref.cast` there, and the lead-byte arithmetic on an ASCII byte, made `read-char` 5% and `peek-char`
  20% slower than reading linear memory; as they are, both are 9 to 10% faster.
- 2026-12-25, against a record and a source copy in linear memory, wasmtime 51.0.0, Preview 1. RSS of
  400,000 rounds over 1,000 characters: `with-input-from-string` 447 -> 51 MB, `read-from-string` 436
  -> 51 MB. CPU, the least of 9 to 21 alternating runs: `read-line` -39%, `write-string` and
  `write-char` -21%, opening and closing one -11% (output) and -23% (input). Raw / gzip -9: hello-clack
  510,883 / 227,939 -> 509,896 / 227,622, httpbin
  117,706 / 53,824 -> 117,090 / 53,579, hello-mvcfn 614,142 / 385,332 -> 613,742 / 385,178,
  rest-controller 1,418,026 / 811,990 -> 1,417,100 / 811,687; hello-java and a `print` identical. Larger:
  a program of ONE `read-from-string` site, +15 B (30,067), the pop.

## The host arena API pops to the intern high-water
`__ronto_alloc_mark` / `__ronto_alloc_reset` reclaim a resident host's input buffer, but the reset
is `HEAP_PTR = max(mark, RT_INTERN_HEAP_ADDR)` (cell 172), NOT a bare `HEAP_PTR = mark`: popping
below it dangles every symbol interned during the call, so a call that interns a NEW symbol keeps
the host's buffer. Only the pool is guarded: **nothing else that outlives a call may stand in linear
memory** ([[wasm-export-no-wasi]]). Pinned for the string streams by `WasmStringStreamArenaE2eTest`.
A component's `_intern` writes no high-water; there cell 172 is the floor of the answers the
host lowered while a wrapper waited ([[wasi-component]], "Shared-memory map").

## The normalization is GATED on a charvec being possible at all
`_charvec_to_str` is inserted after the string operand of every string consumer and at the
entry of `_equal` / `_hash` / `_print_val` / `_princ_val` / `_str_to_mem` / `_string_concat` /
`_write_line` / `_write_stream_str` / the `equalp` key fold. One `:string` boundary is enough to
root the whole group, and the group rides along entire in a module that never makes a character
vector. `Ctx.charvecPossible` decides whether ANY of those sites is emitted -- all of them or
none, since one call roots the same six functions (`_charvec_to_str`, `_charvec_p`, the
vector walk, the UTF-8 encode, `_str_from_mem`, and a data segment only they
address).

**The gate is an ALLOWLIST over the program's operators, and the obvious tighter answer is
WRONG.** Deriving it from the four CONSTRUCTORS -- a character-element-type `make-array`
(`WasmArrayCompiler.compileMake`'s marker), the `subseq` string lane (`_subseq_str` ->
`_str_to_cv`), the flipped producers' wrap (`_to_mut_str`) and `%reversed-chars-to-string`
(`_rev_chars_to_string`) -- reads as the precise question
and under-approximates, because those constructors are introduced by **Pass 2 lowerings the
source never spells**. Measured 2026-09-12, both with a constructor-name gate that saw nothing:
`(write-string "hello" t :start 1 :end 3)` and `(format t "~:d" 1000000)` each reach
`_subseq_str` through the injected `%subseq-runtime` and trapped with `wasm trap: cast failure`
at the un-normalized consumer. A missing normalization is a SILENT wrong answer at the host
boundary, so the gate closes only for a program whose every operator is on
`WasmLispCompiler.CHARVEC_FREE_OPERATORS` -- control flow, arithmetic, the type predicates, the
cons cell, the two `wasm-` directives -- plus its own defuns, MINUS any defun name that is a
`cl` function the backend intercepts as an operator instead of dispatching to
(`ClRedefinitionWarnings.redefinesClFunction`) -- a call there compiles to the standard
operator, so trusting the user's body would read code that never runs. An operator that list
has never heard of OPENS it. `-Drontolisp.debug.charvecgate=true` names the operator holding
it open.

The allowlist stays alongside the type-test fold (`.kb/wasm-ref-type-fold.md`): the normalization
is a CALL whose callee tests a marker, not a `ref.test` on a type of its own, so the fold cannot
retire it -- what the fold does retire is the printer arms for the types a program never builds.

Three things make the allowlist safe rather than lucky:
- **The only strings such a program holds are LITERALS, and a literal is never a character
  vector** (`.kb/string-write-runtime.md`). That is the proof, not the list's length.
- **Each constructor asserts the flag** (`WasmEmitHelper.requireCharvecPossible`), so an entry
  that turns out to lower to one fails the BUILD instead of shipping the wrong module.
- **An injected runtime body is compiled with the flag forced ON** -- the wrapper catalog and the
  shared sequence helpers, which a gate-closed program cannot reach (it spells no catalog name,
  and `anyNameResolvable` already opens the gate) -- so the tree shaker drops them whole. The one
  shape that would break that, the program CALLING such a helper, is a compile-time throw too
  (`requireNoCharvecHelper`). An allowlist entry must therefore neither construct a character
  vector nor lower to a helper that does.

Measured on the `.todo/789` reactor (two host imports, one taking two `:string`s, `fib`, two
exports; `--no-wasi --optimize=size`) and on `examples/browser/webgl-triangle` (10 imports,
GLSL crossing as `:string` literals): the normalization group's removal shrinks either
module by over forty percent -- code, functions and data alike -- the dead
`"TRIVIAL-GARBAGE"` package-designator segment
was reachable ONLY from the normalization group, so it goes with it and needs no data-section
shake of its own. A program that does anything else with a string is
byte-identical (`hello_world`; `pi_approx`, whose `format` opens the gate;
`webgl-cube`; `webgl-galaxy`). Pins:
`WasmImportCompilerTest.theCharvecNormalizationIsAbsentFromAModuleThatCannotMakeOne` and
`.anOperatorThatLowersToAConstructorKeepsTheNormalization` (the pair, not an absolute size), and
the CONTENT against a Node host in `WasmStringParamBoundaryE2eTest`, whose fill-pointered
character-vector argument is exactly the case a wrong gate would corrupt.

## The byte loop stays: `array.new_data` would cost the data section's tree shake

`_str_build` (`-Drontolisp.wasm.debug-func-sizes`, measured on
`hello_world`, `webgl-triangle` and `zlib`) is little more than the
`while (i < len) arr[i] = mem[off + i]` loop. `array.new_data $str_bytes $seg (offset) (size)`
is one instruction that does exactly that copy; the replacement body is a handful of
instructions (no
locals: `off`, `len`, then `off - dataBase` / `len` / `array.new_data` between the `struct.new`
operands), so the CEILING of the change is a saving of a few tens of bytes per module once the `DataCount`
section a passive segment needs is paid back. That ceiling is the whole prize, and it is not
close to the price.

**The obstacle is not who else reads the literal bytes out of linear memory.** That list is
real -- `_intern` / `_rd_memeq` under `usesRead`, `_lit_stage` for a literal `:string` import
argument ([[wasm-import]]), and the word-read blobs appended into the SAME segment (the
fdlibm tables, the instance-layout records, the reader's char-name table and struct
directory, the eval funcId->name registry, the runtime intern table's rows) -- but a
`memory.init` in a start function, or a gate of the `Ctx.charvecPossible` kind, answers it for
about 25 bytes.

**The obstacle is the tree shaker.** `WasmTreeShaker.rebuildDataSection` cuts every dead
literal out of the blob and re-emits the survivors as one ACTIVE segment per surviving run,
each at the absolute address it already had, so no baked `i32.const` moves (2 to 19 runs on
the corpus: 6 data segments on `hello_world`, 22 on `zlib`). A passive segment has no such
freedom. The ONE shared `_str_build` carries one segment-index IMMEDIATE and one affine
`off - dataBase`, so the blob addressed that way must stay whole and contiguous -- and the
literals `_str_build` builds are exactly the shakeable ones (`StringTable.attributing`: a
string first interned inside the pass-2 window is a candidate).

Measured 2026-09-13, jar, `--optimize` / `--optimize=size`, by emptying the range list the
shaker is handed. Pinning the whole blob (strings, their intern rows and the
appended blobs) costs every module in the corpus far more data than the few code bytes the
instruction saves; even the optimistic variant, where the blobs are somehow left in
their own cuttable active segments and only the literals are pinned, costs more -- and
the mildest module in the corpus still loses at twice the ceiling while the typical one
loses by a wide multiple. Raw and gzip agree here -- this is a change that ADDS bytes rather than relocating them
([[size-measurement]]) -- so naming a different target number does not change the answer.
The only shape where the passive segment would be free is `--optimize=off`, where nothing is
shaken and nothing ships.

What would buy the instruction back is making every baked literal offset a renumbered
reference class the shaker rewrites, the way function and type indices already are, so the
blob could be compacted instead of holed -- carried by every pass that splices a body (the
inliner, the body folder, the peephole, the ref-type folder, the import injector), for 40
bytes. That is the measurement's answer, not a plan.

## Other constraints
- `emitGrowHeapTo` guards at string builders are KEPT: the scratch grows ON DEMAND, so peak linear
  memory is bounded by the largest single live string, not the sum of all builds.
- No `DataCount`/`array.new_data`/segment reorder: the builders copy from linear, and the
  section above is the measurement that says they should keep doing it. Adding
  `TYPE_STR_TO_MEM`/`TYPE_WRITE_STR_GC` shifts the wrapper TYPE base and `FUNC_USER_BASE`, but the
  component binds by export name ([[wasi-component]]).
- `--simd` puts NOTHING in linear memory: packed float arrays become `TYPE_VBLOCK` over
  `(array (mut v128))`, still GC. `VEC_HEAP_PTR_ADDR` (160) was removed; without `--simd` the
  module is byte-identical (`.kb/vec.md`).
- **Component memory grows with the program**: `WasmComponentBuilder.memModuleFor` reads the core
  module's `"mem"/"memory"` import (`min` = `max(4, (heapBase + 65535) / 65536 + 3)`) and rewrites
  the shared `mem.wasm`'s memory section -- active data segments are written BEFORE any function
  runs, so a program whose static data exceeds the default six pages would otherwise trap. Only the
  `(memory (;0;) N)` count changes.
- Leak pin: strings grown in a loop have FLAT peak RSS vs the iteration count.

## Related
[[string-index-cost]], [[read-load-streams]],
[[symbol-runtime-api]], [[no-gc-scalar-wasm]].
