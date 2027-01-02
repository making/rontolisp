# Hash tables

A table separates PLACEMENT (a hash agreeing with the test) from COMPARISON (the test's predicate
within the bucket) on every backend. Nothing prints the key -- keying on the key's `prin1` TEXT cost
the whole printed graph per lookup and never terminated on a cyclic key.

## The four tests

`LispHashTable.TEST_*` codes (0 equal, 1 equalp, 2 eql, 3 eq) are what every backend agrees on;
`LispMacroExpander.hashTableTestCode` reads a literal `:test`, and `programMakesIdentityHashTable`
gates the identity machinery beside `programMakesEqualpHashTable`'s fold gate.

**No `:test` is `eql`** (ANSI; `LispHashTable.DEFAULT_TEST`) on all four: the interpreter's built-in,
`hashTableTestCode` for a call site, and the `#'make-hash-table` wrapper's `(getf initargs :test 'eql)`.
A site with none therefore opens the identity gate exactly as a literal `'eql` does (the two compile
to the same bytes). An unknown `:test`, `nil` included, places as `equal`; the leftmost of a repeated
`:test` wins.

- **Shipped Lisp names its test** (`ShippedHashTableTestsTest`, a call of `plist-hash-table` or
  `alist-hash-table` included): a table with none in a spliced library opens the identity gate of
  every program that uses the library. `:test 'equal` unless the table keys aggregates by
  identity -- numbers, characters and symbols are the same keys under both.
  `Uax15Tables` is exempt: it rebuilds uax-15's tables as that library spells them.
- **Cost of the gate, measured 2026-12-04** (same program, `:test 'equal` against none): the hash
  benchmark 9,194 -> 9,428 B on P1 and 20,011 -> 20,570 B on the JVM; a program carrying the reader
  40,008 -> 41,358 B and 81,666 -> 82,474 B (two bytes at each cons allocation site); the 4-6 MB
  `examples/db` programs, whose Quicklisp libraries make tables with no test, +72..143 KB on P1
  (1.8-2.4%) and about +1 KB on the JVM. Run time on P1, the lower of 20 alternating runs: fixnum
  keys 454 / 456 ms, symbol keys 152 / 152, character keys 335 / 336; 200,000 lists read back
  through the same objects 251 -> 226 (the slot instead of a structural hash). The JVM and the
  component within noise.
- **What keeps its bytes** (261 programs of `examples/`, `bench-report/` and `size-report/`,
  2026-12-04): every program with no table lacking a test, no `#'make-hash-table` and no form read
  at run time -- 166 of 194 P1 modules, 155 of 191 components, 193 of 232 JVM outputs. The wrapper's
  `eql` default is 5 B on wasm and 22 B on the JVM in the programs that carry it.
- The ci-spec corpus under the changed default, 2026-12-04: 5 of 1,423 cases printed otherwise, the
  same 5 on every backend. ANSI `hash-tables` chapter (`ca06bd9`): 144 -> 145 of 157 on the
  interpreter, wasm and the JVM (`HASH-TABLE-TEST.1`).

**A computed `:test`** is decided at run time from its VALUE: a symbol by name, a function by being
the very object `#'eq`/`#'eql`/`#'equal`/`#'equalp` answers (identity; `equalp` is a prelude closure
with no name); anything else places as `equal`. Alexandria's `plist-hash-table`/`copy-hash-table`
always pass it computed, and so do the prelude's `plist-hash-table`/`alist-hash-table` (next).
- interpreter: `Environment.hashTableTestName`.
- JVM/WASM: `LispMacroExpander.lowerComputedTestMakeHashTable` rewrites the site to
  `(%make-hash-table-by-test test)`, a prelude helper whose arms write each test LITERALLY -- so the
  spliced helper is what turns the fold and identity gates on, with no gate change. Selection is a
  surface fact (`mayMakeHashTableWithComputedTest`, also in `LibraryDefunPruner.SYNTHESIZED_ENTRIES`):
  a computed `:test`, or `make-hash-table` anywhere but a call head (the `#'make-hash-table` wrapper
  passes its initargs' `:test` through). The helper's own `make-hash-table` calls stay the built-in
  under a user method on it (`ShadowedBuiltins.LOWERING_HELPERS`, `.kb/clos.md`).
- **A form `_eval` runs reaches the wrapper, and the wrapper honours a `:test` only beside the
  helper**: with the hash group in and the helper out, its site compiles as a literal one and the
  table is `equal` whatever the form asks. So `EvalReferences` counts `make-hash-table` among its
  gated operators -- a `#'make-hash-table` at the program's head when quoted data spells it, when a
  string does beside a run-time name producer, or when forms are read at run time
  (`.kb/eval-runtime.md`). The helper brings the fold and both gates: 40,008 -> 52,871 B on P1,
  81,666 -> 89,048 B on the JVM for a small program (2026-12-04), which is why no wider condition
  selects it. Residual: a name no gate sees (`(funcall (read))` with no `eval` beside a hash
  operator) reaches the wrapper alone and makes an `equal` table.
- **A call of `rontolisp:plist-hash-table` or `alist-hash-table` that writes its test, or none, holds
  that test's run time alone** (`LiteralTestTables`, at the start of `LispPreludeLibrary.process`): it
  goes to a prelude function of the one test (`rontolisp::%plist-hash-table-equal`), made of the source
  of the one that takes its test. All the calls of a program or none: where a computed argument,
  `#'plist-hash-table`, a computed `:test` of another form, a form read at run time or a string that
  spells the name of one keeps the helper, the function would only join it. The two transport heads
  (`%http-reactor-envelope`, `%host-fetch-request`) make their `equal` table themselves: they are in
  programs that keep the helper too, where `:test 'equal` at a call of the prelude's was 9-30 B.
  Raw / gzip -9 at `size`, 2027-01-02:

  | Program | before | after |
  |---|---|---|
  | httpbin's Worker | 67,953 / 34,705 | 63,648 / 32,549 |
  | httpbin-clack's, with `eql` tables of its own | 141,576 / 79,768 | 139,547 / 78,743 |
  | hello-clack's | 136,337 / 76,948 | 133,294 / 75,566 |
  | httpbin-ningle's | 459,146 / 237,162 | 459,144 / 237,150 |
  | `examples/java/http/Server.java`'s | 88,879 / 48,643 | 84,616 / 47,106 |
  | hello-mvcfn's, at `closed` | 114,924 / 64,005 | 110,608 / 61,393 |
  | hello-mvcfn's under `-Pspring`, at `closed` | 410,461 / 281,809 | 408,715 / 281,390 |
  | rest-controller's, at `closed` | 1,125,453 / 695,037 | 1,123,268 / 693,637 |
  | spring-boot-webmvc's, at `closed` | 2,469,656 / 1,567,519 | 2,467,600 / 1,566,181 |
  | `examples/net/httpbin.lisp`, component | 100,585 / 43,782 | 90,515 / 40,989 |
  | `examples/clojure/collections.clj` | 115,315 / 60,899 | 111,008 / 58,586 |
  | `examples/clojure/demo.clj` | 65,045 / 24,681 | 53,050 / 19,641 |
  | `examples/clojure/collections.clj`, jar | 749,007 / 253,117 | 739,764 / 250,368 |

  A program's own function of the shape is a computed test, alexandria's two among them. The same done
  to those: 11,895 / 6,953 -> 7,675 / 3,932 for a program of one `alexandria:plist-hash-table` call,
  and 636 / 187 B less of hello-ningle's Worker.

**A program's or a spliced library's own function of that shape** (`ShapedTestTables`, at the
  start of `LispPreludeLibrary.process`, beside the prelude's): a top-level
  `(defun f (x... &rest rest) ...)` with `rest` standing once in its body, as the last argument of
  `(apply #'make-hash-table rest)` (alexandria's `plist-hash-table` / `alist-hash-table`). A call
  whose tail is literal (`Calls.literalTest`) goes to a function writing its test at its own
  `make-hash-table`: where every call of `f` writes the same test, `f` itself is changed (its
  `&rest` gone, calls lose the tail); where calls write several, one copy `%<name>-<TEST>` per test
  replaces `f`. All or none, as the prelude's: a computed tail, `f` as a value, a name made of a
  string, another definition of `f`, or a computed `:test` elsewhere keeps every shaped function of
  the program as it is. A program with no shaped function is byte-identical. Measured
  2027-01-02, raw / gzip -9:

  | program | before | after |
  |---|---|---|
  | `alexandria:plist-hash-table` of two strings, `:test 'equal`, and a `gethash` | 13,413 / 6,491 | 8,082 / 4,084 |
  | its JVM jar | 26,812 | 25,155 |
  | `alexandria:alist-hash-table` of the same, its `hash-table-keys` sorted | 34,937 / 15,564 | 22,295 / 10,267 |
  | its JVM jar | 42,863 | 40,329 |
  | hello-ningle's Worker (two calls, of quri and another library) | 455,496 / 235,183 | 454,955 / 234,985 |
  | httpbin-ningle's Worker | 457,571 / 236,402 | 456,786 / 236,105 |

  The 36 wasm-family rows, the other 13 Worker rows and the 8 JVM size-report rows measured
  are byte-identical; no program grew. The two calls pair the program and resolved trees
  by their ordinal among a walk's call sites, since a library's unqualified head resolves
  to a qualified one.

Pinned by `LispEvaluatorTest.aHashTableReportsAndPrintsTheTestItImplements`, its
`compileEqualpHashTablePrintsAndReportsItsTest` JVM/P1 twins, ci-spec `hash-table-computed-test` and
`hash-table-identity-test`; the default alone opening the gate by
`LispEvaluatorTest.anEqlHashTableKeysNumbersByValueButAggregatesByIdentity` and its
`compileEqlHashTableKeysNumbersByValueButAggregatesByIdentity` twins; the `_eval` path by
`EvalReferencesTest` and ci-spec standalone `eval-reaches-a-gated-operator-its-forms-spell` and
`eval-reaches-every-standard-name-from-a-form-read-at-run-time`; the functions of one test by
`LispPreludeLibraryTest.aTableWhoseTestItsCallWritesBringsNoOther` and a program's own shaped
function by `LispPreludeLibraryTest.anOwnFunctionOverMakeHashTableHoldsOnlyTheTestsItsCallsWrite`,
what their tables answer by
`HashTableKeyPrograms` ("The key read back").

- `equal`: the structural hash plus real `equal` in the bucket. A structure or CLOS instance, which
  `equal` compares by identity ([instance-syntax.md](instance-syntax.md)), hashes by identity: on WASM
  its identity-hash slot where the module's objects carry one and its LAYOUT ADDRESS where they do
  not -- one bucket per type, which no slot write can move.
- `equalp`: the key fold below, then the same pair.
- `eql`/`eq`: the predicate in the bucket. Aggregates hash by identity (WASM: the identity-hash SLOT
  -- except an allocated `TYPE_STRING`, immutable, slot-less, which folds its content, which its id
  comparison tolerates), so a key mutated after insertion keeps its bucket; every other value hashes
  structurally exactly as an `equal` table hashes it.

## Strings under eq/eql
ANSI on all four backends: two distinct strings with equal contents are neither `eq` nor `eql`.
Equal string CONSTANTS are one object -- CLHS 3.2.4.4 coalescing, which both compiled backends do by
construction (JVM `ldc` interning, the WASM string table's offset id) and the interpreter reproduces
by comparing two `LispString.sourceLiteral()` strings by content. **A symbol's name is such a
constant on all four** -- one object per name, the one an equal literal is -- so a table with no
`:test` keyed by `(symbol-name s)` finds its entries (SBCL agrees but for the literal coalescing).

- JVM: a computed site calls `_symname` (`JvmSymbolApiCompiler.symbolNameBody`), which interns the
  framed string (`String.intern`, which `ldc` literals already are).
- WASM: `_sym_name` (a `WasmBulkRuntimeBuilder` slot) canonicalizes the framed spelling through
  `_intern`, whose answer (a literal's offset, else a pool offset) is the string's id. A framed
  spelling never meets a symbol row (no symbol starts with `"`), so a module whose only reason for
  `_intern` is `symbol-name` holds only the framed strings' rows, in a blob owned by `_intern`.
- **Both remember each answer by its symbol**: 1,024 (symbol, name) pairs, direct-mapped, made on
  the first call -- JVM a static `String[][]` keyed by the spelling's hash (a pair is a `String[2]`
  never written after it is stored, so a racing reader sees it whole or a null: a miss); WASM a
  `TYPE_HASH_BUCKETS` in a `QuoteGlobals` global keyed by the id, GC memory the per-call resets never
  touch. A wasm pair matches by id, what `eq` compares: a runtime id never equals an intern
  offset ([wasm-gc-strings.md](wasm-gc-strings.md), "HEAP_PTR is a stack pointer").
- A literal symbol's site folds to the literal; only a computed site sets `Ctx.symbolNameCompiled`,
  the gate. The `#'symbol-name` wrapper's site sets it only where a value or a run-time name can
  reach the wrapper (`namedAsValue`, eval, read).
- **The run-time library spells `%symbol-name`** (`LispNames.SYMBOL_NAME_RAW`: the old fresh
  string, checked and reported as `symbol-name`), since its uses only read characters. Spelling
  `symbol-name` there gave a module that never names it the intern table: measured 2026-12-04 on
  `examples/` (255 programs), +1.3 KB (`error-handling`, 3%) to +17 KB (`hiragana/train`, mostly an
  8 B row per literal) in 90 modules.
- Cost where a program calls it: `_intern` + `_sym_name` + 8 B per framed literal + the cache
  (+275..+880 B on `examples/`: P1 22 modules, component 32; about 105 B less since the match is by
  id); the JVM the helper (+26..+301 B, 45
  programs). Every other output is byte-identical.
  Run time, 2026-12-04 (7M calls over seven symbols, best of five alternating, ms): a
  canonicalization per call JVM 1,468, P1 1,536, component 1,587; the cache 207 / 212 / 215. A miss
  costs what the canonicalization did (1,000 symbols cycling: the same ms either way). Fuel, 70,000
  calls: 104 M -> 24.9 M, the loop alone 21 M
  (`WasmLispCompilerIntegrationTest#runtimeInternKeepsEverySymbolPastAThousand`, budget 30 M).
- What else moved on `examples/` (identical: JVM 171 of 226, P1 115 of 188, component 99 of 186): a
  program reaching `symbol-name` (another file, `eval`, a wrapper a run-time name reaches: +26..+60 B
  on wasm, +16..+22 B on the JVM); and modules whose library had spelled `symbol-name` lose the
  wrapper check's dead `SYMBOL` texts (24 B), which moves every later address and so which unrelated
  string the shaker's constant probe happens to pin (-108..+84 B).
- **`(string s)` of a symbol is that name too** (`_symname` / `_sym_name`, the same cache; SBCL
  agrees). Every designator position (`string=`, the trims, the case conversions, the bounded
  forms, `%string-compare`) and the run-time library -- the prelude, the expander's package code,
  the spliced `.lisp` libraries, the Clojure lowerings -- spell **`%string`** (`LispNames.STRING_RAW`,
  the old fresh coercion, single-valued like `string`): they only read characters, and `string`
  there gave nearly every module `_intern`. A call of a character producer (`char`, `code-char`, an
  `if` of two) stays fresh (`LispMacroExpander.designatesNoSymbol`).
- **The `#'string` wrapper answers the one name only where the program can take it**
  (`BuiltinFunctionWrappers.takesStringFunction`: `#'string`, `'string` outside a type position,
  or a name resolved at run time); elsewhere it is `(%string a)`. `'string` is a type name far more
  often (`(concatenate 'string ...)`, `(declare (type string s))`), and the plain gate
  (`functionDesignatorNames`) gave `bench-report/programs/string.lisp` the intern table.
- `string`'s cost, measured 2026-12-04: a program whose one name use is `(string sym)` +1,146 B P1,
  +1,108 component, +323 JVM; where `symbol-name` or `intern` already brought the table, +14..+25 B.
  On `examples/` (identical: JVM 161 of 221, P1 154 of 188, component 149 of 186) the rest is a
  third-party ASDF library calling `string` (-32..+25 B wasm, +15..+82 JVM), a wrapper a run-time
  name reaches (+2 wasm, +7 JVM; +311 JVM where it brings `_symname`: the Java-interop examples),
  and `%STRING` in a package walk's name table. 7M `(length (string s))` over seven symbols, best of
  five alternating, ms: JVM 591 -> 206, P1 945 -> 235, component 927 -> 239. A designator position
  is byte-identical (`string=` of a symbol: same three outputs).

- interpreter: `LispEquality.isIdentityAggregate` counts a non-constant `LispString`.
- JVM: `_eqv` answers identity for a `List` (every array shape, character vectors included) and a
  quote-framed `String`; a bare `String` (a symbol) stays by name. An eql/eq table's key hash sends a
  `List` to `identityHashCode` before `_hash`'s `_strv` folds it by content.
- WASM: an eql/eq table places a character vector (a `TYPE_CELL`) by its identity-hash slot.

## The two constant-coalescing edges
Both are implementation-dependent in ANSI and read the same on all four backends:

- **`string` of a string is that string** (SBCL): a literal, an allocated copy and a character vector
  answer themselves. The other designator positions (`string=`, trims) keep copying -- they only read
  contents, so identity is unobservable there.
- **A string a macro builds into its expansion is a constant** like a reader literal: `(eq (m) (m))`
  is `T` everywhere. `expandMacroCall` marks every string in the fresh expansion a source literal;
  identity, hashing and the literal-write protections follow the flag. Documenting the interpreter's
  `NIL` instead would have pinned a divergence for no safety gain: programs relying on per-expansion
  identity are already broken on the three compiled backends.
- Pinned by ci-spec `string-identity-edges-string-and-macro-built-constants` (symbol names too) and
  `LispEvaluatorTest#stringOfAStringIsThatStringAndMacroBuiltStringsAreConstants`.
- **The transport boundary keeps its own render**: the HTTP stack read `string` as "normalize to a
  framed string", so its call sites spell `%normalize-string` (charvec to fresh framed string,
  anything else unchanged).

## `equalp` is a KEY FOLD, on all four backends
`equalp` on two values is `equal` on their folds, so one structural table carries both tests. Fold:
string/character to UPPER CASE code point by code point; a finite float to the exact rational it
equals (`1`, `1.0`, `2/2` are one key, and so are `0.5` and `1/2`); a cons element-wise; a structure
or CLOS instance to `(marker tag slot-fold...)`, the marker a value equal to nothing but itself (so no
key a program writes matches a fold) -- the table matches two instances slot by slot as the
predicate does (petalisp's shape tables); everything else is its own key (NaN and the infinities
included). One deliberate ANSI deviation, a MISS and never a false match: an ARRAY does not fold
(`equal` on a vector is identity; a bit vector, compared by elements, needs no fold), nor does a
HASH TABLE, although the `equalp` PREDICATE compares two by count, test and entries (CLHS; the
prelude's `%equalp-hash-tables`, its LAST entry, and `LispEvaluator.hashTablesEqualp`). Its walk
sets a flag rather than leave `maphash`, which would put every `equalp` program in wasm-GC's EH
mode. Measured 2026-12-02 (P1): an `equalp` program with no table keeps its size, the arm folds
away, but its bytes move: `%equalp-hash-tables` is compiled before it is found dead, its
`hash-table-test` interns `EQUAL` (+5 B of data, the same bytes less code), and `equalp`'s `equal`
arm is a `call` where it was a `return_call`. A program carrying a DEAD `equalp` through
`%make-hash-table-by-test`'s `#'equalp` (httpbin) grows 26 B the same way. Keeping a dead defun's
constants out of the module is the fix for both, not done. The fold only
PLACES the key; the key as first stored is what every reader hands back ("The key read back").

- interpreter `LispEquality.equalpKey` (float arm `LispRatio.ofDouble`, the same decomposition
  `rational` answers).
- JVM `runtime/RontoHashTable.equalpKey` (`.kb/jvm-export.md`, "What travels"). The test is the
  table's own final field; `clrhash` replaces only the entries, so the test stays.
- WASM `_equalp_key` (`WasmEqualpKeyRuntimeBuilder`). A fraction builds the `TYPE_RATIO` directly
  (an odd numerator over a power of two is in lowest terms, so `_rat_new`'s gcd never comes aboard).
  The test rides in the LOW TWO BITS of the header count, `entries * 4 + test`, so the header car
  stays an i31; every count read shifts past it. An entry keeps the hash it was placed by.

**Gate: `LispMacroExpander.programMakesEqualpHashTable`**, one scan shared by both compiled backends
(literal `:test`s; a computed one reaches it through `%make-hash-table-by-test`). **Every count in a
WASM module must agree about whether the tag is there**, so the gate is carried into each top-level
CHUNK context (`WasmAsyncEmit.freshCtx`). Pinned by the `*EqualpHashTable*` tests in
`LispEvaluatorTest`/`JvmLispCompilerTest`/`WasmLispCompilerIntegrationTest`, ci-spec
`equalp-hash-table-key-fold` and `hash-table-identity-test`, and `RontoHashTableEqualpKeyTest`.

## The key read back
SBCL's rule on all four backends: `maphash` (and what lowers to it) hands back each key AS FIRST
STORED -- `"hello"`, `2.0`, `("ab" #\c)` from an `equalp` table, never the fold -- and a re-store
under a key the table already has replaces only the value, under every test (observable by `eq`). A
`remhash` then a store is a fresh entry with the new key.

- interpreter and JVM: an `equalp` table's pair is `{fold, value, key}` when the fold differs from
  the key, else `{key, value}`; `maphash` reads slot `(length - 2) * 2`, branch-free.
- WASM: the key as first stored sits in a seventh entry slot when the fold differs.

A program with no `equalp` table is byte-identical. Pinned by `testsupport/HashTableKeyPrograms`
(SBCL's output) through `LispEvaluatorTest.aHashTableHandsBackTheKeyAsFirstStored` and its
JVM/P1/component twins, and ci-spec `hash-table-key-as-first-stored`.

## The two caps
**Depth: `LispEquality.HASH_DEPTH_CAP` (64)**, folding a constant below it -- what makes a cyclic key
hashable. **Work: `LispEquality.HASH_WORK_CAP` (4096) NODE VISITS across the whole traversal** -- a
depth cap bounds HEIGHT, not SIZE, and paths through a shared graph are exponential in height (a DAG
of n shared conses cost 2^n). 4096 is 32x the `2 * 64` nodes a LINEAR key can reach. A cap may only
ever be by depth/count, never anything order- or address-dependent, or `equal` keys would stop
hashing equal. The budget is REFILLED at the start of every top-level hash and spent across the WHOLE
traversal, never handed down per branch.

- JVM: `_hash(key, depth, gas)`'s `[I` parameter. WASM: a `(mut i32)` global (`hashGasGlobalIndex`;
  `_hash`'s signature is fixed), refilled by the outermost entry, NOT restored on the way out. A
  symbol or string at depth zero folds its bytes before any of that
  (`WasmRuntimeBuilder.emitTopLevelStringFold`): 167 -> 99 instructions for a short key, a
  speed-for-size trade, so not under `--optimize=size` (but in a module with a `%string-hash`
  site, below).
- The JSON decoder builds a parsed object's record itself through
  `WasmHashTableRuntimeBuilder.emitFlatInsert` and `emitEqualPlacementHash`: a change to either
  layout or the spread changes both (`.kb/json.md`, "The wasm-GC codec").

**The `equalp` fold carries the same budget**, more sharply: it BUILDS the structure it walks (an
unbudgeted fold of a 26-cons DAG was an `OutOfMemoryError`). `RontoHashTable.FOLD_WORK_CAP` is pinned
equal to `HASH_WORK_CAP`.

**`equal` answers on IDENTITY before it recurses**, so store-and-retrieve under the SAME object
terminates. Two DISTINCT cyclic structures compared with `equal` may not terminate (ANSI leaves it
undefined).

Pinned by ci-spec `cyclic-hash-key` and `shared-graph-hash-key`,
`LispEvaluatorTest.hashTableSharedGraphKeysArePlacedInBoundedWork` (+ `compile` twins),
`RontoHashTableEqualpKeyTest.theWorkBudgetStopsBothFoldsOnASharedGraphKey`. A REGRESSION IS A HANG,
not a flaky number.

## Representation
ONE structure on all four backends: CHAINS of entries placed by the key's hash and scanned with the
test, plus the entries in INSERTION ORDER, which `maphash` walks. The interpreter and the JVM share
the class (`runtime/RontoHashTable`); WASM rebuilds it over wasm-GC arrays
(`WasmHashTableRuntimeBuilder`), and keeps a table of eight keys or fewer as a vector of pairs.

- **WASM fast paths in the chain test** (`emitEqualTest`): ask `ref.eq` before `_equal` (the call
  spills the walk's references); two `TYPE_STRING`s go straight to `_string_eq`; a small record's
  string key is looked for by identity first (literal keys read by the same literals). A table
  operand is checked in three `br_on_cast_fail`s (`headerSlotOf`), not `hash-table-p`'s seven type
  operations, and an i31 key's hash is read inline (a fixnum is its own hash). Measured on Starlark
  dict programs, 5-10% each.
- **WASM: a string keeps its hash** in its `STRING_HASH_FIELD` (0 = not yet;
  `.kb/wasm-gc-strings.md`, "Representation"), free on wasmtime's 16-byte rounding
  (`.kb/wasm-gc-object-size.md`). In a module that asks `%string-hash` (the Java run time's) the
  field is `String.hashCode()`'s number for the tables too, at every level: one fold, one memo
  (`.kb/java-frontend.md`, "A string's hash is kept by the string object").
- **WASM: a table of at most `SMALL_MAX` (8) keys is SMALL**, a record `[count, key0, value0, ...]` of
  odd length (flat is 4, trie 6), for every test but `equalp`. The pairs are scanned with no hash
  computed; the ninth key turns the table FLAT. `maphash` walks the record in place with its count
  read once, so a walk reads the keys it started with whatever it stores or removes
  (`HashTableCopyPrograms` pins it on all four). `equalp` tables stay flat (entries keep fold and
  key). Why: a parsed two-key JSON object was 1,128 bytes as sluice's `PluginHeap` charges and is 424
  small (`.kb/json.md`, "The wasm-GC codec"); lookups 7-8% less fuel, large tables unchanged. Not on
  the JVM/interpreter: their entry is one pair array, and no consumer measured them.
- FLAT: power-of-two buckets linked through `next` (a bucket mixes hashes), doubling past three
  quarters full, plus an order array. A removal kills its order slot; the order compacts once half
  its slots are dead, so `remhash` is O(1) amortised (unlinking from an order list was far slower on
  a large `eq` table; `RontoHashTableTest` pins the dead slots staying until half are dead). A table
  nobody copies stays flat all its life; the first copy makes it a TRIE, `clrhash` flat again.
- An entry keeps the hash it was placed by, so growing and converting never hash again. Bucket index
  and trie path read `spread(h) = h ^ (h >>> 16)`, HashMap's: a bijection, so two keys share a trie
  chain exactly when their hashes are equal; a double's hash, often zero below bit 20, takes its low
  bits from the high half. WASM cuts it to 30 bits (an i31).
- The PAIR is what readers outside the table code see (JVM/interpreter: an `Object[]` reached only
  through the class -- `maphash`, the Java bridge's `tableEntries`, `_jtab`, `RontoHttpClack`'s
  `:headers` through `RontoHashTable.put`). Anything but a `RontoHashTable` fails at the first
  `gethash`.
- WASM: a `TYPE_CELL` box (so `consp` is nil) holding a header `cons (count . record)`, the record a
  `TYPE_HASH_BUCKETS` array told apart by `array.len`. General arrays share the box, so
  `hash-table-p` is `ref.test TYPE_CELL` PLUS the header-car test. The functions reuse
  `TYPE_CALLABLE_BASE` signatures (an integer travels as an i31), so no type is added, and the shaker
  drops whichever a module never calls.
- `maphash` walks INSERTION ORDER on all four backends: a re-store keeps the key's place, a key
  removed and stored again goes last. The walk is a snapshot, so a store during it does not change
  it.
- `LispEquality.hash` / `.equal` sit in the ROOT package next to each other because they must agree;
  conses and instances are folded by `LispEquality` itself, not their own `hashCode`.
- WASM `FUNC_HASH` must agree with `_equal`: strings/symbols fold content bytes because `_equal`
  compares via `_string_eq`, not interned offsets (`.kb/json.md`); constant-0 fallback for
  identity-compared values. The depth global is emitted only for a hash-using program; other modules
  stay BYTE-IDENTICAL.
- An INSTANCE key in an `equal` table folds layout + slot hashes, so two separately built instances
  with equal slots find each other (ci-spec `instance-print-syntax-and-identity`) -- and a
  BACK-REFERENCE makes it the WORST CASE for the work budget. In an `eql`/`eq` table they are two keys.
- A GENERAL ARRAY key is the opposite: identity -- except a bit vector, folded by its elements
  ([array-literals.md](array-literals.md)). On the JVM a general vector is an `ArrayList`, whose own
  `hashCode` walks the elements, so `_hash` asks `System.identityHashCode` explicitly (else a vector
  holding itself overflows and a vector grown after storage loses its entry;
  `JvmLispCompilerTest#compileAndRunAVectorKeyHashesByIdentity`).
- A HASH TABLE key is identity under every test on every backend: `RontoHashTable` overrides neither
  `hashCode` nor `equals`, and `_hash` asks `System.identityHashCode`
  (`JvmLispCompilerTest#compileAndRunAHashTableKeyHashesAndComparesByIdentity`, ci-spec
  `hash-table-as-hash-key`). A rank-2 array, a packed vector, a structure and a fill-pointer string
  mutated after storage in an `eq` table keep their entry on all four.

## Copies share structure

**`rontolisp::%copy-equal-table` -- the copy every Clojure `assoc`, `dissoc`, `merge` and set
`conj`/`disj` takes (`.kb/clojure-frontend.md`, "The copy a map verb takes") -- is native on all four
backends and shares the table's structure: O(n) the first time a table is copied, O(1) after it, and
a store into either side O(log n).** A copying loop made a map grown one `assoc` at a time O(n^2)
(instaparse's grammar load).

- The first copy turns the source into a TRIE: a hash array mapped trie of hash chains (32 ways a
  level on the JVM, 16 on WASM so a bitmap fits an i31) plus the entries in insertion order as
  Clojure's persistent vector. Source and copy then hold it under FRESH edit tokens; a node or entry
  changes in place only when it carries the table's own token (Clojure's transient ownership),
  anything else is copied along its path first, and a shared entry's pair is cloned before its value
  changes. So neither side changes in place what the other reads.
- A removal kills the entry's order slot; the trie rebuilds once half are dead -- amortised O(1) along
  one line of copies, though copies branching from one table at the threshold each pay the rebuild.
- Another test's table is re-placed key by key under `equal`, each key as first stored.
- THREADS (the `RontoHashTable` javadoc): reading writes nothing; a copy writes one volatile field of
  its source (`repr`), replacing the shape by one of the same entries, so a reader on another thread
  works on whichever shape it read -- the flat one is never changed again. No reader may see the
  source's storage change under it: a Clojure map shared by Ring request threads is read and copied
  by all of them at once (`RontoHashTableTest#threadsCopyingAndReadingOneTableLeaveItUnchanged`).
- Common Lisp tables, never copied, stay flat and pay nothing.
- WASM: a map grown by tens of thousands of `assoc`s leaves every replaced path for the collector,
  and wasmtime's copying collector rescans the live heap, so large maps cost progressively more than
  on the JVM. The clojure-spec pin grows 20,000 for that reason.
- Pins: `testsupport/HashTableCopyPrograms` (insertion order, a copy's independence, eql and equalp
  copies, 50,000 keys one copy and one store at a time) through
  `LispEvaluatorTest#aHashTableWalksInInsertionOrderAndACopySharesItsStructure`, its JVM twin and both
  WASM twins; `RontoHashTableTest` (a random workload against one `LinkedHashMap` each, 200,000
  copy-and-store steps under a timeout, eight threads over one table); clojure-spec
  `a-map-grown-one-assoc-at-a-time-shares-its-table`. A REGRESSION IS A HANG.

## The identity-hash slot (WASM)

**Invariant: a wasm-GC reference has no address, so an object's identity hash lives IN the object,
and only in a module that can key by identity.** In a module that makes an `eq`/`eql` table, one with
no `:test` included (`Ctx.identitySlots` is `EVERY`, the same answer that tags the counts) `TYPE_CONS`, `TYPE_CELL`,
`TYPE_CLOSURE` and `TYPE_INSTANCE` carry a trailing `(mut i32) ihash`, `0` until first keyed. Every other module keeps
the narrower structs byte for byte, but one that keeps the numbers of its Java objects there (`OBJECTS`, below).

- **Every allocation goes through `WasmEmitHelper.emitNewCons/emitNewCell/emitNewInstance`**, which
  push the slot's `0` exactly when the type section declares it. A site spelling its own
  `struct.new` compiles clean and fails validation in identity-table modules only; static builders
  get the answer as an explicit `IdentitySlots identityHash` parameter.
- **`_ihash`** (`WasmIdentityHashRuntimeBuilder`, a constant-0 stub in other modules): on `0` assigns
  `fmix32(++seq)` -- murmur3's finalizer is a bijection, so a value of 1 or more never mixes to the
  unassigned `0`, and it spreads consecutive assignments over the low bits a bucket mask reads. A
  non-aggregate falls through to `_hash`. The hash never moves once assigned.
- **Who calls it**: an `eq`/`eql` table's placement, and `_hash`'s `TYPE_CELL` arm in a slotted
  module, so a vector or table key of an `equal` table -- whose `equal` IS identity -- is placed by it
  too. A cons in an `equal` table still hashes structurally. Clojure collection keys get it through
  `%clojure-key-reps` (`.kb/clojure-frontend.md`, "Structural keys").
- **`%identity-hash`** (`LispNames.IDENTITY_HASH`) answers the hash an eq table places an aggregate
  by, a signed 32-bit integer (`System.identityHashCode` on the JVM and interpreter). A module calling
  it carries the slot (`LispMacroExpander.programHashesByIdentity`). An atom's answer is unspecified.
  The Clojure front end's `hash` reads it (`.kb/clojure-frontend.md`, "Hashes"). Pinned by
  `WasmLispCompilerIntegrationTest.compileAndRunIdentityHashReadsTheSlotAModuleCallingItCarries` and
  its `LispEvaluatorTest`/`JvmLispCompilerTest` twins.
- **`TYPE_CLOSURE` carries the slot too** (third field, `WasmEmitHelper.emitNewClosure` at every
  closure-allocation site). Pinned by
  `WasmLispCompilerIntegrationTest.compileEqHashTableWithManyClosureAndPackedArrayKeysStaysHashed`.
- **`%identity-slot`** (`LispNames.IDENTITY_SLOT`, wasm only) is the number of a Java object kept in the slot of a
  module that hashes nothing by identity: every carrier but the cons has the slot (`IdentitySlots.OBJECTS`), `_ihash`
  is `buildNumbers`, and no table, nor `_hash`, reads it ([java-frontend.md](java-frontend.md), "An object's identity
  number on wasm"). The three shapes' rec groups stay apart: `WasmStructShapeTest`.
- **A packed array stays in bucket 0 -- a measured, documented decision, not an oversight.**
  `TYPE_FARRAY` could carry the slot, but its `struct.new` sites include the `--simd` kernel runtimes,
  which do not thread an `identityHash` flag, so the blast radius reaches another backend. The packed
  INTEGER vectors are bare wasm `array`s -- the value IS the array reference -- so a slot means
  wrapping every packed integer vector in a struct, a representation change at every access site.
  Nothing in the corpora keys a table by a packed array, so both keep `_hash`'s constant-0 fallback
  until something measures otherwise.
- **Cost** (`.kb/wasm-gc-object-size.md`): free in wasmtime's heap layout but not in V8's without
  pointer compression -- the reason for the gate; plus module bytes at every cons allocation site.
  Without the slot, an `eq` table of n fresh conses was an n-entry chain (quadratic fill).

Pinned by `WasmLispCompilerIntegrationTest.compileEqHashTableWithManyAggregateKeysStaysHashed`
(300,000 identity keys; under bucket 0 the runner's wasmtime timeout cuts it -- A REGRESSION IS A
HANG), `LispEvaluatorTest.eqHashTableWithManyAggregateKeysStaysHashed` / the JVM twin, and ci-spec
`identity-hash-table-many-aggregate-keys`.

## Printing
`#<HASH-TABLE :TEST EQUAL :COUNT n>` on all four backends, nested included (ci-spec
`hash-table-print-syntax`, `hash-table-identity-test`). No entry content; SBCL's trailing identity
hash is deliberately absent (`.kb/emitted-output-determinism.md`).

- `:TEST` is the test LOOKUP IMPLEMENTS, from the same place as `hash-table-test`; one whole constant
  per test, not assembled at run time.
- JVM: the printer arm is keyed on `JvmHashRuntimeBuilder.MAP_CLASS` = `runtime/RontoHashTable`, a
  class no `java:` call answers -- the discriminator `_hashP` shares, so a host map stays a host
  object.
- WASM: the non-array arm of the shared `TYPE_CELL` branch. **That branch must RETURN for every
  cell** -- a cell falling out lands in the cons tail, prints `" . "` and re-enters the printer on the
  SAME value: an unrecoverable `call stack exhausted` trap that also loses buffered stdout. The count
  sits behind a `ref.test i31` so a non-table cell prints `0`.

## `with-hash-table-iterator`
A MACRO, like `with-package-iterator`: the name is bound by `flet` to a local FUNCTION, not CL's
`macrolet`, so the iterator can be passed as a value. It lowers to a `let` over a SNAPSHOT alist plus
an `flet` answering `(values t key value)`, then the one value nil -- the snapshot avoids a
per-backend cursor. An entry added or removed DURING the walk is not seen. The walk is in `maphash`'s
insertion order, as LOOP's `being the hash-keys` is, the same snapshot (both newest first until
2027-01-01): the page keeps "the order is unspecified", but a library's output shows it, and lisp-unit's,
fiasco's and plump's then equal SBCL's (ci-spec's `being the hash-keys` lines). Not equal: a key added
after a `remhash`, which takes the freed place in SBCL and the end here.
Internal variables are named after the ITERATOR (`__whti_<name>`), not gensyms, so nesting shadows as
the iterator names do and the form is identical across backends. The prefix goes on the MEMBER: an
uninterned name gives `#:__whti_G1`, a qualified one `P::__whti_N` -- spliced onto the whole name, a
gensym's `#:` made `__whti_#` a package once the expansion reached the compilers' resolver.

Tests: `LispEvaluatorTest.evalWithHashTableIterator`, `JvmLispCompilerTest`/
`WasmLispCompilerIntegrationTest`'s `*SharpLAndCommaDotAndWithHashTableIterator`, ci-spec
`sharp-l-comma-dot-and-hash-table-iterator`.
