# The literal sequence conversions are shared callees, not per-site code

**Invariant: no literal `(coerce x 'list/'string/'vector/'simple-vector)` site -- including the
string/vector dispatch every generic sequence lowering wraps its scan in -- emits the
conversion body inline when the program carries the shared conversions (`%seq-to-list`,
`%seq-to-string`, `%seq-to-fresh-string`, `%seq-to-vector`, `%seq-list-to-vector`, and
`%seq-to-simple-vector` for a site that asks for it, `programRebuildsVector`). The program
carries each at most once.**

Precedent: [[subseq-runtime]] (its mechanics first; this file is the deltas),
[[string-write-runtime]], [[wasm-shared-coercion]], [[format]]'s `%fixed-decimal`.

## Mechanism
- Two `LispMacroExpander` builders reach a conversion: `seqResultDispatchForm` (`reverse`,
  `remove`/`substitute`/`remove-duplicates` families, the `sort`/`stable-sort` string wrap) and
  `seqAsListForm` (`position`/`find`, `count`, `every`/`some`/`notany`/`notevery`, `reduce`'s
  keyword forms). Inlined, a conversion is KB-scale wasm-GC PER SITE.
- `LispMacroExpander.seqConversionWrappers(wasm, speed)` answers the definitions. A sequence
  is READ by one loop, `%seq-to-list`'s backwards `aref` scan (a string is one more vector to it;
  on wasm at the speed levels a runtime function, "The list of a vector on wasm" below),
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

- **Trap: a second caller of a helper that had one is a loss there.** Alone it held the body, and
  `WasmCallSites` gives a function what every caller does around it. What pays is that every maker of
  such a vector calls `_vec_of`, not that fewer do: the JSON parser's arrays, `make-array` of a
  dimension proven an integer, a literal, and over characters its twin `_charvec_of`
  (`_rev_chars_to_string`, `_subseq_str` of a character vector). A string in string form holds no such
  vector and is a cell of its own, its fields null (`WasmArrayRuntimeBuilder.emitNewStringFormCell`).
- **And that nothing reads the fields back off a header**: with that function (145 B) left for the
  other arrays, 4 to 16 of the 71 small programs were larger than without the makers. `_arr_of` makes
  those with their fields ([adjustable-arrays.md](adjustable-arrays.md), "What an element access
  costs").

Raw / `gzip -9`, `f28f06512` without and with the makers and the copies by `tee`
([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A copy the forward
propagation takes"):

| | before | after |
| --- | ---: | ---: |
| `(coerce l 'vector)` | 5,225 / 2,351 | 3,995 / 1,738 |
| `(reverse s)` | 7,064 / 3,126 | 6,407 / 2,892 |
| `(reverse v)` | 6,562 / 2,930 | 5,553 / 2,540 |
| `(reverse s)` under a `handler-case` | 22,094 / 8,570 | 21,125 / 8,203 |
| zlib, `--optimize` | 111,310 / 35,167 | 111,129 / 34,983 |
| zlib, `--optimize=size` | 59,351 / 27,333 | 59,129 / 27,191 |
| httpbin's Worker | 120,326 / 54,414 | 120,077 / 54,326 |
| `examples/java/http/Server.java`'s | 156,951 / 76,027 | 156,597 / 75,916 |
| hello-clack's | 581,388 / 251,678 | 580,684 / 251,014 |
| hello-ningle's | 1,138,373 / 467,314 | 1,136,297 / 466,473 |
| spring-boot-webmvc's, the peepholes' last run in it too | 3,107,656 / 1,828,731 | 3,101,519 / 1,828,573 |

The 71 small programs: 622,850 -> 602,697 raw at the default level, 567,859 -> 552,098 at
`--optimize=size`, none larger at either; their JVM classes are the same bytes.

## The list of a vector on wasm, at the speed levels (2026-12-31)
`_vec_to_list` (`WasmBulkRuntimeBuilder.VECTOR_TO_LIST`, spelled `%vector-to-list` in `%seq-to-list`'s
body) lists a vector from its last element down, so the conses come out in order. A vector with storage of
its own is read off the storage, its fill pointer the length; a string's bytes, or those a string in string
form holds, are decoded backwards where they stand; a packed vector and a view go element by element. The
scan it stands for made an `aref` an element -- `_idx_ref`, then `_arr_get` or `_str_char_at` -- and is what
`count`, `reduce` with a keyword, `every` / `some`, `remove` / `substitute` and a `:key` over a sequence pay
per call ([seq-coerce-runtime.md](seq-coerce-runtime.md)).
- **It takes every representation.** With the packed vectors and the views left to the scan, the scan stayed
  in every module: +452 B, and a packed vector no faster.
- **Not at the size levels**, where the scan shares its calls with the module's other accesses: with a body
  that makes the same calls, httpbin's Worker +61 B and a jzon parse and stringify +83, a program with no
  other access -120 to -630. "The list of a vector at the size level" below.
- The sequence is a snapshot, as before: a function that changes it during the walk is not seen by the walk
  (SBCL's walks in place).

A thousand elements, 3,000 calls, ms, the least of five (load 25 on 64 cores), before and now with
`_vec_ref` ([string-index-cost.md](string-index-cost.md), "In place"):

| | before | now |
| --- | ---: | ---: |
| `count` of a string in string form | 182 | 74 |
| the same of 5 characters, 600,000 calls | 265 | 107 |
| of a general / a packed vector | 58 / 87 | 35 / 46 |
| `every` of the string / the vector / the packed one | 221 / 54 / 84 | 109 / 32 / 43 |
| `some`, true of the first character | 157 | 49 |
| `reduce` with a `:key` over the string | 214 | 108 |
| `remove` / `substitute` of a character in it | 271 / 302 | 171 / 170 |
| the program, raw / `gzip -9` | 23,132 / 10,087 | 21,825 / 9,450 |

`(every #'characterp s)` alone 5,071 -> 4,029 B. A list costs what it did.

Pinned by the fuel of `WasmLispCompilerIntegrationTest#aCharacterVectorIndexAgreesAcrossTheFourSpellings`
and, over every representation, by `#compileCharVectorEltAndCoerce`.

**Not making the list, measured and not taken** (2026-12-31, as above, CPU ms):
- An index walk at each site, as `position` has it (`every`, `some`, `count-if`, `reduce`, written out by hand):
  slower wherever the walk goes to the end, for the maker of the list reads the storage in place and an
  `aref` an element does not. The list against the walk, over a string in string form: `every` 87 / 138, `some`
  true of none 124 / 154, `count-if` 126 / 173, `reduce` with a `:key` 170 / 193; over a vector 92 / 77; over a
  list 40 / 45 and 58 / 42. An early exit alone gains, `some` true of the first character 70 / 0. A site is 873 to
  1,190 B more at the default level, 49 to 180 at the size level.
- A count kept by `_str_position`, for `count` of a character in a string: 110 -> 13, of a literal one
  88 -> 19, with bounds 141 -> 13, of 3-byte characters 132 -> 32; a written `make-string` 97 and a vector as
  before. 289 to 303 B more at the default level in a program that looks for no character by `position`, 74 in one
  that does.

## The list of a vector at the size level (2026-12-31)
**The scan over `aref`, stepped by the generic difference only in a module that has it anyway.** A call of
`_rat_sub` is 3 B less than the step in place, and brings some 500 with the bignum arm where nothing else calls
it: a program was larger at the size level than at the default one. `am.ik.wasm.WasmIndexSteps` steps the index of
`%seq-to-list` in place (`ref.cast i31; i31.get_s; i32.const 1; i32.sub; ref.i31`) where that leaves `_rat_sub`
unreached: asked of the whole module, in front of the type fold, as `WasmRepeatedCalls` is
([cons-access-runtime.md](cons-access-runtime.md)). Every other module is the same bytes: hello-clack, hello-ningle,
httpbin, jzon, spring-di.

| `--optimize=size`, raw | before | now | the default level |
| --- | ---: | ---: | ---: |
| `(every #'alpha-char-p string)` | 6,812 | 6,271 | 6,443 |
| `(every #'evenp list)` | 2,321 | 1,845 | 1,661 |
| `(some #'digit-char-p string)` | 3,190 | 2,645 | 2,813 |
| `(reverse string)` | 6,673 | 6,099 | 6,401 |
| `(count #\a string)` | 3,106 | 3,013 | 3,307 |
| `(reduce #'+ string :key #'char-code)` | 5,577 | 5,462 | 5,775 |

- CPU ms of 3,000 calls over 1,000 characters at that level, the least of five: `every` 174 -> 158, over a simple
  vector 131 -> 117, `count` 226 -> 187.
- **In place in every module** is not taken: hello-clack +4 B, jzon +18 (its other copy of the scan, of
  `make-array`'s `:initial-contents`, is then no longer the same body), httpbin -4. With the index an i64 +17, +31
  and +8.
- Pinned by `WasmLispCompilerTest#aSequenceOperatorSiteDoesNotCarryItsOwnCopyOfTheSharedConversions`.

## What `coerce` answers
**An object of the type is itself; any other is what the type's family converts it to; what is then not
of the type is the `type-error` over the object and the type as written.** SBCL 2.2.9 is the oracle, a
literal and a computed type take one rule, all four backends (ci-spec
`coerce-to-a-computed-result-type`). A type nothing converts to built a vector of the elements until
2026-12-25: `(coerce "x" 'integer)` was `#(#\x)`, `(coerce 97 'character)` 97.
- The families: `list`, `cons`, `null`, `sequence`, the strings, the arrays of rank 1, the floats,
  `complex`, `character` (the function's own conversion), `function`, and `and`, by its first sequence part.
- A string, a bit vector and a packed vector are a `vector` and no `simple-vector` or `(vector t)`, which
  rebuild them (`rebuildsVector`). So a library's `(coerce LIST 'simple-vector)` is spelled `'vector`: the
  same answer without that question.
- The length a vector type spells is the dimension, a fill pointer or not, and a packed builder makes a new
  vector of whatever it is handed. So `ConcatenateForms.resolvedCoerce` asks `typep` first for a packed type
  and for a sized one that is not simple, and rebuilds what is not of it as the simple type. The interpreter
  reads a computed type through it too, a compiled dispatch asks `typep` by itself: they agree while it does.
- A literal array of the type is the answer as written (`isLiteralOfArrayType`, asked by
  `ConcatenateForms.resolvedCoerce`), its length included: local-time spells
  `(coerce #(0) '(simple-array (signed-byte 32) (1)))`, 96 B of the ningle worker, 7 of which the `typep` of
  a packed type took back.
- **The signal is `%operand-type-error`**, which no gate has to see. `coerce` can name any type, so its report
  spells the name (`OperandTypes.landingKind`): only `SEQUENCE` and `CHARACTER` land as kinds, whose text a
  wasm module holds for the operators that land with them. The JVM's funnel-typed rename would read a
  trailing `NUMBER` as `REAL`, for a computed type at run time too (`emitOpTypeErrOfComputedType`).
- **Trap: a value handed to `typep` that may be an instance keeps the table of the classes, 3 KB of a wasm
  module**, and whatever the format runtime makes a string of reaches `%seq-to-string`. So a computed
  `coerce` answers its list, character, string, complex and function arms ahead of the last `typep`: with
  one check behind them all a program holding a computed `coerce` and a `handler-case` grew by 4,311 B.
- A computed `coerce` has the `character` arm where the program has that function: the prelude splices it
  where the type can be met unspelled (`type-of`, `array-element-type`, the reader, a symbol builder).
  Without that gate every computed `coerce` warned of an undefined `character`.
- **Different from SBCL, on purpose**: `(coerce '(1) 'array)` builds a vector; elements are not checked
  against `bit`, as `make-array`, `(setf aref)`, `concatenate` and `map` do not; `(or null cons)` converts
  nothing; `'bignum` takes a fixnum; the expected type of a failed `character` or `sequence` conversion is
  that name, SBCL's a compound.
- Error data alone differ between the backends: over no function designator a compiled `'function` names
  `NIL`, and a computed `'cons` of an empty sequence `NIL`.

Raw / `gzip -9`, 2026-12-25, `p` a parameter:

| | before | after |
| --- | ---: | ---: |
| `(coerce p 'integer)` | 463 / 372 | 632 / 485 |
| the same, its error printed by a `handler-case` | 2,173 / 1,208 | 18,462 / 7,808 |
| `(coerce p 'vector)` there | 19,052 / 8,101 | the same bytes |
| `(coerce p 'simple-vector)` of a list | 5,403 / 2,682 | 5,409 / 2,686 |
| `(coerce p ty)` | 9,189 / 4,995 | 9,148 / 4,967 |
| the same under a `handler-case` | 109,185 / 44,276 | 109,466 / 44,384 |
| `(coerce p '(simple-array (unsigned-byte 8) (*)))` of a list | 2,019 / 1,271 | the same bytes |
| `(coerce p '(simple-array character (*)))` of a string and a list | 6,397 / 3,263 | 6,928 / 3,531 |

The second row is the printer of the error's datum, which any operator that can signal one brings; the last,
the copy of a string that is not simple, which `'simple-string` always had. The workers and spring-di shrink
by 14 to 46 B raw.

## The computed-coerce checks are a `typep`, coupling two gates
A computed result type is asked of the object first and of what the conversions built last, calls to the
shared `%typep-runtime` defun that `expandTopLevelDefinitions` injects only when
`LispMacroExpander.needsRuntimeTypep` says so -- and that scan sees the SOURCE program, never
the injected wrappers nor what a lowering makes of a call. These must stay in step:
- the scan counts a computed `coerce` beside a computed `typep` (with an environment argument too),
  and `(function coerce)` beside `(function typep)`, including inside QUOTED data
  (`BuiltinFunctionWrappers.referencesFunctionValue`);
- `#'coerce` is in `REFERENCE_GATED_FUNCTIONS`, injected only for a program naming it;
- a `coerce` to a literal type of no family (`(integer 0 10)`, `(or integer string)`)
  is decided where it is written (`checkedCoercion`), its `typep` a literal one;
- the check reads the type as the builder does, a `deftype` in the element type included
  ([declarations-type-checks.md](declarations-type-checks.md)).

## A result type read at run time builds its sequence, and calls no `typep`
**The result type of `map`, `merge` and `make-sequence` names a sequence or is an error (CLHS), so the
lowering has no "already of that type" arm.** `expandMap`, the `#'map` wrapper and the prelude's `merge`
collect a list and hand it to `(%list-as-sequence list type 'map)`; a computed `make-sequence` is a call
of its wrapper. Both read the type through `%deftype-alias`, and a type naming no list, string or vector
type is the operator's `SEQUENCE` type-error over the type as given, for a literal one too. Sent through
the computed `coerce`, a `map` called a `%typep-runtime` no gate injected and a `merge` carried one.
- Compile paths expand `%list-as-sequence` in place (`expandListAsSequence`); the interpreter binds a
  function (`Environment.listAsSequenceBuiltin`), since a `map` site's expansion is memoized
  ([interpreter-expansion-memo.md](interpreter-expansion-memo.md)) and a later `deftype` must count.
- An alias needs `%deftype-alias` alone: a program computing no other type gets that resolver with the
  aliases of a sequence type it spells (`RuntimeDeftypeTable.ofSequences`), no typep runtime
  (`readsSequenceTypesAtRunTime`; `#'map` and an evaluated `map` count).
- The vector is `%make-array-et`'s of the element type, filled. The prelude splices that helper for a
  program that computes such a type (`buildsVectorOfComputedType`: a computed `coerce` and `concatenate`
  too) that can name a packed vector (`namesPackedVectorType`: the source spells a packed element type, and
  its data `vector`, `array` or `simple-array`, or it calls `type-of` or the reader); any other builds a
  general vector or one of bits. The element type alone is no sign: `(coerce n ty)` with `'single-float` in
  the data converts a number, and the dispatch opens every packed arm of a program with arrays (+1.5 KB,
  parse-number's +3.4 KB) even where the shaker then drops the dispatch itself.
- **Bits need the program to be one that has them** (`makeArrayElementTypeCodes`), and a computed type is
  no `'(vector bit)` a scan of quoted specs meets: any bit vector's name in quoted data or behind a
  `deftype` counts (`namesBitVectors`) where such a type is computed. Without that J and W built a general
  vector for `(map ty ..)` of `'(list bit-vector)`, unseen beside any `#*10`: ci-spec
  `a-bit-vector-type-only-data-names-builds-a-bit-vector`.
- **A length the type spells is checked** (`LispNames.sequenceTypeLength`; an integer behind `array` is a
  rank), by a type-error over the length the result has, `(eql n)` expected, SBCL's of `make-sequence`: at
  a literal type by a comparison there (`sizedSequence`), none where the type spells none, at a computed
  one by `%sized-sequence`, which the prelude splices where such a type is computed and the data can spell
  a length (`spellsSequenceLength`; `` `(vector t ,n) `` reads as a call of `list`). SBCL signals a plain
  `error` for a literal `coerce` and nothing for `(map ty ..)` of `(vector t 2)`.
- The result may be a string, so the form is a mutable-string producer on the JVM's gate
  ([string-write-runtime.md](string-write-runtime.md)); a computed `coerce` stays immutable.
- **Trap: every wasm module compiles the `#'map` wrapper and shakes it after, and the names it compares
  place the strings interned after them.** A program that cannot reach it gets `withoutMapDispatch`'s
  placeholder, or the module of every program moves (httpbin's +26 B). Reached means what a computed
  call can name: `#'map`, the symbol anywhere in quoted data, a symbol builder, an evaluator.
- The wrapper's walk is one loop over the lists, held last first: 160 B at the size level against 315 for a
  `mapcar` each to test, take and step them. **Trap: an `nreverse` call of the collected list carries
  the string and vector arms** (class +9,400 B); `nreverseListForm` is the list's.
- The head is told by `eq` tests, 22 B a name. A `member` of one quoted list is 170 B less in a module
  holding the names as data already (hello-clack's), 173 B more in a small one: only at the size level
  beside `%typep-runtime`.
- Different from SBCL on all four: `(unsigned-byte 4)` is a general vector, `null` over results is a
  type-error (SBCL answers the list, or NIL through `#'map`), and the datum is the type as given (SBCL's
  its expansion).

**Measured 2026-12-25**, Preview 1 at the default level, raw / gzip -9; `octets` is
`(deftype octets () '(vector (unsigned-byte 8)))`:

| | before | after |
| --- | ---: | ---: |
| `(funcall #'map 'vector #'1+ '(1 2 3))` | 10,875 / 4,624 | 10,314 / 4,439 |
| `(funcall #'map 'octets ...)`, a general vector before | 11,670 / 4,814 | 23,285 / 8,965 |
| `(map ty #'1+ '(1 2 3))` | 8,708 / 3,826 | 7,376 / 3,360 |
| the same given `octets` | 35,853 / 12,861 | 15,299 / 7,130 |
| `(merge 'list ...)` | 9,495 / 4,187 | 8,152 / 3,752 |
| `(merge 'octets ...)` | 36,677 / 13,311 | 15,200 / 7,043 |
| `(make-sequence ty 3)` | 6,978 / 3,169 | 6,908 / 3,190 |
| the same given `octets`, an error before | 6,988 / 3,177 | 12,778 / 5,985 |
| `(print (eval (list '+ 1 2)))` | 208,786 / 51,892 | 208,561 / 51,879 |
| hello-clack's Worker | 532,576 / 229,834 | 532,555 / 229,895 |

httpbin's Worker and spring-di (1,188,483 at the size level) are the same bytes. Classes: `#'map`
32,159 -> 29,576, the computed `map` 27,488 -> 25,897, `make-sequence` 20,670 -> 19,747.

`coerce` and `concatenate` of a computed type through the same builder, and the lengths, the same day:

| | before | after |
| --- | ---: | ---: |
| `(coerce '(1 2 3) ty)` given `octets` | 64,345 / 22,572 | 35,816 / 14,576 |
| the same given `(vector t 3)` | 32,559 / 13,459 | 35,003 / 14,560 |
| `(apply #'concatenate 'string l)` | 33,055 / 12,436 | 18,119 / 7,427 |
| the same of `'octets` | 33,728 / 12,627 | 34,498 / 12,779 |
| `(map ty #'1+ '(1 2 3))` given `(vector t 3)` | 8,850 / 4,036 | 9,376 / 4,237 |
| `(make-sequence ty 3)` given it | 7,595 / 3,513 | 7,957 / 3,655 |
| `(coerce l '(simple-array (unsigned-byte 8) (3)))` | 7,981 / 3,693 | 8,683 / 3,995 |

hello-clack's and httpbin's Workers and spring-di (1,182,712 at the size level) are the same bytes. A
library that computes such a type trades the wrapper's own dispatch for the shared one: -1,474 B
(alexandria) to +542 B (esrap) at the size level, -864 B over fourteen of them.

## Tests
`LispMacroExpanderTest.aCoerceSiteIsOneCallWhenTheProgramCarriesTheSharedConversions`,
`.theSharedConversionsAnswerTheSameThingAsTheInlinedOnes`,
`.theSeqConversionGateNamesTheOperatorsThatCanReachAConversion`;
`WasmLispCompilerTest.aSequenceOperatorSiteDoesNotCarryItsOwnCopyOfTheSharedConversions` (byte
budgets). Behavior stays pinned by the sequence cases in `ci-spec.yaml` (a result type read at run time,
alone in a program: `map-to-a-computed-type-in-a-program-computing-no-other`,
`map-as-a-value-and-make-sequence-read-their-result-type`; every constructor over one list of types,
literal and computed: `every-sequence-constructor-reads-its-type-s-element-alias-and-length`),
`LispEvaluatorTest`,
`JvmLispCompilerTest`, `WasmLispCompilerIntegrationTest`, `ExamplesE2eTest`.
