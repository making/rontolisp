# CHARACTER = Unicode code point (all four backends)

A rontolisp CHARACTER is a Unicode code point in `[0, 0x10FFFF]`, NOT a UTF-16 code unit; the
invariant holds byte-identically on the interpreter, the JVM compile path, WASM P1 and the WASM
component.

## Value model
| backend | representation | discriminator |
| --- | --- | --- |
| interpreter | `record LispChar(int codePoint)` in `am.ik.rontolisp` | `instanceof LispChar` |
| JVM compile | length-1 `int[]{codePoint}` | `instanceof int[]` |
| WASM (both) | `TYPE_CHAR = struct { i32 code }` | `ref.test $type_char` |

**WASM and the JVM: a character read for its code makes no character** (2026-11-16). `(char s i)` is
`_str_char_ref`'s i32 in a fresh `TYPE_CHAR`, and `char-code`, `char=` and the other character
built-ins took the code out again: an allocation a character, about 30 ns. A built-in that reads an
operand's code (`WasmCharCompiler.pushCheckedCode`) asks a `(char ..)` / `(schar ..)` operand for the
code alone -- `Ctx.charCodeAsked` names the form, `compileChar` answers `Ctx.charCodeLeft` for that
very form, so one that compiles another way still answers its character. The Starlark library's
`strip` reads codes for it (`.kb/starlark-frontend.md`, "A literal is a global"). ci-spec
`code-point-characters-beyond-ascii`. **The JVM the same** (2026-12-02; `JvmCharCompiler`,
the same two `Ctx` fields): `_charRef`'s `int` where the site made an `int[1]` and the built-in
called `_ckChr` and read it back. spring-di's jar -4 KB, its start-up some -10 ms (median of 25
in turn, 0.729 -> 0.717 s). Pinned by
`JvmLispCompilerTest#compileACharacterVectorIndexAgreesAcrossTheFourSpellings` (`CV-CODE`).

The interpreter's mutable-string storage is a matching `int[]` (`LispString.chars`), so
`(setf (schar s i) (code-char cp))` writes one indexed slot on every backend. The JVM
discriminator is disjoint from `Object[]` (cons/function), `BigInteger[]` (ratio) and
`double[]`/`float[]` (packed float arrays). Java does not cache `int[]` literals, so `_eqv` has a
first-branch check for both-`int[]` operands comparing `arr[0]`.

## String indexing is by code point
`length` / `char` / `schar` / `aref` / `subseq` / `elt` / `position` / `search` / `find` /
`mismatch` / `string-capitalize` all walk BY CODE POINT: `(length "😀") == 1`.
- Interpreter (`Environment`): `codePointCount()`, `LispString.codePointAt`,
  `String.offsetByCodePoints`, `capitalizeString`/`trimString` via `Character.toUpperCase(int)`.
- JVM: `JvmLengthRuntimeBuilder` (`codePointCount(1, length()-1)` -- framing quotes at 0 and
  `length-1`), `JvmCharCompiler.compileChar`, `JvmArrayRuntimeBuilder._aref1`, `JvmSubseqCompiler`,
  `JvmStringCapitalizeCompiler`, `_strv`.
- WASM: `_charvec_to_str`, `_str_char_count` (counts UTF-8 lead bytes), `_str_char_at`,
  `_str_char_byte_offset`. See [[wasm-gc-strings]].
- `--no-gc`: `__strlen_cp` (counts UTF-8 lead bytes), `__char_at`, `__byte_offset`
  (`codegen.wasm.NoGcWasmCompiler`, `.kb/no-gc-scalar-wasm.md`). Code-point-correct since
  2026-09-14 (`.todo/813`); before that it indexed and measured the byte array. The
  helpers are O(n) scans with no cursor -- the one exception to [[string-index-cost]].

**Cost is uniform**: a character index is O(1) or amortized O(1) on all four, so a left-to-right
`dotimes` scan is LINEAR everywhere ([[string-index-cost]]). Legacy consequence: generated bulk
data was cut into MANY SHORT string literals to keep each then-quadratic scan bounded --
`eval/Uax15Tables` still cuts derived runs at 1,000 characters, now worth nothing.

## String comparison family = ONE code-point walk
`string<`/`>`/`<=`/`>=`/`/=` and `string-lessp`/`-greaterp`/`-not-greaterp`/`-not-lessp`/
`-not-equal` are ten one-liners over one shared `LispPreludeLibrary` defun `%string-compare`,
returning `(order . mismatch-index)`; `mismatch-index` is the index **into string1** of the first
difference, `end1` when equal (what `string<=`/`>=` must return for equal strings). Being one
rontolisp-source defun, the walk IS the same code on all four backends and gets code-point basis
and full-Unicode case folding for free. Iterative, so long strings cannot exhaust the stack.

`string=`/`string-equal` are the exception: per-backend intrinsics (`Environment` +
`Jvm`/`WasmStringEqCompiler`) because two-argument string equality is hot. Their
`:start1`/`:end1`/`:start2`/`:end2` shape is therefore handled THREE times, deliberately:
1. interpreter parses the keywords in Java (`Environment.boundedStringArg`);
2. both compilers lower the call onto `subseq` first
   (`LispMacroExpander.expandStringComparisonBounds`, dispatched only when
   `hasStringComparisonBounds`), so a keyword-free call compiles byte-identically;
3. the `#'string=`/`#'string-equal` wrappers (`BuiltinFunctionWrappers.stringEquality`) are
   `(a b &rest kw)` and re-extract bounds with `getf` -- without that,
   `(apply #'string= a b :start1 1)` would silently ignore them on the compile paths.

**Every bound is checked once, before the walk** -- the rule the sequence operators follow
(`.kb/sequence-bounding-keywords.md`, "Every bound is checked once"), with the same refusal: a
negative, non-integer (a nil start included) or past-int-range bound, one past the string's length
and a start past its end are `subseq`'s `type-error` (datum the refused bound, expected type its
range, report `SUBSEQ: invalid bounds S, E for string of length N`) on every backend, call position
and first class, string1's range before string2's. A nil `:end1`/`:end2` is the length.
- `string<` family: `%string-compare` calls `(%check-bounds sa start1 end1)` and
  `(%check-bounds sb start2 end2)` after the designator coercion and before the walk -- one
  definition, all four backends. The start is bound as given (no `(or start1 0)`).
- `string=`/`string-equal`: the interpreter's `boundedStringArg` refuses through `stringWindow`
  (shared with `boundedCaseConversion`) -> `subseqBoundsError`; the call-position lowering and
  the `stringEquality` wrappers cut with `subseq`, which refuses alike, reading a given start as
  written (`getfKwDefault`, `.kb/sequence-bounding-keywords.md`). Both coerce a designator that is
  no literal string with `(%string x)` before the cut: `(string= 'abc "BC" :start1 1)` was
  `SUBSEQ: The value ABC is not of type SEQUENCE` on the JVM and wasm until 2026-10-06.
- Evaluation order: the lowering hoists the operands and every computed bound in the call's order
  when it would otherwise run them in its own, and takes the first of a repeated keyword
  (`.kb/sequence-designator-evaluation.md`, "`string=` / `string-equal` with a bounding keyword").
- Deviations from SBCL, `subseq`'s own: a range is refused with the bound as datum (SBCL's is
  the cons `(start . end)`), and SBCL checks every bound's TYPE before any range (its lambda
  list declares `(MOD ...)`), so `(string= s s :start1 9 :start2 -1)` is its -1 and our 9. SBCL
  2.2.9's `string<`/`string>`/`string<=` over two LITERAL strings check no range at all
  (`(string< "abc" "abd" :end1 9)` -> 2, through `funcall` too; over `(copy-seq "abc")` a
  `type-error`), which is why the fixtures compare strings that are no literals.
- Before (measured 2026-10-06, four backends): only a nil start was refused. The `string<`
  family answered from the walk (`:start1 -1` -> -1 JVM, 0 wasm, the interpreter's `char`
  `type-error`; `:start1 2 :end1 1` -> 2; `:start2 4` -> NIL; `:end1 9` over a `copy-seq`
  string trapped on wasm, out-of-bounds array access); the interpreter's `string=` refused
  with a `simple-error`.
- Cost (2026-10-06, over every ci-spec case, the examples
  in `examples.yaml`, size-report, bench-report): most artifacts are byte-identical, among
  them every program that names no string comparison and every keyword-free `string=`. The
  shared defun cannot tell a keyword-free `string<` from a bounded one, so every program
  carrying the `string<` family pays the check (plus `_ckBounds` / `_ck_bounds` where nothing
  else brought it), and a program with a `handler-case` pays it again at the restart. The
  `stringEquality` wrapper's two `(%string x)`
  coercions add to a program carrying it (the compiled `eval`'s
  wrapper table); the ningle examples are the largest per-artifact shift. Selecting an unchecked `%string-compare`
  for a program that provably passes no bound was rejected: a function value, an `apply`, a
  run-time `eval` or a wrapper body injected after prelude selection can all pass one, and a
  wrong "provably" is the silent wrong answer this check exists to remove.
- Speed (2026-10-06, pinned, steady-state): the keyword-free `string<` and bounded
  `string-lessp` calls pay a few percent for the check; JVM bounded runs are bimodal (JIT) on
  base and after
  alike. A guard skipping the check for default bounds wins the P1 keyword-free time back but
  measured slower on the JVM's bounded loop, and costs bytes on every program. Bounded `string=`
  over variables (now coerced with `string`): within noise.
- ANSI `strings` (interpreter, suite `ca06bd9`, 2026-10-06): the same count passes before and
  after, the
  FAIL/ERROR sets identical name by name.
- Pinned by `StringComparisonBoundsFixture` (`PROGRAM`: sbcl's answers; `REPORT_PROGRAM`: the
  slots and text) in `LispEvaluatorTest`, `JvmLispCompilerTest`, `WasmLispCompilerIntegrationTest`
  (P1 and component), ci-spec `string-comparisons-refuse-a-bad-bound`; the nil start also by
  `StringNilStartFixture` and ci-spec `string-operators-refuse-a-nil-start`.

The `nstring-*` case conversions take `&key start end` and delegate the window to the
non-destructive sibling (`.kb/subseq-runtime.md`, "Bounded string operators"), taking the
unbounded fold when the window is the whole string. The interpreter's keyword walk honors the
FIRST occurrence of a repeated keyword (CLHS 3.4.1.4).
- Cost of refusing a nil start (checked 2026-10-05 over every
  ci-spec case, the examples in `examples.yaml`, size-report and bench-report): most compiled
  artifacts are byte-identical; the rest shrink, since the checked compare folds away what the
  unbounded call carried (a program carrying the
  compiled `eval`'s wrapper table shrinks too). An
  `nstring-*` program grows: the `&key` parsing is code the program had no other use for,
  and the growth repeats per additional `&key` defun. Speed: a keyword-free
  `nstring-upcase` loop is within noise on P1 and the JVM; routed through the bounded fold it
  measured slower on both, which is why the whole-string window skips it.

Compile-path consequence: a program calling `string>` never mentions `%string-compare`, so
`LispPreludeLibrary.process` selects prelude entries **to a fixpoint**. The interpreter resolves
prelude names lazily.

## Case fold is FULL Unicode, and PER CODE POINT everywhere
`string-upcase`/`string-downcase`/`string-capitalize` apply the single-code-point
`char-upcase`/`char-downcase` fold to EVERY character. Two load-bearing consequences: same
CHARACTER COUNT as the argument (`(string-upcase "straße")` is `"STRAßE"`, SBCL agrees), and no
context-sensitive rule (`(string-downcase "ΑΣ")` is `"ασ"`). Interpreter and JVM used to call
`String.toUpperCase(Locale.ROOT)`, which DOES apply SpecialCasing and Final_Sigma; **do NOT
"simplify" either back to the `String` overload.** The Clojure front end's case verbs are the
other side of that line: they DO map as `String` does, in a library helper of their own
(`.kb/clojure-frontend.md`, "Case mapping"), as Scheme's `string-upcase` does (`.kb/scheme-frontend.md`).
- Interpreter: `Environment.caseFoldString` / `capitalizeString` walk code points.
- JVM: one shared emitter `JvmStringCaseFold`; `JvmStringUpcaseCompiler` and
  `JvmStringCapitalizeCompiler` are thin mode selectors over it.
- WASM: `_char_upcase`/`_char_downcase`/`_char_canon` (`WasmCaseFoldRuntimeBuilder`)
  binary-search byte-aligned range tables in static data: `(from u24, len-1 u8, delta i24)`,
  7 bytes a record (690 upper / 674 lower / 696 canon ranges, 4,830 / 4,718 / 4,872 B on
  JDK 25). `_string_upcase`/`_downcase`/`_capitalize`
  (`WasmStringRuntimeBuilder.emitCaseFoldCore`) DECODE each UTF-8 sequence, fold the code point,
  re-encode -- they must never fold bytes. `_string_capitalize` finds word boundaries with
  `_char_alnum_p` = `_char_alpha_p(cp) || _char_digit(cp) >= 0`: `_char_alpha_p` binary-searches
  the `Character.isLetter(int)` table as `(from u24, len-1 u16)` 5-byte pairs (677 ranges,
  3,385 B), `_char_digit` the `Character.digit(cp, 36)` table as 7-byte triples answering
  `cp + delta` or `-1` (80 ranges, 560 B). Each of the five tables is its own
  `WasmTreeShaker.OwnedDataSegment` owned by its sole reader helper (`_char_upcase`,
  `_char_downcase`, `_char_canon`, `_char_alpha_p`, `_char_digit`), so `--optimize` drops each
  with its helper. Records are byte-aligned on purpose: a bit-packed table compressed worse
  under the data pack and left httpbin just under its saving floor.
- **Output-buffer sizing on WASM is derived, not assumed**: a fold can WIDEN a UTF-8 encoding
  (`U+0250` -> `U+2C6F`, two bytes in, three out), so `emitCaseFoldCore` grows the scratch to
  `inputBytes * (1 + WasmCaseFoldRuntimeBuilder.maxUtf8Growth()) + 2`, computed from the baked
  tables at compile time (1 today).
- `--no-gc` rejects the three at `collectCalls`, so it is not a fifth opinion.
- **33 characters do not come back** from `char-upcase` then `char-downcase` (181 304 305 383 453 456 459 498 837 962 976
  977 981 982 1008 1009 1012 1013 7296-7304 7835 7838 8126 8486 8490 8491), four in SBCL 2.2.9 (453 456 459 498), which
  takes the others for characters without case: `(char-upcase (code-char 181))` is 924 here, itself there, and ANSI
  `char-lessp.3`, `char-greaterp.3`, `char-not-lessp.3`, `char-not-greaterp.3` compare through it. Kept: the fold is
  `Character.toUpperCase(int)`, whose table the Java front end reads too, so a Lisp-only exception is a second one.
- **`alpha-char-p` / `digit-char-p` / `string-equal` are full Unicode on WASM too
  (2026-12-22, .todo/269).** `alpha-char-p` calls `_char_alpha_p`; `digit-char-p` calls
  `_char_digit` and keeps its weight when `0 <= w < radix`; `alphanumericp` (prelude `or` of the
  two) follows. `string-equal` walks both strings one code point at a time between their
  framing quotes and compares `_char_canon(cp) = toLowerCase(toUpperCase(cp))`, the normal form
  of `String.equalsIgnoreCase` -- so it agrees with `equalsIgnoreCase` for every code point
  including `U+0130`/`i`, Kelvin sign, dotless i, `ς`/`σ`, astral Deseret, and when the fold
  changes the UTF-8 byte length (no length-equality fast path; both ASCII bytes take an inline
  ASCII fold without a table call). `char-equal` compares `toLowerCase(cp)` (`_char_downcase`,
  already full Unicode), so `char-equal #\ı #\i` is NIL where `string-equal "ı" "i"` is T on
  the interpreter, JVM and WASM alike. Verified by a checksum over all 0x110000 code points on all four backends and ci-spec `character-predicates-and-string-equal-full-unicode`.
  Measured 2026-12-22 against 366e8eebe (raw / `gzip -9 -n`, B), every Lisp Worker shrinks or
  is byte-identical: hello-clack 819,974 -> 816,179 / 342,775 -> 339,413; hello-ningle
  1,767,903 -> 1,764,202; httpbin 146,879 -> 144,003 / 62,823 -> 60,191 (with the data-pack
  floor 1 KiB, `.kb/optimize-dead-code-elimination.md`); hello-mvcfn-one-source 305,244 ->
  301,889; hello-servlet-one-source 254,807 -> 251,530; the other Lisp Workers -3.1 to
  -4.0 KB raw; hello and hello-java byte-identical (staticEnd keeps the former tables'
  footprint, `WasmCaseFoldRuntimeBuilder.legacyLayoutBytes`, so addresses do not move for
  a program calling none of the helpers). Before the start-up-decoder and range-coded pack
  commits merged right after (`.kb/optimize-dead-code-elimination.md`), the Spring Workers
  compiled with the CLI and the pom's dependencies as `--java-source-dep` were
  hello-mvcfn-spring 926,335 -> 899,650 / 503,436 -> 490,069 and rest-controller 2,138,006
  -> 2,116,590 / 1,059,252 -> 1,053,909; on the merged tree (o86's measurement) they are
  hello-mvcfn-spring 799,624 / 437,424, rest-controller 1,933,852 / 955,127, lite
  hello-mvcfn 240,202 / 107,334, hello-servlet 205,344 / 90,257, mvcfn-spring 1,672,878 /
  826,168, spring-boot-webmvc 4,524,226 / 2,210,788. The Scheme `(scheme char)` classifiers
  still use their own JDK-generated tables (`.kb/scheme-frontend.md`).

## Character NAMES in `#\`
- **Short names** (`LispLexer.charByName`, mirrored by the two RUNTIME readers
  `JvmReadRuntimeBuilder` / `WasmReadRuntimeBuilder`, whose tables must stay in step): `Space`,
  `Newline`/`Linefeed`/`Lf`, `Tab`, `Return`/`Cr`, `Page`, `Backspace`, `Vt`/`Vertical-Tab`,
  `Bell`/`Bel`, `Nul`/`Null`, `Rubout`/`Delete`/`Del`, `Escape`/`Altmode`/`Esc`.
- **Unicode names** (`LispLexer.unicodeCharByName` ONLY): the UCD name with spaces as
  underscores, matched case-insensitively through `Character.codePointOf`. Read by the frontend
  lexer on EVERY backend, and none of the JDK's table travels into a compiled program.
  `U+` with ASCII hex digits (case-insensitive `U`) is read by all three readers, the name `char-name`
  answers and `name-char` takes, a lone surrogate included -- what `--dump-ir` spells one with
  (`.kb/ir-dump.md`) -- and so are `U` and the digits without the `+`, as SBCL 2.2.9 reads them (html
  libraries write `#\u200B`; ci-spec `runtime-read-char-literals`, `lite-builtins-residue`). The long
  spellings are deliberately NOT in the two runtime readers -- a run-time
  `(read-from-string "#\\IDEOGRAPHIC_SPACE")` would need the name table inside the artifact.
- **The first character after `#\` is read as a CODE POINT, not a UTF-16 `char`**
  (`LispLexer.readChar`; `FormatReader.readCharLiteral` for the formatter's CST front end
  mirrors it). A supplementary-plane literal (`#\😀`, U+1F600) is a surrogate PAIR in the
  UTF-16 source; scanning one unit at a time used to read only the high surrogate and leave
  the low surrogate to be lexed as its own, unrelated token (an unbound-variable error at
  eval time, or a truncated/corrupted literal out of the formatter). `SchemeReader.readCharacter`
  already scanned by code point and was never affected. Fixed 2026-09-26 (`.todo/a21`); pinned by
  `LispReaderTest#readsASupplementaryPlaneCharacterLiteralAsOneCharacter`,
  `LispEvaluatorTest#evalSupplementaryPlaneCharacterLiteralReadsAsOneCharacter`,
  `LispFormatterTest#keepsASupplementaryPlaneCharacterLiteralWhole` and the `#\` literal lines
  added to ci-spec `code-point-characters-beyond-ascii` (all four backends, including native).

## Print / read
- `princ` prints the glyph (`Character.toString(int)`, or the UTF-8 sequence on WASM via
  `emitPrintChar.emitGlyph` -> `_write_str`); `prin1` prints `#\Space` etc. for the standard
  non-graphic set (`LispChar.name`, `_charPrin1`, `emitPrintChar`) and `#\<glyph>` otherwise.
- `read-char` returns a full code point everywhere. Interpreter/JVM combine a
  `BufferedReader.read()` high surrogate with the peeked low half via `mark(1)` + conditional
  `reset()`. WASM `_read_char` decodes 1-4 bytes by dispatching on the lead byte's high bits (the
  `<0x80 / <0xE0 / <0xF0 / else` ladder); a truncated tail falls back to the lead byte as a bare
  CHARACTER on both the string-stream and WASI fd paths, matching the interpreter.

## The two halves of a surrogate pair meeting (2026-11-21)
A surrogate (U+D800..U+DFFF) is a CHARACTER like any code point, and a string may hold one
alone. **Where a string is MADE of pieces, a high surrogate followed by a low one is the one
character the pair spells, on every backend** -- what a JVM string, which is UTF-16, does by
its nature, and the rule the Java front end needs for text made of `toCharArray`'s units
([java-frontend.md](java-frontend.md), "The copies of `copyOf` and the halves of a surrogate
pair"). Where it happens:
- JVM: a `java.lang.String` built from the halves (a concatenation, `subseq` of a character
  vector) holds them as a valid pair, which `codePointCount` and every index read as one.
- Interpreter: a concatenation is a Java string already; `%normalize-string` (what a
  builder's `subseq` goes through) and `%reversed-chars-to-string` (`map 'string`, `coerce`)
  answer a string holding a high surrogate followed by a low one as the string read back from
  its Java text (`Environment.withPairsJoined`). A mutable string, a
  `LispString` of code points, keeps them apart, as the compile backends' character vectors
  do.
- WASM, in a module holding the Java subset's run time (`WasmLispCompiler.pairsJoined`: a
  defun of `eval/java.lisp`, which every such program has): `_charvec_to_str` encodes a low
  surrogate that follows a high one's three bytes as the pair's four, over them
  (`WasmStringRuntimeBuilder.emitPairJoin`); `_string_concat` checks the seam
  (`emitSurrogateSeam`: b's first byte `ED`, a's last three `ED A0..AF xx`, b's second
  `B0..BF`) and writes four bytes for six, the count one less; `_str_cat` hands a call whose
  piece after the first starts with `ED B0..BF` to `_string_concat` two by two
  (`WasmBulkRuntimeBuilder.buildCat`). Any other module is byte for byte what it was. A
  string constant holding a surrogate alone is its three bytes in every module
  (`StringTable.encoded`; `getBytes(UTF_8)` made it `?`).
- Not joined: a mutable character vector itself (`length`, `aref` see the halves; on WASM what
  `map 'string` and `coerce` answer is one, joined when it is next read as UTF-8); a WASM
  module of another language (a CL `concatenate` of the two halves is two characters there
  and one on the JVM and the interpreter, whose strings are Java's -- older than this rule);
  what is written out on WASM -- a surrogate alone is its three bytes there, where the JVM's
  and the interpreter's encoders write `?` and join two halves written one after the other
  (a Java program that can hold one alone writes as they do: `%java-written`).
- Measured 2026-11-21 (wasm, the Java size programs): `_string_concat` +261 B, `_str_cat`
  +249 B, `_charvec_to_str` +101 B, +611 to +688 B a program; a Lisp, a Scheme, a Starlark
  and two Clojure programs the same bytes as before.

## Java interop (JVM compile path)
`JavaBridgeTemplate`: a length-1 `int[]{cp}` coerces to `char`/`Character` when the parameter is
char-typed AND `Character.isBmpCodePoint(cp)`, and to `int`/`Integer` (the only path a
supplementary code point takes); a `java.lang.Character` return becomes `new int[]{c.charValue()}`.

## Mutation and eq
- `(setf (aref s i) ch)` / `%schar-set` stores one CHARACTER per slot on every backend; capacity,
  fill pointer and index are in code-point units. On the two compile paths the write goes through
  the shared `%schar-set-runtime` defun, not the site ([[string-write-runtime]]).
- `eq` on two `char=` characters is `T` on every backend (CL permits it; each rep is a value
  object): the interpreter's record `equals`, the JVM's `_eqv` `int[]` branch, and WASM's
  `emitEqComparison`/`emitEqlComparison` following a `ref.eq`-false miss with a
  `ref.test $type_char` guard (`emitCharCodePointEqOrElse`; `_equal` already had its branch).

## The UTF-8 <-> octets codec pair (`.todo/691`)
`rontolisp:octets-to-string` / `rontolisp:string-to-octets` are the only sanctioned way to cross
between a packed `(unsigned-byte 8)` vector and a string; a program hand-writing continuation-byte
arithmetic against either direction is the bug 691 closed. Both are plain `LispPreludeLibrary`
defuns (`am.ik.rontolisp.eval.LispPreludeLibrary`, keys `LispNames.OCTETS_TO_STRING` /
`STRING_TO_OCTETS`) -- no per-backend compiler case, no `Environment.defineFunction`: the decoder
delegates to the existing internal `rontolisp::%octets-to-string` (below), and the encoder is total
arithmetic over primitives every backend already compiles, so ordinary prelude splicing carries
both. **Do not add a `BuiltinFunctionWrappers` entry for either** -- that catalog is for names
`evalCons`/`compileCons` lower BEFORE generic function-call resolution ever runs (bfloat16-bits,
`typep`, ...); adding one for an ordinary prelude defun makes `resolveFunction`'s wrapper fallback
fire before the prelude ever loads the real definition, and the wrapper's own body calls the same
unresolved name again -- infinite recursion on the first `#'octets-to-string` or bare call.

**Decode is total and lenient, arm for arm the pre-existing internal decoder**
(`rontolisp::%octets-to-string` / `%octets-to-string-packed`, `.kb/fetch-http.md`,
`.kb/http-server.md`): a byte that leads no valid sequence, and a sequence the vector's end cuts
short, both decode to their OWN byte value as a one-character result, never a signal. An overlong
encoding and a UTF-8-encoded surrogate are NOT rejected by the lenient rule (only the strict
validator refuses them, and refusing falls through to the lenient arms) -- each decodes to the code
point its bits assemble, since a CHARACTER admits any code point 0..`#x10FFFF` including surrogates
(above). Two of them side by side stay two characters on the interpreter and wasm, and read back as
the one supplementary character they pair into on the JVM, whose strings are UTF-16
(`.kb/async-await.md`, "`read-all` is prelude Lisp"). Consequence: `octets-to-string` then
`string-to-octets` round-trips only for a WELL-FORMED,
non-overlong, non-truncated input -- a malformed byte's lenient answer does not generally re-encode
to the same bytes. **Encode is total** over every code point with no malformed case at all.
A character STREAM decodes malformed input by a different rule, Java's U+FFFD replacement, on
every backend (`.kb/character-sequence-io.md`, "Malformed input").

**The interpreter's native `%octets-to-string` used to reject any argument that was not
literally a `LispIntVector`, while the compiled backends' fallback fell through the
prelude's own `length`/`aref` loop and so tolerated a general (boxed) array too** --
exactly what a general array's `subseq` answered before the packed-width fix
(`Environment.packedCopyForElementType`, `.todo/698`), which is how the asymmetry
surfaced: the same program crashed on the interpreter and quietly decoded on the JVM and
WASM. `Environment.asOctetVector` closed it by widening the native mirror to accept any
rank-1 array of integers, matching the Lisp source's own acceptance -- only a genuinely
non-array argument still signals. `%octets-to-string-packed` is unaffected: answering
`nil` for anything that is not a packed byte vector (rather than a general array too) is
its designed declines-to-the-loop contract, not the asymmetry.

**Framing is not decoding, and the round-trip pair cannot replace a length classifier.**
`encode(decode(x)) = x` looks like a byte-count-free way to ask "how many of these bytes are safe to
act on now" (a streaming printer holding back an incomplete tail, or a decoder dropping one) -- it
is not: a byte that leads NO valid sequence at all (a real SentencePiece byte-fallback token, e.g.
`<0xC0>`) never round-trips at any prefix length, so the technique either stalls several calls
waiting for bytes that will never validate it, or -- worse, over a FIXED buffer that never grows
past the point a fallback would flush it -- drops the byte silently. Tried and reverted while
landing 691. The ONE lead-byte length table is `tokenizer::%utf8-lead-length`, exposed as the public
framer `tokenizer:complete-byte-prefix` (used by `tokenizer:decode` and `examples/llm/llm.lisp`'s
streaming printer) -- FRAMING ("how many bytes"), never DECODING ("what character"); pinned by value
over 0..255 plus `#(0xC0 0x41)`, `#(0xC1)`, `#(0xF5 0x41)` in `TokenizersLibraryTest`.
`%http-utf8-length` (http-server.lisp) is a different table (decoder, `#xF8` bound) and stays.

## Tests
ci-spec `code-point-characters-beyond-ascii`, `eq-on-characters-by-code-point`,
`string-case-ops-full-unicode`, `character-predicates-and-string-equal-full-unicode`,
`character-names-short-and-unicode`, `string-comparison-family`,
`octets-string-conversions`, `tokenizer-decode-drops-an-incomplete-trailing-sequence` (all four
backends). Per-backend: `LispEvaluatorTest#evalStringOrderingPredicates`,
`#evalStringCaseOpsFoldEveryCharacterIndependently`, `#evalStringCapitalizeIsFullUnicode`;
`JvmLispCompilerTest#compileAndRunStringOrderingPredicates`,
`#compileAndRunStringCaseOpsAreFullUnicodeAndLengthPreserving`;
`WasmLispCompilerIntegrationTest#stringOrderingPredicates`, `#eqOnCharactersComparesByCodePoint`,
`#stringCaseOpsAreFullUnicode`, `#stringCapitalizeWordConstituentsAreFullUnicode`;
`TokenizersLibraryTest#decodeBytesIsTheStreamingHalf`,
`#utf8LeadLengthIsHowManyBytesNotWhatCharacterOverEveryLeadByte` (the framer, by value, 0..255).

## Related
[[string-index-cost]], [[wasm-gc-strings]], [[reader-case-upcase]] (SYMBOL names, not CHARACTER
values), [[fetch-http]] / [[http-server]] (the internal decoder this pair's decode half wraps),
[[tokenizers]] / [[gguf]] (the two libraries whose hand-written decoders 691 deleted).
