# The string arm of an indexed write is ONE function, not an inlined store

**Invariant: no `(setf (aref v i) x)` / `(setf (elt v i) x)` / `(setf (char s i) c)` site emits the
string store inline. Every one of them calls `%schar-set-runtime`, which the program carries at
most once.**

## The lowering
`LispMacroExpander.expandSetf` gives a rank-1 indexed place a runtime string arm (such a place may
hold a string, and CL says `(setf (aref s i) c)` on one is legal -- `.kb/adjustable-arrays.md`).
Four place heads reach it -- `aref`/`svref`, `elt`, `char`/`schar`, `row-major-aref` -- funnelling
into `%schar-set`, expanded by `expandScharSetFunctional`:

```lisp
(let ((__schar_i i)) (let ((__schar_c c))
  (setq v (%schar-set-runtime v __schar_i __schar_c '|(SETF CHAR)|))
  __schar_c))
```

The fourth argument is the store's name (`%schar-set`'s quoted place head, nil when unnamed); the
checks run inside `%schar-set-runtime`'s body under the operator token each backend substitutes for
it -- `%check-string`, `%check-index`, `%check-character`, then `%check-string-slot`, so the value
fails before the bound and the site is the pre-check shape plus the token
(`.kb/error-handling.md`, "String index paths on the compile backends").

- `svref` has no string arm (CLHS: a simple vector). `(setf (aref v i) VALUE)` binds a VALUE that is
  no constant or variable once ahead of the `stringp` dispatch (after a non-trivial subscript), so
  neither arm compiles it twice: 5,167 B with and without a `let` around it (was 7,026 vs 6,470 for a
  four-call `list`, 2026-12-02). Test: `LispMacroExpanderTest`, the string-write-runtime case.
- `scharSetRuntimeDefun()` answers **the string the write leaves behind, a mutable one always** --
  the object it was given, or a mutable copy of an immutable string -- stored into through
  `%row-major-aset`; one call-site shape serves both. The `setq` stores the copy into the VARIABLE
  (lite semantics), and every later write goes to that object: an alias, a view or a callee handed
  it between two writes sees the second, as in the interpreter. A string form that is no variable (ANSI `char.order.2`, `(progn ... s)`) binds it once and compares the
  answer with `eq`: a mutable string was written in place; an immutable one signals at run time,
  where the compile used to refuse. Pin: ci-spec `string-fill-pointer-inactive-slots`.
- **The copy is `%str-fresh`, not a whole `%subseq-core`**, whose list lane lets the variable hold a
  cons as far as the type fold knows: a module that prints what it stored into then keeps the
  printer's list arm. `(setf (aref v i) ..)` in a loop and a `print` of the vector, size level:
  5,281 B against 6,933 (2026-12-25).
- **Injection**: `withScharSetRuntime` in `expandTopLevelDefinitions`, at both exits (the same two
  `withFormatRenderer` uses, `.kb/format.md`). It must scan the PRE-expansion program, so it names
  the PLACE HEADS (`aref`/`svref`/`elt`/`char`/`schar`/`row-major-aref`/`%schar-set`, any
  position). Deliberately generous: over-injecting costs one defun `--optimize` drops,
  under-injecting is a call to a function that does not exist.
- The interpreter never runs `expandTopLevelDefinitions`; its `%schar-set` is a real in-place
  primitive.

**Why a function**: inline, the checks, the copy and the store were kilobytes of wasm at every site,
paid even by an array-only program, because nothing in `(setf (aref m i) 0.0)` says `m` is not a
string. As a shared helper a site costs a small call instead, on the JVM as on wasm. **The crossover is one site**;
a program with no live site is unchanged (helper injected, then shaken out). What is left in a site
is `%aset` itself, whose GENERAL arm is a call too (`_arr_set`, `.kb/subseq-runtime.md`); the
packed arms stay inline on purpose. Same lesson as `.kb/wasm-shared-coercion.md`,
`.kb/format.md`'s `%fixed-decimal`.

## A string LITERAL is never written, on any backend
**Invariant: `(setf (char|schar|aref|elt s i) c)` where `s` holds a string LITERAL writes a mutable
copy and rebinds the place to it on ALL FOUR backends; the source constant is untouched and
`(eq (f) (f))` on a literal stays `T`.** Where the place cannot be rebound the write is an ERROR on
all four -- at compile time on the three compile paths, at run time in the interpreter.

- The reader marks its own `LispString`s (`LispString.literal`, `LispReader`'s `StringToken` arm,
  read by `sourceLiteral()`), because that object IS the program text. Nothing else is marked --
  `copy-seq`/`concatenate`/`subseq`/`format` results and that copy are ordinary.
- Interpreter: `LispEvaluator.evalScharSet` (a `%SCHAR-SET` arm in `evalCons`, not a plain builtin
  call, because the callee cannot rebind its caller's variable) hands `Environment.scharSet` a
  rebind hook only when the place subform is a SYMBOL. `Environment.scharSet` owns the rule: bounds
  first, then the literal branch (`LispString.withCharAt` through the hook, else throw), then the
  in-place write. `%schar-set` as a first-class value has no hook and refuses a literal.
- **The variable is given the copy only while it holds the literal that was read**: an index or a value
  that assigned it wins, on all four.
- **Where the string has to be read ahead of what assigns its variable, the temporary holds
  `(if (stringp v) (setq v (%str-fresh v)) v)`** (`LispMacroExpander.ownString`, for `rotatef`, `shiftf`,
  `psetf`, `(setf (values ...))`, `%modify` and the program's setf expanders): variable and temporary then
  name one mutable string, so every later store is in place. So `%str-fresh` answers a mutable string itself
  on the interpreter too.
- **Limits, not silent**: the place must be a VARIABLE, and an alias taken before the FIRST write
  keeps the literal (`(let* ((s "abc") (a s)) (setf (schar s 0) #\Z) (list s a))` is
  `("Zbc" "abc")` on all four, 2026-11-25).
- **A `char`/`schar` place whose string a call answers signals under every operator** (`rotatef`, `shiftf`, `psetf`,
  `(setf (values ...))`, `%modify`, a setf expansion), as under `setf`: a temporary is no variable to give the copy
  (`isPlaceTemp`, `UserPlaces.ofBuiltinPlace`). 10 to 19 bytes a program. Pin: ci-spec `string-literal-write-cross-backend`.
- **Silent still** (2027-01-01), since saying it costs programs that store no character:
  - an `aref`, `elt` or `row-major-aref` place of such a temporary, and of a variable in a setf expansion. The compare and
    the signal: +2 to +35 raw with `aref`, +132 to +208 where the program catches errors, +94 to +179 with `elt`; the
    variable's copy +20 to +31. **Trap: `%aset` alone there is 160 to 670 bytes smaller and refuses a literal, but the JVM
    and wasm let it store a non-character in a string**, and the next `print` of it is a `ClassCastException` or a
    `cast failure`. `setf` of such a place is that store today (`(setf (aref (car l) 0) 1)`, `l` holding a string), and a
    literal there traps on wasm.
  - a form the compiled `eval` runs (`%eval-store-char`, `-aref`, `-elt`). The signal: -19 to +98 raw at size, +72 to +123
    at speed; the copy given to the variable: +43 to +144, +115 to +373.

### The BULK writes
**Invariant: a DESTRUCTIVE BULK operation whose target is a string literal -- `replace`, `fill`,
and the `(setf (subseq s start end) v)` that lowers to `replace` -- lands on a FRESH COPY on all
four backends. The modified string reaches the program only as the RETURN VALUE.**

- Those are FUNCTION calls, not place forms, and `(setf (subseq ...))` hoists its sequence subform
  into a temporary, so the return value is the only channel -- already what the three compile paths
  use. Only the INTERPRETER moved: `Environment`'s `replace`/`fill` string arms copy through
  `LispString.copyForBulkWrite` when `sourceLiteral()` says the target is program text.
- Only those three ever diverged (the ones reaching `replaceInPlace`/`setCharAt`).
  `nstring-upcase`, `nreverse`, `nsubstitute`, `map-into`, `sort` were already functional there.
- `%aset`/`%row-major-aset` called DIRECTLY (no rebind hook) REFUSE a literal rather than copy.
- `row-major-aref` is on the routed list, so a VARIABLE place gets the same string arm; a
  NON-variable place falls through to `%row-major-aset`, which still cannot take a string. Its READ
  arm shares `aref`'s: `charRef` in the interpreter, `emitAref1FromSlots` on both wasm-GC backends,
  the rank-1 helper on the JVM.
- A `#P"..."`/`#S(...)` literal is `eq` to itself on all four (`.kb/quoted-data.md`). A string
  nested inside an array literal is SHARED on all four even though the array is fresh per
  evaluation (`LiteralArrays.materialize` passes a non-array element through by identity).

## Allocated strings are mutable with identity
**Invariant: a string the program allocates through the producers below is a MUTABLE sequence with
identity on ALL FOUR backends, matching SBCL: aliases see each other's writes, a callee's write
reaches its caller, `replace`/`fill` write in place, and a displaced view writes THROUGH. A LITERAL
stays immutable.**

Producer set: `subseq` / `copy-seq`; `concatenate 'string`, `string-upcase` / `string-downcase` /
`string-capitalize`, literal-`nil` destination `format`, `with-output-to-string` /
`get-output-stream-string`, `read-line`; `string-trim` / `string-left-trim` / `string-right-trim`,
PROGRAM-WRITTEN `(map 'string ...)` and `(coerce seq 'string)`, `uiop:getenv`, the first-class
`#'concatenate` wrapper; `princ-to-string` / `prin1-to-string` / `write-to-string`.

### Mechanism
- **`subseq`/`copy-seq` flip in the PRODUCER** (`copy-seq` is `(subseq seq 0)` everywhere): the
  string lane of `%subseq-core` answers a fresh mutable CHARACTER VECTOR. JVM: `JvmSubseqCompiler`'s
  string arm is one call to `_subseqCv(Object, int, int)` (`JvmArrayRuntimeBuilder`) -- a charvec or
  string-view input copies through `_rmGet` without rendering the source (chained slicing stays
  linear), an immutable `String` slices by code point and converts once through `_strToCharVec`
  (fill-pointer slot cleared: a subseq result is SIMPLE). WASM: `_subseq_str`
  (`FUNC_SUBSEQ_STR`) -- an immutable string, or the one a source in string form holds, is cut
  byte-level by `_subseq` and wrapped by `_str_to_cv` ("String form" below); any other character
  vector copies its elements through `_arr_get`. `subseq`/`copy-seq`/`replace` joined
  `programUsesAnyArrayOp`. Interpreter unchanged.
- **On wasm a `(map 'string ...)` and a building `(coerce seq 'string)` make the character vector
  themselves** (`%reversed-chars-to-string`, [map-family.md](map-family.md)) and carry no wrap; the
  JVM wraps them like the producers below.
- **Every other producer is a per-SITE wrap**, not a per-primitive rewrite: the `Jvm`/`WasmExprCompiler`
  case compiles the producer as before and finishes with ONE call, `_toMutStr(Object)` /
  `_to_mut_str` (`FUNC_TO_MUT_STR`). It converts a QUOTE-FRAMED string once (the JVM: into a
  character vector, fill pointer cleared; wasm: wraps it, "String form" below) and passes
  everything else through. **The frame test is load-bearing**: a SYMBOL shares the string
  representation BARE, and `read-line`'s eof-value or a symbol flowing out of a wrapped expression
  must not be laundered -- unframed, the conversion would even trip the UTF-8 decode.
- **One gate for both backends**: `compiler/MutableStringProducers.programUsesAny`, a pre-expansion
  source scan for the producer names (plus the `(format nil ...)` shape, the `%read-line-raw`
  component alias, `%host-getenv`, and by SHAPE `isMapToString` / `isCoerceToString` with a LITERAL
  `'string` designator), computed identically by both compilers and copied into async chunk
  contexts by `WasmAsyncEmit`. On the JVM it also joined `programUsesAnyArrayOp`.
- `%str-fresh` is the Lisp-level spelling of the wrap (`PureBuiltinFolder`'s fresh-string constants,
  the JVM's and the inline `coerce` build arm); the interpreter binds it as a copy of a constant.
  `concatenateWrapper` used to need it over its `%string-concat` reduce and does NOT any more: its string
  arm sizes the result once and fills it, and `make-string` already answers a mutable buffer
  (`.kb/string-accumulate-cost.md`).
- **`(coerce x 'string)` over a STRING answers the ARGUMENT** (CLHS; `%seq-string` depends on it),
  so only the BUILD arm answers a fresh one: `%seq-to-fresh-string`
  ([seq-conversion-runtime.md](seq-conversion-runtime.md)).
- **A sequence operator's own result conversion is NOT a program-written `coerce`.** `reverse` /
  `remove` / `remove-if` / `remove-duplicates` / `substitute` / `substitute-if` / `sort` lower
  through `seqResultDispatchForm`, whose generated conversions carry the INTERNAL designator
  `LispNames.SEQ_STRING_RESULT` (`%seq-string-result`) -- reads as `string` everywhere a result
  type is inspected and skips exactly the wrap.
- **`%substring` is the slice that does not flip** (`LispNames.SUBSTRING_INTERNAL`, 2026-11-16):
  `(%substring string start end)` answers the IMMUTABLE representation of characters `[start, end)`
  -- wasm the byte-level `_subseq` of the normalized string, the JVM `String.substring` between two
  `_cpoff` offsets inside fresh framing quotes (`JvmSubseqCompiler.compileSubstring`), the
  interpreter `LispString.subsequence` -- for library Lisp whose strings nothing writes (the
  Starlark run time, [starlark-frontend.md](starlark-frontend.md)). The bounds are the caller's to
  keep. A 5-character slice of a 43-character string, warm: 66 ns on the JVM and 111 ns on wasm,
  against 438 and 371 for `(%normalize-string (subseq ..))`. Pinned by `StarlarkSpecE2eTest` (every
  Starlark slice, `split`, `strip` and one-character index on four backends, astral characters in
  `what-the-lowering-knows-answers-as-the-generic-paths`).
- **`%string-upcase-piece`, `%string-downcase-piece` and `%string-stream-piece` are the case
  functions and the stream capture that do not flip** (2026-11-16): the public case or
  `%string-stream-contents` compile minus the `_toMutStr` / `_to_mut_str` wrap; the interpreter binds
  the public folds. For the same library Lisp as `%substring`. `"the quick brown fox".upper().lower()`
  a million times in Starlark: JVM 1.56 -> 0.39 s, wasm 2.19 -> 0.92 s (the public name converted the
  fold into a character vector and `%normalize-string` back).
- **The print family flips only the PUBLIC names.** `%princ-piece` / `%prin1-piece`
  (`PRINC_PIECE_INTERNAL` / `PRIN1_PIECE_INTERNAL`) are the public conversions minus the wrap, and
  every piece the codegen's expansions build stays an immutable internal value.
  `expandPrintObjectHook` rewrites the piece names exactly as the public ones, so a piece rendering
  a user instance still consults the method; the raw `%princ-to-string`/`%prin1-to-string` could
  NOT serve -- they are print-object-FREE by design (`.kb/clos.md`). Expander sites and the
  library `print-object` methods all use the piece names.
- `StringValuedForms.ALWAYS_STRING` holds the PIECE names, not the two public print names (a public
  name can now answer a character vector, and an entry that does would silently drop a
  normalization). `%fixed-decimal` / `%string-concat` stay.
- `PureBuiltinFolder` folds a literal-argument `string-upcase`/`string-downcase`/
  `(concatenate 'string ...)`/`subseq` and the three public print names to a `(%str-fresh "...")`
  constant; the piece names and `symbol-name` fold to a plain literal. Both print folds are blocked
  under `*print-case*` (`.kb/pure-builtin-fold.md`).

### Traps
- **Byte-oriented library accumulators must NOT go through the wrapped `concatenate`.**
  sockets.lisp's and stdin.lisp's accumulators build strings whose bytes ARE wire bytes (partial
  UTF-8, or raw non-UTF-8); the wrap's conversion traps on an invalid lead byte and re-encodes raw
  bytes >= 0x80. Those sites append through `%string-concat` directly, with a comment at each.
  `%string-concat` itself stays UNWRAPPED: it is the internal append the codegen builds with.
- **`read-line`'s eof-value comes back by IDENTITY.** `(read-line s nil eof)` lowers to
  `(or (read-line s) eof)`; the wrap must be compiled from the `read-line` case and land on the
  inner one-argument call only, or a STRING sentinel comes back as a mutable COPY -- visible on the
  WASM backends only (`eq` is object identity there).
- `%json-pairs` merging through the WRAPPED concatenate re-converted every intermediate, at a
  measurable cost; it uses `%string-concat`, and `%json-stringify` hands its one
  caller-visible result through `copy-seq`.

### Boundary chokepoints: render a character vector exactly once
Every place that reads a string's BYTES or hands one outside the Lisp value model normalizes at
entry.
- WASM: `_str_to_mem`, `_write_line` / `_write_stream_str` (returning the ORIGINAL argument, so
  identity survives), `emitStageStringParam`, `%str-byte-length` / `%str-byte-ref`.
- JVM IO/streams: `JvmIoRuntimeBuilder` mints `_strv` (only under the array gate) before every
  `(String)` cast -- `emitStripQuotes`, `_open`, `_probeFile`, `_listDirectory`, `_writeLine`, the
  socket write, `_makeStringInputStream`; also `JvmLoadCompiler`,
  `JvmSocketRuntimeBuilder.emitStripQuotes`, `JvmFetchRuntimeBuilder` (threaded `strvRef`),
  `JvmErrorCompiler.compileThrowRuntimeException`, `JvmWarnCompiler`.
- `ffi:` / `objc:` / `java:` -- `JvmFfiTemplate.lispString`, `JvmObjcPrimitivesTemplate.rendered`,
  `JavaBridgeTemplate.lispString` AND `marshal` (every ARGUMENT position). The ffi/objc hooks bind
  `_strv` REFLECTIVELY (`strvMethod`, looked up beside `_apply` in `bind`; absent exactly when the
  program has no array runtime, which is exactly when no charvec can exist), because `_strv` is the
  single authority on the representation and the template travels.
- `uiop:getenv` (`JvmGetenvCompiler`, `WasmGetenvCompiler`); `symbol-name`/`intern`/`make-symbol`
  (`JvmSymbolApiCompiler`, the WASM intern funnel).
- The `equalp` hash-key fold -- the key renders BEFORE the fold (`JvmHashRuntimeBuilder._hashKey`
  ahead of the travelling `RontoHashTable.equalpKey`, which deliberately does not know the array
  representation; `WasmEqualpKeyRuntimeBuilder` at the fold's entry).
- jvm-export / Maven plugin / servlet: `_exStr` renders before its frame check. The HTTP transport
  renders in Lisp for all backends (`%http-header-name` / `%http-header-value` /
  `%http-join-strings`), because `RontoHttpClack.toResponse`'s `instanceof String` guards silently
  DROPPED charvec headers and bodies.
- GPU (`am.ik.gpu`) CANNOT receive a Lisp string -- numeric seam end to end.
- Canaries: `examples/jvm/cffi-sqlite.lisp`, `examples/macos/system-frameworks.lisp`.

### What is STILL immutable
- `reverse` / `remove` / `remove-if` / `remove-if-not` / `remove-duplicates` / `substitute` /
  `substitute-if` / `sort` over a string -- the gate cannot see whether the sequence is a string,
  so a program reversing a LIST would pay the JVM array runtime, a sizable slice of class. **Trigger**: a
  JVM shape where a charvec can exist without the general-array runtime, or a gate that can tell a
  string sequence from a list one.
- A COMPUTED `format` destination that is nil at run time, and a COMPUTED `(coerce x ty)` naming a
  string at run time: the wrap would be CORRECT, the GATE costs kilobytes of class in every
  program that formats to a stream. `expandComputedCoerce` routes to the shared `%seq-to-string`,
  not `%seq-to-fresh-string` -- the one line to change.
- `symbol-name` / `(string 'sym)` / `gensym` / `make-symbol` names (CLHS leaves mutation undefined;
  the INTERPRETER mutates the symbol's own name through such a write -- a separate wart).
- fetch / socket / gray-stream read results, `%io-read-line`'s socket arm included; only
  `%read-line-raw` wraps.
- json-parse's multi-fragment string values (`%json-concat` merges through the unwrapped
  `%string-concat`). If value identity matters, wrap in `%json-string`'s return, not in the merge.
  On wasm-GC EVERY json-parse string and json-stringify's result is immutable: the native codec
  builds `TYPE_STRING`s, because a character vector costs about 100 bytes a character on Endive's
  count where a string costs 8 (`.kb/json.md`, "The wasm-GC codec").
- Every string PIECE built with `%princ-piece` / `%prin1-piece`.

### String form (wasm-GC): a producer's result is the string it was made of until it is written
**Invariant, both wasm-GC backends: what `_str_to_cv` answers -- every flipped producer's result,
and a `subseq`/`copy-seq` of an immutable string or of a string in string form -- is a cell whose
header `(dims . (meta . data))` holds the immutable `TYPE_STRING` in the DATA slot: `dims` its
character count, no fill pointer, no flag, offset 0, no element made. No other header holds a
`TYPE_STRING` there, so `ref.test TYPE_STRING` of that slot is the whole test.** Most strings are
never written; the character vector is paid by the first store. A simple vector with storage of
its own takes the same form behind its first whole reading ("A simple vector is rendered once").

- **Readers**: `_charvec_to_str` answers the string (nothing rendered, nothing allocated, the same
  object each time); `_str_char_ref` reads it by its immutable arm (the cursor,
  `.kb/string-index-cost.md`); `_subseq_str` cuts it byte-level; `_arr_get` -- `aref`, a view's
  walk -- decodes and boxes the character. `_charvec_p` already answered 1 for a string there.
- **The first store** (`_arr_set`, which every general store reaches; the inline arms ask the
  cell's typed fields, null here): IN PLACE -- one `TYPE_CHAR` per character into a buckets array,
  the data slot that array, `(flag . offset)` a fresh `(nil . 1)`. The string is left as it was.
- **That store gives the cell its storage and meta fields**: `_arr_set`'s first parameter is the
  array's header or its CELL, which `%row-major-aset` passes (every store of a character into a
  string: `%schar-set-runtime`, `replace`'s loop), and the walk keeps the cell of each view target
  it moves to. So an `aref` / `length` behind the store take the inline arm again. A caller with
  the header alone (`%aset`'s arms, `vector-push`) leaves the fields null, which is sound.
- **A view of an immutable string** (`make-array :displaced-to "literal"`,
  `%array-become-displaced`): `_view_target` makes a string-form cell around the string with the
  FLAG slot set (i31 1) and the view is displaced to that cell. `_disp_target`
  (`%array-disp-target`) answers the STRING while the flagged cell still holds it and the cell
  once a store took it, which resets the flag -- the `eq` lines of ci-spec
  `displaced-string-views-cross-backend`. A string a producer made never has the flag: a view of
  it is displaced to IT.
- `_simple_array_kind` takes a string in the data slot as storage of the array's own.
  `adjustable-array-p`, `array-has-fill-pointer-p`, `%array-disp-offset` read nil / nil / 0 as
  they stand.
- `_view_target (target, total, offset)` also holds the bound every `:displaced-to` site checked
  inline (the target's element count against the view's); it and `_disp_target` are functions of
  the bulk family (`WasmBulkRuntimeBuilder`), shaken with their sites.
- The JVM converts eagerly and renders per call as before (`_toMutStr`, `_strv`); the interpreter
  has one representation.

**Traps**
- **A function answering a string-form cell keeps `ref.test TYPE_STRING` + `call _str_to_cv` in
  its own body.** `_subseq_str` ending in `call _to_mut_str` (15 B less) made its result "maybe a
  `TYPE_STRING`" to the type-test fold: +42 B at each `stringp` of a `subseq` result.
- **A module that stored no string in a cons cdr had the string arms of `_arr_get` / `_arr_set` /
  `_charvec_p` folded away; the string form's data slot is such a cdr.** +186 B raw on
  `bench-report/heldout/words.lisp` (15,299 -> 15,485). Modules that already held one (every
  Worker and Java module measured) lose nothing.
- **A reader of the meta word that takes a cell for an array with storage of its own reads 0, "no
  element type", off a string in string form.** `%array-adopt-element-type`
  (`emitRememberedMarker`) ors the data slot's `ref.test TYPE_STRING` in: without it
  `adjust-array` of a producer's result answered a general vector of characters. `stringp` first
  (`%array-default-element`, `array-element-type`) needs nothing.
- **An index into a multi-byte string in string form costs its distance from the cursor**, as
  into any immutable string (`.kb/string-index-cost.md`, "Costs and what is still not constant");
  as a character vector it cost one element read. A scan in either direction is linear.
- `gzip -9` of a whole module moves by +-0.2% on a 15-byte change of its code (the Java Worker
  below: code alone gzips 20 B smaller, data identical, the file 238 B larger): compare raw
  first.

**Measured 2026-12-24** (x86-64, 64 cores under load, wasmtime 51, Preview 1, min of 5 runs
alternating with the build before):

| program | renders of a character vector | ms before -> after |
| --- | ---: | ---: |
| `bench-report/heldout/words.lisp` (`assoc ... :test #'string=` over `subseq` tokens) | 3,749,495 -> 0 | 1,575 -> 787 |
| tokenizer + keyword `member :test #'string=` + `intern (string-upcase tok)`, 4,000 rounds | 1,572,000 -> 0 | 358 -> 238 |
| `equal` hash table of down-cased `subseq` words (`examples/console/word-frequency.lisp`'s loop, 3,000 rounds) | 867,000 -> 0 | 290 -> 173 |
| `bench-report/programs/string.lisp` | 0 -> 0 (the capture's conversion went) | 789 -> 222 |
| jzon `parse`, 3,000 x a 330-character document | 63,300 -> 61,800 per 300 | 816 -> 857 (noise) |
| jzon `stringify`, 300 x | | 81 -> 64 |

Before, a render was ~140 ns plus ~8 ns a character (two allocations and two loops), on the JVM
~7 ns a character: `(string= a b)` over two 8,192-character `make-string` buffers 160 us on wasm
(24 us immutable) and 113 us on the JVM (0.2 us). The renders were of strings nothing had
written: 82-100% in `string=`, `_equal` and `_hash` (a small `equal` table compares its key
with each pair through `_equal`, two renders a pair). The ironclad digest slice rendered nothing
and `rontolisp:json-parse` nothing on wasm (the codec builds `TYPE_STRING`s).

Raw / gzip -9 bytes, before -> after: hello-clack Worker (`--no-wasi --optimize=size`) 624,548 /
262,787 -> 624,508 / 262,775; hello-ningle 1,242,695 / 494,682 -> 1,242,436 / 494,520;
hello-mvcfn-one-source 243,488 / 119,247 -> 243,473 / 119,485; spring-di (Preview 1) 3,063,743 /
953,645 -> 3,063,730 / 953,627, at `--optimize=size` 1,235,655 / 657,013 -> 1,235,640 / 657,004.
`size-report`'s `hello_world` / `pi_approx` / `dom_reactor` at `--optimize` and `=size`:
byte-identical; at `--optimize=off` +328 B (the two functions, unshaken); `zlib` -15 to -419.

### A simple vector is rendered once (wasm-GC)
**Invariant, both wasm-GC backends: `_charvec_to_str`, having rendered a vector with storage of
its own, no fill pointer and no adjustable flag, leaves it a string in string form around what it
rendered -- data slot the string, the offset word 0 (stored in place), the cell's storage and meta
fields null.** `make-string`, `make-array :element-type 'character`, what a `coerce` or a
`(map 'string ...)` built, a producer's result once written. Every later whole reading answers
that string; the next store makes the vector again ("The first store" above).

- **What keeps rendering per consumer**: a vector with a fill pointer (its slots past it are read,
  the string would not hold them), one with the adjustable flag (that slot of a string in string
  form marks a view's target, and the store resets it), a view, and any vector in a module that
  joins surrogate pairs (a Java module: the string can hold fewer characters than the vector has
  elements). The JVM renders everything, every producer's result included.
- **Nothing holds a vector's storage across a call that can render it**: the inline arms read the
  cell's field at the access, behind the subscript and the value; `%schar-set-runtime`, `replace`,
  `map-into` and `sort` are Lisp over `%row-major-aset` / `aref`; `_read_seq_chars` declines a
  string in string form. A path that reaches the data slot for buckets traps on its cast: no stale
  text. A new runtime loop over a character vector's buckets that calls out must re-read the slot.
- **The test of the storage is the outer `if`** of the arm: a module that makes no array holds no
  buckets in a cons, the type fold decides it, and the arm is gone (`hello_world`, `pi_approx`,
  `dom_reactor`, `bench-report`'s `hash` / `clos` / `list`: byte-identical).
- **What it costs**: a store behind a whole reading makes the vector's `TYPE_CHAR`s again, 18-22
  ns a character (`_str_char_at`, a call each) where the render is 13 at the same load -- a
  writer alternating one store with one whole reading pays +60 % (below). At the speed levels a
  string of one-byte characters is read by its bytes ("In place" below), which takes the +60 %
  back. An index into a
  multi-byte vector behind its whole reading costs its distance from the string's cursor until
  the next store.

**Measured 2026-12-24** (x86-64, 64 cores at load 60, wasmtime 51, Preview 1, least of 3 runs
taken in turn with the build before; ms for the count given):

| loop | before -> after |
| --- | ---: |
| `string=` of two 64-character `make-string` buffers, 1,000,000 | 2,418 -> 434 |
| the same over 8,192 characters, 20,000 | 4,435 -> 633 |
| a 5-character key made by a fill loop, looked up among 8 such by `string=`, 300,000 | 1,383 -> 658 |
| one store, then one `string=`, 64 characters, 200,000 | 459 -> 736 |
| the same over 8,192 characters, 2,000 | 456 -> 758 |
| 6,000,000 `aref`s of a producer's result behind a store | 268 -> 64 |
| 3,000,000 `length`s of it | 91 -> 42 |
| jzon `parse`, 3,000 x a 330-character document (median of 7) | 784 -> 682 |

jzon's whole run in fuel (the least `wasmtime run -W fuel=N` completes under, the same on every
machine): 1,191 M -> 1,019 M.

Raw / gzip -9 bytes, before -> after on one tree, with the walk of `_arr_get` / `_arr_set` that
reads each data slot once (`.kb/adjustable-arrays.md`, "What an element access costs"):
hello-clack Worker (`--no-wasi --optimize=size`) 533,290 / 230,113 -> 533,111 / 230,170;
hello-ningle 1,078,111 / 438,815 -> 1,077,932 / 438,850; `size-report`'s zlib 111,050 / 34,952 ->
111,046 / 35,048, at the size level 59,074 / 27,162 -> 58,858 / 27,207; `bench-report`'s `sort`
16,242 / 6,657 -> 16,048 / 6,686 and `string` 22,899 / 9,151 -> 22,811 / 9,149;
`bench-report/heldout/words.lisp` 16,332 / 6,826 -> 16,209 / 6,877. The Java modules, a merge
earlier: hello-mvcfn-one-source 192,369 / 96,446 -> 192,098 / 96,411, spring-di at
`--optimize=size` 1,190,843 / 645,206 -> 1,190,560 / 645,229. The ci-spec corpus as one module
10,580,941 / 1,788,532 -> 10,580,306 / 1,788,852, at the size level 3,401,761 / 1,230,136 ->
3,401,687 / 1,230,663. **gzip grows where raw shrinks**:
the casts that went were a repetition deflate had for almost nothing, the arm that came is new
text (`.kb/size-measurement.md`).

### Cost shape
Index sites read elements or the string's cursor (`.kb/string-index-cost.md`) and `subseq` of a
character vector copies the slice, so nothing here is quadratic. `position`/`find` do not coerce
the sequence to a list (`buildPositionScan`, `.kb/seq-coerce-runtime.md`; a character in a string by its bytes at
the speed levels, `.kb/position-runtime.md`); `count`, `reduce`, a
`:key` scan, `every`/`some` and `remove`/`substitute` still do, per call (`seqAsListForm`).

### In place (wasm-GC, the speed levels)
**Invariant: `%schar-set-runtime` opens with the store that needs no call
(`WasmCharCompiler.emitStoreInPlace`): a cell with storage of its own whose marker says characters,
a `TYPE_CHAR`, an i31 below the storage's length. Anything else falls through to the body with
nothing changed, so every report, their order and a first store are the body's alone.** What a store
cost was the calls making its checks, not the site's call: the arm is in the function, not at the
site. `_arr_set` makes a string in string form a vector from its bytes where each character is one,
and `_str_char_ref` and `_charvec_p` have arms of the same kind
([string-index-cost.md](string-index-cost.md), "In place").

- **At `--optimize=size` none of the four is emitted**: +284 B on `words.lisp`, +338 on `zlib` where
  they are.
- The arm returns with the multiple-value channel as it found it, which is sound because no call of
  the function is in tail position (`.kb/multiple-values.md`).
- **A view pays for the tests that fail**, 12-15 ns an access.

Measured 2026-12-26 (x86-64, load 22, wasmtime 51, Preview 1, least of 3 runs in turn with the build
before; ms for 6,000,000 accesses of a 2,000-character string):

| access | speed levels | size level |
| --- | ---: | ---: |
| `(setf (char s i) c)`, a `make-string` buffer | 430 -> 90 | 605 -> 515 |
| `(setf (aref s i) c)` of it | 512 -> 121 | 637 -> 587 |
| `(setf (char s i) c)` of a vector with a fill pointer | 458 -> 81 | 555 -> 487 |
| `(setf (char s i) c)` through a view | 672 -> 760 | 806 -> 730 |
| `(setf (aref v i) x)`, a general vector | 105 -> 65 | 314 -> 316 |
| `(char s i)`, a `make-string` buffer | 243 -> 82 | 334 -> 310 |
| `(char s i)`, a string in string form | 210 -> 116 | 283 -> 282 |
| `(char s i)`, a vector with a fill pointer | 241 -> 84 | 336 -> 312 |
| `(char s i)` through a view | 337 -> 408 | 454 -> 444 |
| `copy-seq` of 2,000 characters and one store, 6,000 times | 239 -> 104 | |
| the same of 8 characters, 1,500,000 times | 663 -> 496 | |

At load 95 (2026-12-25, least of 5): jzon `parse` 785 -> 571, `bench-report/heldout/words.lisp` 895 ->
690, `bench-report/programs/string.lisp` 404 -> 249.

Raw / gzip -9 bytes. Speed level: `words.lisp` 14,560 / 6,638 -> 14,844 / 6,774; `zlib` 91,136 / 33,498
-> 91,474 / 33,674; `string.lisp` 20,299 / 9,062 -> 20,439 / 9,137; `sort.lisp` 12,898 / 6,085 -> 12,952
/ 6,115; a jzon program 506,279 / 160,799 -> 505,981 / 160,896. Size level, where only the copy of a
literal changed: hello-clack 371,631 / 185,389 -> 371,568 / 185,356; hello-ningle 757,745 / 366,134 ->
757,683 / 366,095; httpbin 97,744 / 50,672 -> 97,677 / 50,628; spring-di 1,097,485 / 633,976 ->
1,097,421 / 633,902; `zlib` and `words.lisp` byte-identical. A program without a string store
(`hello_world`, `pi_approx`, `dom_reactor`, `hash`, `list`, `sieve`, `matmul`) is byte-identical at
both. **One kind of program grows at the size level**: it stores into a literal and holds no other
array (`(let ((s "abc")) (setf (char s 0) #\X) (print s))`, 3,685 -> 4,978 B): the variable can hold a
cell now, so the printer keeps its array arm. JVM class of the same program 19,995 -> 15,713 B, of the
`aref` loop above 23,247 -> 20,861.

## Pinning tests
- In place: `WasmLispCompilerIntegrationTest.aCharacterVectorIndexAgreesAcrossTheFourSpellings`
  (655,360 stores and as many reads each of a buffer and of a string in string form under 300 M fuel:
  201 M measured, 397 M without the arms).
- `LispMacroExpanderTest.aStringWriteSiteIsOneCallAndNotAnInlinedSubseqConcatRebuild` (the site
  names `%SCHAR-SET-RUNTIME` and none of `SUBSEQ`/`%STRING-CONCAT`/`%ARRAYP`),
  `.theStringWriteRuntimeIsInjectedForAnArrayPlaceAndOmittedWithoutOne`,
  `.anExpanderBuiltStringPieceIsTheInternalConversionNotThePublicProducer` (the spelling guard).
- Indexed write: ci-spec `setf-elt-cross-backend`;
  `LispEvaluatorTest.evalSetfEltDispatchesOverListStringAndVector`,
  `JvmLispCompilerTest.compileSetfEltOnAStringMutatesIt`,
  `WasmLispCompilerIntegrationTest.compileSetfEltDispatchesOverListStringAndVector`.
- LITERAL rule: ci-spec `string-literal-write-cross-backend` (an alias, a view and a callee between
  two writes included) and `WasmLispCompilerIntegrationTest.compileScharSetfMutatesCharVectorInPlace`;
  `LispEvaluatorTest.aStringLiteralIsSharedAcrossEvaluationsOnEveryBackend`,
  `#aWriteThroughAStringLiteralRebindsThePlaceAndLeavesTheConstant`,
  `#aWriteThroughAStringLiteralWithNoVariablePlaceIsAnError`,
  `#aWriteThroughAnAllocatedStringBufferIsStillInPlace`.
- BULK rule: ci-spec `string-literal-bulk-write-cross-backend`;
  `LispEvaluatorTest.aBulkWriteThroughAStringLiteralLandsOnACopyAndLeavesTheConstant`,
  `#aBulkWriteThroughAnAllocatedStringBufferIsStillInPlace`,
  `#rowMajorAsetOnAStringLiteralAsAFirstClassCallIsStillAnError`.
- `row-major-aref` place: ci-spec `row-major-aref-string-cross-backend`;
  `LispEvaluatorTest.rowMajorArefReadsAStringLikeAref` and the two compiler twins.
- String form: ci-spec `string-identity-cross-backend` (a result read whole, written, read whole
  again; its shape before and after a write; a view of it; `adjust-array` of it; a write of
  another byte width; a `make-string` buffer read whole and then written by every store, a store
  between two whole readings, its shape, a view of it, a fill pointer and the adjustable flag)
  and `displaced-string-views-cross-backend` (a view of a literal);
  `WasmLispCompilerIntegrationTest.compileAFlippedStringProducerResultHasWritableIdentity` (20,000
  `string=` of a 65,537-character result under 200 M fuel, 46 M measured, and of a 65,536-character
  `make-string` buffer, 34 M: a render per comparison is 59,000 M; 1,310,720 `aref`s each of a
  producer's result and of a rendered buffer behind a store under 180 M, 151 M measured, 210 M
  with the result's cell left without its fields).
- Mutable identity: ci-spec `string-identity-cross-backend`;
  `LispEvaluatorTest.aFlippedStringProducerResultHasWritableIdentity`, and in both compiler tests
  `.compileAFlippedStringProducerResultHasWritableIdentity`,
  `.compileDisplacedStringViewOverACopySeqResultWritesThrough`,
  `.compileAPrintObjectRoutedPrincToStringResultHasWritableIdentity`,
  ci-spec `a-producer-built-string-folds-as-an-equalp-hash-key`, plus
  `JvmLispCompilerTest.compileALiteralArgumentProducerCallIsNotFoldedIntoASharedLiteral`.
- Boundaries: `JvmFfiInteropCompilerTest.aProducerBuiltStringCrossesTheFfiBoundary`,
  `JvmObjcInteropCompilerTest.aProducerBuiltStringCrossesTheObjcBoundary`, the producer rows in
  `JvmJavaInteropCompilerTest.staticCall`.
