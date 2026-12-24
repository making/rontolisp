# The literal sequence conversions are shared callees, not per-site code

**Invariant: no literal `(coerce x 'list/'string/'vector)` site -- including the
string/vector dispatch every generic sequence lowering wraps its scan in -- emits the
conversion body inline when the program carries the shared conversions (`%seq-to-list`,
`%seq-to-string`, `%seq-to-fresh-string`, `%seq-to-vector`, `%seq-list-to-vector`). The program
carries each at most once.**

Precedent: [[subseq-runtime]] (its mechanics first; this file is the deltas),
[[string-write-runtime]], [[wasm-shared-coercion]], [[format]]'s `%fixed-decimal`.

## Mechanism
- Two `LispMacroExpander` builders reach a conversion: `seqResultDispatchForm` (`reverse`,
  `remove`/`substitute`/`remove-duplicates` families, the `sort`/`stable-sort` string wrap) and
  `seqAsListForm` (`position`/`find`, `count`, `every`/`some`/`notany`/`notevery`, `reduce`'s
  keyword forms). Inlined, a conversion is KB-scale wasm-GC PER SITE.
- `LispMacroExpander.seqConversionWrappers(wasm)` answers the definitions. A sequence
  is READ by one loop, `%seq-to-list`'s backwards `aref` scan (a string is one more vector to it),
  and a string BUILT by one, `stringOfList` over `%reversed-chars-to-string`
  ([map-family.md](map-family.md)). **Trap: none may contain a literal `coerce` form** -- that
  re-enters the routing forever -- **nor a `map`**, whose arms for the other kinds of sequence come
  along dead.
- **Two string conversions, and the backend says which holds the loop.** A program-written
  `(coerce x 'string)` answers a mutable string (`%seq-to-fresh-string`), a sequence operator's
  result an immutable one (`%seq-to-string`, designator `%seq-string-result`). The loop is in the
  one the backend's `%reversed-chars-to-string` answers as it is -- wasm the mutable, the JVM the
  immutable -- and the other is `%normalize-string` / `%str-fresh` of its answer.
- `%seq-list-to-vector` is `%seq-to-vector`'s fill, called directly where the value is a list for
  certain (`answersList`: the dispatch's collected result, a `(map 'list ...)`, so every
  `(map 'vector ...)`). Without it such a program carries the reading of the other sequences:
  `(map 'vector #'char-code x)` 6,902 B before the loops were shared, 7,827 routed through
  `%seq-to-vector`, 6,703 now. A defun on the JVM; on wasm the runtime's `_list_to_vec` ("The
  vector's fill on wasm" below).
- **Trap: an ordering comparison of a loop variable costs a small program its bignum arms**
  (`_big_cmp`, `_limb_cmp`, `_rat_cmp_bits`). The scan ends on `(eql i 0)`, not
  `(< i 0)`: 356-378 B less of the small programs at the default level, 7-9 of a Worker.
- An element that is no character is `%check-character`'s unnamed `CHARACTER` type-error (the
  conversion serves any operator). wasm places the `CHARACTER` text only where one can be raised:
  **an operator whose lowering builds a string joins `STRING_CONVERSION_USERS`**
  (`convertsToString`, asked by `WasmOperandTypes.characterChecked`), beside
  `SEQ_CONVERSION_USERS`.
- ONE routing point: the compilers' `coerce` case calls `expandCoerce(cons, arraysExist,
  helpersPresent)` with `helpersPresent = ctx.functions.containsKey(%seq-to-list)`;
  `expandComputedCoerce` routes each arm the same way. Without them the inline lowering
  returns, so an under-predicting gate costs sharing, never correctness -- which is why
  `expandMap`'s `'vector` path returns a coerce FORM instead of pre-expanding it.
- **Injection is the BACKEND's**, right after `BuiltinFunctionWrappers.generate`, gated by
  `LispMacroExpander.programUsesSeqConversion` (`SEQ_CONVERSION_USERS`; `nreverse` deliberately
  off it). They always travel together.
- **The backends gate differently** (as `%subseq-runtime`): wasm on the name scan alone, the JVM
  additionally on `programUsesAnyArrayOp` since the vector arms name `aref`/`%aset`/`make-array`.
- The interpreter never routes -- `LispEvaluator`'s `coerce` case calls the one-argument
  `expandCoerce`; its own half is [[seq-coerce-runtime]] (Java, for SPEED).
- A site keeps its own scan loop with `:test`/`:key` inlined at a small marginal cost;
  whole modules shrink by a double-digit percentage.

## The vector's fill on wasm (2026-12-24)
`_list_to_vec` (`WasmBulkRuntimeBuilder.LIST_TO_VECTOR`): `_seq_len`, which refuses a dotted list and
names `length` in the report, `array.new_default`, one loop over the cells, `_vec_of`. As a defun it
stored through the generic `%aset` and stepped by the generic `+`, so a program with no array of its own
had both. No gate finds an array by the injected definitions: every scan for `make-array` / `%aset`
reads the source program.

- **Trap: a second caller of a helper that had one is a loss there.** With `_vec_of` as it was, a
  header and a `_vec_sync` call, hello-clack's Worker grew by 20 B: its one call had held the body.
  What pays is that every maker of such a vector calls it, not that fewer do: the JSON parser's
  arrays, `make-array` of a dimension proven an integer, and over characters its twin `_charvec_of`
  (`_rev_chars_to_string`, `_subseq_str` of a character vector). A string in string form holds no such
  vector and is a cell of its own (`WasmArrayRuntimeBuilder.emitNewStringFormCell`).
- Both make the cell with its storage and meta fields, so a module whose vectors all come from them
  has no `_vec_sync` (145 B). Each is under `WasmInliner`'s 64 B, so that a lone call still takes it.

Raw / `gzip -9`, `7e4267ad2` without and with it, no module larger raw (the default level's part of the
small programs is [optimize-dead-code-elimination.md](optimize-dead-code-elimination.md)'s "Where it is
the only move"):

| | before | after |
| --- | ---: | ---: |
| `(coerce l 'vector)` | 5,268 / 2,371 | 3,989 / 1,719 |
| `(reverse s)` | 7,084 / 3,126 | 6,395 / 2,874 |
| `(reverse v)` | 6,646 / 2,943 | 5,555 / 2,543 |
| `(reverse s)` under a `handler-case` | 23,428 / 8,898 | 21,182 / 8,081 |
| zlib, `--optimize` | 114,390 / 35,245 | 114,226 / 35,169 |
| zlib, `--optimize=size` | 61,138 / 27,594 | 61,023 / 27,615 |
| httpbin's Worker | 123,673 / 55,015 | 123,363 / 54,961 |
| `examples/java/http/Server.java`'s | 161,329 / 77,176 | 160,966 / 77,104 |
| hello-clack's | 610,884 / 257,746 | 610,583 / 257,677 |
| hello-ningle's | 1,202,508 / 478,941 | 1,202,045 / 478,286 |
| hello-mvcfn-spring's (on `ddb895e1c`) | 634,505 / 390,316 | 634,039 / 390,197 |

The 71 small programs: 636,547 -> 612,796 raw at the default level, 580,144 -> 563,198 at
`--optimize=size`, none larger at either; their JVM classes are the same bytes.

**Behind `am.ik.wasm.WasmCallSites` the makers earn less, and one program grows.** That pass gives
`_vec_sync` the header where every caller builds one, a shared maker by itself. At `ff642a00b`, with
the copies by `tee` ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A copy the
forward propagation takes"): the 71 programs 633,211 -> 610,711 and 576,274 -> 560,326; a `json-parse`
under a `json-stringify`, 36,681 B, is 21 B larger, 15 at the size level (`gzip` 18 and 1 smaller): four
makers, whose header `_vec_sync` took for 27 B where `_vec_of` and `_charvec_of` are 100. Workers:
httpbin's 120,465 / 54,378 -> 120,213 / 54,330, hello-clack's 581,281 / 251,068 -> 580,622 / 250,862,
hello-ningle's 1,137,410 / 467,022 -> 1,135,285 / 466,178.

## The computed-coerce fall-through is a `typep`, coupling two gates
A computed result type's leftover arm is `(if (typep x spec) x (error ...))`, a call to the
shared `%typep-runtime` defun that `expandTopLevelDefinitions` injects only when
`LispMacroExpander.needsRuntimeTypep` says so -- and that scan sees the SOURCE program, never
the injected wrappers. Three things must stay in step:
- the scan counts a computed `coerce` beside a computed `typep`, and `(function coerce)` beside
  `(function typep)`, including inside QUOTED data (`BuiltinFunctionWrappers.referencesFunctionValue`);
- `#'coerce` is in `REFERENCE_GATED_FUNCTIONS`, injected only for a program naming it;
- the `#'map` wrapper dispatches onto three LITERAL coerces, riding the EVAL runtime's gate, so
  no reference scan could see it coming.

## Tests
`LispMacroExpanderTest.aCoerceSiteIsOneCallWhenTheProgramCarriesTheSharedConversions`,
`.theSharedConversionsAnswerTheSameThingAsTheInlinedOnes`,
`.theSeqConversionGateNamesTheOperatorsThatCanReachAConversion`;
`WasmLispCompilerTest.aSequenceOperatorSiteDoesNotCarryItsOwnCopyOfTheSharedConversions` (byte
budgets). Behavior stays pinned by the sequence cases in `ci-spec.yaml`, `LispEvaluatorTest`,
`JvmLispCompilerTest`, `WasmLispCompilerIntegrationTest`, `ExamplesE2eTest`.
