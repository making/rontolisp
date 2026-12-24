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
- `LispMacroExpander.seqConversionWrappers(buildsMutable)` answers the definitions. A sequence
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
  `%seq-to-vector`, 6,703 now.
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
