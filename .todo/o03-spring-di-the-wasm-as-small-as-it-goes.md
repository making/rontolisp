# spring-di: the wasm as small as it goes

Difficulty: High

The goal is the smallest wasm a Java program over a large library compiles to;
`examples/java/spring-di` is the yardstick. The number minimized is the module's **raw bytes**
(Preview 1 and the component, `--optimize=size` and the default), with gzip -9 recorded beside
it: raw is the target also where gzip grows (`.kb/size-measurement.md`). A smaller module is
also a shorter Cranelift compile, which is spring-di's start-up without wasmtime's cache.

Measured by the compiler's classes, `-o x.wasm` (raw / gzip -9): `912cbb391` holds the first three
rounds (a body's `this` declared an instance, the boxed arm of a trusted read as a call; the misses
of a body landing in one place; the fields and the class tests read once on every path);
`24df523ab` with the runs of the misses the fourth (the integer paths; the runs that write a
local, and at every level those of the cold code and of the misses); `b813df08a` (2026-12-26) the
fifth's one lever (a declared variable handed on in the box it came in) and what other items
merged meanwhile:

| flags | 2026-12-08 | `912cbb391` | the fourth round | `b813df08a` |
|---|---|---|---|---|
| default | 4,340,602 / 1,457,509 | 2,588,643 / 920,873 | 2,201,458 / 876,936 | 2,145,499 / 862,447 |
| `--optimize=size` | 3,107,859 / 1,163,608 | 1,181,725 / 641,690 | 1,098,722 / 634,762 | 1,060,773 / 626,916 |
| `--component` | 4,347,537 / 1,458,234 | 2,598,651 / 925,583 | 2,211,103 / 882,234 | 2,154,757 / 868,177 |
| `--component --optimize=size` | 3,114,157 / 1,163,445 | 1,190,713 / 647,796 | 1,107,577 / 641,036 | 1,069,239 / 632,177 |

The rounds' steps, each against the tree without it, are in `.kb/optimize-dead-code-elimination.md`
("The integer paths at the default level", "A run of instructions, once") and
`.kb/wasm-unboxed-locals.md` ("The exact flavour"): the fifth's lever is -12,185 / -2,559 of the
default module and nothing at the size level.

hello-mvcfn-spring's Worker (`--no-wasi --host-output`, `SOURCE_DATE_EPOCH=1767225600`) at the
default level: 7,167,728 / 1,915,707 at `912cbb391`, 6,844,970 / 1,893,954 with the fourth round,
6,665,671 / 1,873,025 at `b813df08a`; at `--optimize=size` 3,959,069 / 1,448,546 (`746901511`);
`--optimize=closed` 632,708 / 389,779 on the first round's tree. The default module is 2.0 times
the size level's.

**What the fifth round did not run**: of the native image's selection all but
`CiSpecE2eTest#e2e`, the standalone cases of `JavaSpecE2eTest`, `ExamplesE2eTest`, the corpus
tests. `CiSpecE2eTest#e2e` with the native binary of `ad841ed98`: 12,290 of 12,308 pass, and the
18 others are three standalone cases that fail alike on the JVM, both wasm backends and
`--simd` (`every-sequence-constructor-reads-its-type-s-element-alias-and-length`,
`a-bit-vector-type-only-data-names-builds-a-bit-vector`, `a-class-defined-again`), the JVM's
output not being this item's to change.

Left. Item 1 is sized on `b813df08a`, the others on the module named (the artefacts'
`tools/byfunc.py`, `tools/duals.py`, `tools/javabail.py`, `tools/standing.py`, `tools/census.py`
and `tools/hist.py`):

1. **The integer paths and what is computed again.** No shorter encoding of a read's or a box's
   inline arm is known; what is left is fewer of them.
   - **A value computed again, computed once: a pass, written and not wired in**, -28,701 B raw for
     +8,277 gzip of spring-di's default module (`.kb/optimize-dead-code-elimination.md`, "A value
     computed again"; `.todo/artefacts/o03-spring-di-the-wasm-as-small-as-it-goes/values-once.patch`,
     which applies to `b813df08a`). It holds the boxes of one local boxed twice and the reads of one
     box. What is missing, in this order:
     1. The failing test: `WasmFieldsOnceTest`'s kind (a module by hand, its bytes and what every
        function answers under wasmtime) for a value behind each frame -- an `if`, a loop that
        assigns or stores, a `try_table`, a branch --, a store between two reads, a call that
        stores, a box and its read, a local of a wider type than the value.
     2. The call in `WasmLispCompiler.shakeCore`, speed levels, once, between the misses' landings
        and `WasmFieldsOnce`, with `_int_new`'s index as `finished` maps it. Two boxes of one number
        past the i31 range become one object: read `.kb/eq-numbers.md` first.
     3. The size of the Java examples (`Shiori`, the Worker) and `size-report`, none larger, and the
        CPU of `bench/`: neither was measured.
     4. The reads of `WasmFieldsOnce`, which find nothing behind it, taken out, its tests kept;
        `WasmStoredFields` shared. Whether `RawLocal.boxedIn` still pays then (some 1.7 KB on the
        prototype).
     5. The new classes' `SourceLanguageSeamTest`, `JavadocLinkTest` and `PackageCycleTest`, the
        corpus tests and the native selection.
     The small ones it finds and leaves (a cast, a test, a null test whose answer the type tells,
     an i31 constant read as an integer: some 1.9 KB) are the same section's last item.
   - **A read that bails, a dual local: the lead is the run time's Lisp with its counters and
     lengths declared**, where its source knows them. 914 reads of 22 B, 573 of them in
     `RONTOLISP::` functions and 104 in their lambdas (`%regex-gr-next` 36, `%java-utf8-string` 17,
     `%java-format-to` 17, `%java-nearest-binary` 15, `%java-read-number` 14, `%tz-year`,
     `%uri-split` and `%java-exact-general` 11 each); 554 snapshot barriers, 5,800 B, and 512 shadow
     tests, 15,824 B, 59 and 2 of them in Java methods (`%java-read-number` 33 and 33, `%java-format-to` 24
     and 25, `%java-nearest-binary` 17 and 22, `%tz-parse-block` 16 and 29, `%uri-refusal` 15 and
     15, `%java-utf8-string` 15 and 19, `%java-to-chars` 13 and 13). Not begun. A declaration of a
     `let*` goes to its innermost `let`; a false one traps on wasm where no handler catches it, so
     each needs what the callers can hand in; `LispFormatterTest`.
   - **Which variable is kept raw counts a key test as a boxed read**
     (`DeclaredIntegerTypes.readMostlyRaw`, the JVM's rule too): a `switch`'s selector tested
     more often than it is computed with stays a reference. Counting `(eql v K)` raw needs the
     JVM's comparison raw as well; not begun.
   - **A trusted read of two blocks**: 3,586 sites of 19 B (68 KB), all but 103 in Java methods. An
     `int` handed to and answered by a function unboxed where the call is bound (a second entry of
     `i64`, the boxed one a wrapper the shake drops where nothing dispatches to it) takes the read
     in the callee and the box in the caller: **at most 43,311 B** on the fourth round's module, by a
     minimum cut over the direct calls with the wrappers and the soundness left out, 29,788 with
     only the parameters read as integers. Not built.
   - **A box**: 2,906 in line (22 B) and some 1,100 calls of `_int_new`. An interval for each
     integer, which would drop the test of a box's range, is 4 to 6 KB: not built.
   - **A general array's `length` at the speed levels** is an arm of some 57 B (the cell, its
     meta cons, the fill pointer or the storage's length) at some 280 sites; a
     `(simple-array t (*))` has no fill pointer. Whether the storage's length alone answers
     for one is not established (`WasmLengthCompiler.emitGeneralVectorLength`).
   - **A `switch` whose cases run on** keeps its case number in an undeclared temporary
     (`JavaLowering.runOn`); declared it is 11 B of spring-di: not made.
2. **The default level's other speed paths**, as the third round left them
   (`.kb/optimize-dead-code-elimination.md`, "The size level's calls, measured at the default
   level"; the counts are of the module at `2124d8843`):
   - **A class test that stands**: 999 of 28 B on the module of the runs. No shorter encoding is
     as fast: an `if` is 31 B, a wasm type for each class makes every slot read's cast 8 times
     as slow (`.kb/optimize-dead-code-elimination.md`, "The class tests that stand alone"). Not
     built, not sized: the reads of a reference in the arm its test selects cast again, where
     the test held says the cast does not fail (the fold's to know, `.kb/wasm-ref-type-fold.md`).
   - **The dispatch of an untyped `aref`** over strings and packed vectors, 188 to 194 sites of
     some 110 B: as runs -24,566 B for 12 to 17 % of a loop over such arrays. One function that
     holds `_idx_ref`'s check and the arms, the packed vectors first, would be the smaller and
     might be the faster; a module with one such site must not grow by it. Not built.
   - **A slots read that stands**: 3,928 `local.get; ref.cast; struct.get` (9 B, 35,352 B) and
     1,226 behind a cast that branches (12 B, 14,718 B): the only read of its local in the
     body (3,179 of the 3,407 pairs of a never-assigned local) or the first behind the
     local's assignment (769). A first read at a body's start would trap on a false
     declaration where no read runs and is 1,057 B over 56 bodies: not made.
   - **A null test alone in its frame**: 1,628 tests of 7 B (11,414 B). A landing is 6 B and
     its site 2: nothing smaller is known that reports the null where the test stands. Not
     built, not sized: a field read or stored through another receiver tests the receiver in
     front of a cast that fails on the null too, so a reader's miss that reported the null
     (`%struct-miss`, on every backend; a store's null then reported behind its value, as
     JLS 15.26.1 has it) would take that test.
   - **The operator register**: 3,620 sites of 8 B (29,362 B) and 1,338 stores of another
     shape (5,483 B). A Java program's are the fallbacks of fused sites, which run where a
     value left its range, and the runtime's own generic arithmetic: a call there costs a Java
     loop nothing measurable and a generic Common Lisp float loop 7 %. A pass that takes only
     the sites behind a fused site's bail would have the first without the second (not built;
     which of the 3,620 are such is not counted; the fourth round took fallbacks away with
     their sites, and made functions of the runs of 24 bytes and more behind a failed cast).
   - **The initial memory** is LZ4 at the default level (the user's decision, 2026-12-22); the
     size level's Huffman pack would take some 121 KB of its 335 KB of data.
   - **gzip**: the second round cost the Worker +14,365 B gzip for -120,230 raw and the Java
     examples' 27 modules +31,369 for -353,230; the third's reads of an assigned local the
     Worker +7,153 for -65,936. The fourth round's shrink both, but for small modules'
     runs: zlib's default +426 for -2,983 and its size module +58 for -967, httpbin's size
     Worker +266 for -1,601 and the component +320 for -1,609.
3. **The Worker's channel** (done 2026-12-17, `.kb/multiple-values.md`): nothing of the old
   -25 KB prediction is left; a resume whose tail settled one value still clears then stores
   nil, which would need a way to store nil without the clear (not sized).
4. **The literal globals' start** (measured 2026-12-17): spring-di `--optimize=size` 5,501
   literal globals: start `call N; global.set g` 27,402 B, table 6,343 B, declarations 27,505 B
   (5 B each), reads 29,367 B over 10,609 sites (4,107 literals read once, 16 never). One
   `$buckets` array element per literal (`.kb/wasm-gc-strings.md`, "Where the bytes are, and
   why one array does not pay") removes declarations and stores but makes a read `global.get`
   2 + `i32.const` 2-3 + `array.get` 3-4 B against 2-3 B, counted +20,478 B on spring-di and
   +14,878 B on the Worker. Left: the per-literal `call; global.set` pair has no smaller
   encoding; the table's 6,343 B is ~1.15 B an entry.
5. **gzip**: the packed memory costs +38 KB gzip; its sequences compress worse than the text.

The former Left 3 (SpEL, ASM, CGLIB reached through run-time values) was measured 2026-12-22
at `93374d90a`: 86% of spring-di's sits behind two run-time guards and no general compile-time
rule drops it. Numbers and paths: `.kb/java-frontend.md`, "SpEL, ASM and CGLIB still
standing".

Every change: the four backends' output the same, spring-di's `Hello, Spring!` on Preview 1,
the component and `--native`; the other Java examples' and `size-report/`'s wasm not larger
(list the ones that change); the start-up with and without wasmtime's cache recorded.
Record each lever's measured bytes in `.kb` whether made or rejected.
