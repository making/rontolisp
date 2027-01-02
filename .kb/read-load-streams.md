# `read`/`load`, `read-line`, file streams in all three backends

A runtime reader is emitted into compiled output (like `eval`). Interpreter `LispReader`/`Files`;
JVM recursive-descent `JvmReadRuntimeBuilder`; WASM `WasmReadRuntimeBuilder` over linear memory,
interning symbols to shared string offsets.

## Emitted reader: frontend parity, else SIGNAL
**Invariant: the emitted reader has FRONTEND PARITY; anything outside it SIGNALS, never misreads.**
`buildReadExpr` (JVM) / its WASM twin cover the frontend lexer's whole set: `(` (dotted pairs), `'`,
`"`, `)`, atoms (symbol / integer / bignum (JVM) / double / ratio / nil / t), and the `#` mirror —
`#'`, `#\` (the frontend's 9-name table and `U+` hex, the name `char-name` answers for a character
with no other; the first character a code point, so a supplementary-plane one reads as itself on the
JVM too), `#(...)`/`#nA(...)` (`#0A<datum>` without parens), `#*`/`#n*`, `#f(`/`#d(` packed float
arrays (`--simd` builds the VBLOCK layout), `#S(...)`, `#P"..."` (fixed PATHNAME layout),
`#x`/`#o`/`#b`/`#nR`, nesting `#|...|#`, `#C(re im)`.

- **`#C(` builds a complex only in a complex-capable program** (`ComplexCapability`, which admits a
  program that reads and spells `#c`/`#C` in a string literal): JVM `emitComplexArm` over `_ccomplex`,
  wasm `emitComplexArm` over `FUNC_C_COMPLEX`; anything but a list of two reals signals
  `ReadFailure.COMPLEX_PARTS_MESSAGE` (static, where the frontend names the count or the parts). In
  any other program it signals `COMPLEX_RUNTIME_MESSAGE` instead of reading the symbol `#C`. Cost
  (2026-12-03) in a reading program that cannot hold a complex: about +140 B wasm, +160 B class.
  ci-spec `runtime-read-sharp-radix-and-bit-vector-length` (SBCL-checked).

- **A radix token is a rational** (`[sign] digits [/ digits]`, CLHS 2.4.8.7-10): JVM `_readRadix` takes
  the token to its delimiter and asks `_rdRational`/`_rdInBase` (emitted in every reading class
  since); wasm `_rd_radix` parses it in one pass, `0-9a-zA-Z` against the radix. `#n*` (CLHS 2.4.8.4):
  fewer bits repeat the last, more or none with n > 0 and a constituent behind the bits are errors;
  wasm `_rd_bits` starts AT the `#` and reads n itself, so its `()` signature, and every non-reading
  module, stays as it was. ci-spec `runtime-read-sharp-radix-and-bit-vector-length` (SBCL-checked).
- **A token of dots alone and a leading `,` are errors** (CLHS 2.3.3, 2.4.7; the runtime reader
  resolves no backquote): JVM `_readAtom`, wasm `_read_expr`, unescaped tokens only.
- **A `,` ends a token, but in a decimal number's integer part** (`1,000` is 1000, a documented
  extension): between two digits behind nothing but a sign and digits, `*read-base*` 10. Decided
  while scanning, in places that must agree: `LispLexer.consumeDigitsWithGrouping` (the parse and,
  through `skipGroupedDigits`, the stop index), JVM `_readAtom`, wasm `_rd_token`. The comma stays
  in the token's text (`1,000x` is `|1,000X|`). `read` on a stream ends a token at any `,`: the
  digit behind it is a second character of lookahead.
  ci-spec `numeric-literals-with-comma-grouping`.
- **`#n(`** (CLHS 2.4.8.3) repeats the last element object; more than n elements, or none for n > 0,
  is an error. The compiled readers pass `~n` to the array function (`_readArrayN`, `_rd_arrayn`), so
  there is no function of its own. In a template the last element's FORM repeats, so a splice
  splices again (`` `#4(1 ,@l) ``, SBCL-checked; `LispReader.filled`).
- **A `#` argument of more than 24 bits is refused on all four** (`ReadFailure.ARGUMENT_BITS`), a
  label's excepted. SBCL signals a `type-error` for a length past its own limit.

- **Escapes** (`\c`, `|...|`, CLHS 2.1.4.6-7): a token holding one is a symbol, upcased only where
  unescaped, so what `prin1` prints reads back. A text ending inside one records end-of-file. The
  standard qualifier drop applies (`keyword::foo` is `:foo`, in `LispReader` too); `|NIL|` is nil.
  ci-spec `the-empty-name-is-a-symbol-like-any-other`.
- **Only an unescaped colon is a package marker** (CLHS 2.3.5): `|a:b|` and `a\:b` are one
  symbol of the current package, spelled `CL-USER::a:b` in `cl-user` (`.kb/symbol-runtime-api.md`, "The
  empty name"). JVM `_rdEscaped` / wasm `_rd_token` count the escaped and marker colons. The source
  lexer marks such a token `PackageRegistry.CURRENT_PACKAGE_QUALIFIER`, which the resolver and the
  interpreter's run-time read take as a bare token of the whole name. Limit: `|a:b|::c` splits at its
  first colon, where SBCL looks for the package `a:b`. ci-spec
  `a-colon-inside-a-multiple-escape-is-a-constituent` (SBCL-checked).
- **A `#` no dispatch claims is a `reader-error` on all four** (CLHS 2.4.8; `LispLexer.invalidSharp`,
  JVM `_readHash`'s `invalid`, wasm `msgSharp`): an undefined sub-character, whitespace, `)`, `#S`
  not followed at once by `(` (SBCL: "non-list following #S"), `#P` by a string, a digit run nothing
  claims. A `#` or `#<digits>` the text ends at is the end of input. `#C` and `#P` read their object behind whitespace (SBCL: `"#c (1 2)"` stops at 8);
  the raw skip takes it with them, so a failed guard skips `#c 5` whole. A failed `#+`/`#-` and
  `*read-suppress*` skip raw, so `#+ccl (#_foo)` reads. The compiled readers refuse the
  interpreter's native `#L` and `#N@`. The printers escape a name holding `#` anywhere (SBCL:
  `|A#B|`), so `prin1`/`read` round-trip. No source depended on the symbol (Quicklisp cache, 279
  systems, 2026-12-04): every such token is read under a library's own readtable (cl-interpol's
  `#?`, series' `#Z`, cxml's `#/`), sits in another implementation's file (`#_`, `#$`, `#"`) or is a
  script's `#!` line. ANSI `reader` (2026-12-08, with Backspace/Rubout below): interpreter 574 ->
  581, JVM and wasm 504 -> 511; `syntax.sharp-p.5` (`#P#.`) went from a misread to a refusal. ci-spec
  `runtime-read-sharp-syntax-and-invalid-constituents` (SBCL-checked).
- **Backspace and Rubout outside an escape are `reader-error`s** on all four (the invalid constituent
  trait, CLHS 2.1.4.2, whatever syntax a readtable gives them): `LispLexer.readSymbol`,
  JVM `_readAtom`, wasm `_rd_token` stopping at them for `_read_expr` to
  refuse, the prelude's `%rtr-token-text`. Wasm whitespace is 9..32 (`emitSkipWs`, `_rd_token`), so
  0..7 are constituents as on the other three; the other wasm scans (`#\` names, radix digits, the
  dot test) end a token at any byte <= 32.
- An unescaped token `#:` + a name holding another colon is an error on all four (CLHS 2.4.8.5;
  JVM `_readAtom`, wasm after `_rd_token`, unescaped tokens only).
- **A `cl-user` name starting with `"` is framed** (`LispSymbol.clUserSpelling`, `CL-USER::"a`): a
  compiled symbol is a bare string told from a framed string by byte 0, so a bare `"a` WAS a string
  (`'|"|` and `(read-from-string "\\\"")` were strings on JVM and wasm, and the latter trapped under a
  package). The readers frame it as they frame `|a:b|`; the one-argument `intern` frames it
  (JVM `emitEmptyNameSpelling`, wasm `_intern_sym`); the printers print it bare (the JVM arm only
  where the program reads, interns or spells such a name, `JvmLispCompiler.spellsQuoteName`; wasm's
  `framedNames` gate). ci-spec `a-colon-inside-a-multiple-escape-is-a-constituent` (SBCL-checked).
- **`#+`/`#-` in the one-argument `read-from-string`**: where the prelude `%read-guarded` is spliced
  (the program spells `read-from-string` and names `*features*` or spells `#+`/`#-` in a string
  literal), the emitted readers record `ReadFailure.FEATURE_GUARD` (8) instead of refusing, and the
  call site (`expandReadFromStringFailure`, `expandReadFromStringEnd`) hands the text to
  `%read-guarded` = `%read-from-string-full`, whose scanner resolves every guard and whose
  emitted-reader read of the rest can no longer meet one. Every other program
  signals as before. ci-spec `read-skips-a-failed-feature-guard`'s last row. Cost (2026-12-03), a
  one-call program that names `*features*`: 36,635 -> 102,626 B wasm, 79,589 -> 169,072 B JVM (the
  scanner and string streams). The reader changes of the same batch: a one-call program without it
  +347 B wasm / +234 B JVM, a `read` program +522 / +523; a program that neither reads nor interns,
  byte-identical on P1, component and JVM.
- **`#n=`/`#n#` and `#.` take the guards' route.** Where `%read-guarded` is spliced (also selected by
  `*print-circle*`, or a label or `#.` spelled in a string literal), the readers record bit 8 at a
  label; at `#.` only where its twin `%rd-evaluate` is spliced too (`#.` spelled in a string
  literal; it brings `eval`), and then the call site calls the twin instead. Both bind the special
  `%rd-marks` to `(t . 0)` (or `(:read-eval . 0)`) around the scan, and `%rd-sharp` writes
  `(cl-user::%rd-label= k "n" datum)`, `(cl-user::%rd-label# k "n")`, `(cl-user::%rd-eval k datum)`,
  `k` the marker's ordinal (`5.`, decimal under any `*read-base*`) -- marker lists the emitted
  reader reads -- which `%rd-unmark` resolves on the datum: a label names its datum before that
  datum's walk (a circle closes), a resolved node is not walked again, so the walk never meets a
  cycle. The form of a `#.` runs after the scan, outside the binding, so a read it makes is an
  ordinary one. **Trap**: `lowerMvProducer` asks for the stop index through `%read-from-string-end`
  after the datum read; the evaluating twin answers it from the stop its datum read recorded
  (`%rd-evaluate-end`, by text identity), or a `#.` in the text would run twice when a function's
  tail returns a `read-from-string`. **Trap**: a string literal spelling `#.` anywhere in the
  program is text it may evaluate: `EvalReferences` holds its tokens and sets `evaluates` (not
  `reads`, which would give every operator); without it the operators behind a `#.` of text read
  through a computed `read-from-string` got no reference (`make-array` folded, `push` undefined). Conses, arrays and instances are walked; an instance's slots in TEXT order (each
  slot's least ordinal, `%rd-first`), not layout order, so `#S(n :next #1=(a) :val #1#)` defines
  before it references and `#.` forms run as written. **Trap**: an `flet` taking arguments in
  `%rd-sharp` made every program that reads keep each built-in callable by name (JVM +290 KB, wasm
  +190 KB in a guard program); the marker code is inline. The interpreter's `#.` in an array or `#S`
  runs in text order too (`LispTrees.replaceDatumNodes` pushes children last to first). `%rd-list` hands a `#` with an argument or `#.` at a token start to `%rd-sharp`,
  which also fixed `read` of `(#1=a #1#)`: the old character scan took `#)` as a dispatch and ran
  to end-of-file, on all four. A digit argument saturates past `ARGUMENT_BITS`,
  so the dispatch character decides and `#123456789123456789=` is a label. The interpreter refuses a
  relabel within one top-level datum (`LispReader.refuseRelabel`; labels are cleared per top-level
  datum, `readTopLevel`). ci-spec `runtime-read-labels-and-read-time-evaluation` (SBCL-checked).
- **A template takes the same route** (2027-01-02). `LispPreludeLibrary.readsTemplates`: the
  program reads and a string literal spells a backquote before one of `` ( # , ' ` `` (prose
  quotes `` `a word' ``) or at its end, or it evaluates what it reads (`EVAL` with `read` or a
  `read-from-string` of no literal; `%rd-evaluate` is selected there too; UIOP's `ensure-function`,
  which reads and evaluates a designator and which its pathname operators reach, does not count: it
  took a program of those from 306,191 to 332,408 B wasm). Such a program's
  scanner and walk are other forms of the same entries (`TEMPLATE_SOURCES`): the scanner writes
  `(cl-user::%rd-bq k #\c datum)`, `,@` and `,.` under `#\@`, and the walk, which counts its
  level as `%rtr-level` does ([readtables.md](readtables.md)), hands each finished template to
  `%rd-template`. The emitted readers record bit 8 at a backquote where `%rd-template` is
  spliced; elsewhere they refuse (`ReadFailure.BACKQUOTE_MESSAGE`). A program that can `load` a
  file when it runs evaluates what it reads, and one that only calls `read` is asked the same
  questions as one that calls `read-from-string`, but for the guards, which `read` resolves itself.
  - **One small algorithm for every run-time read**, the interpreter's included
    (`LispReader.template`, set by `atRunTime`), so the four backends print one shape; a source
    keeps the reader's two paths, and its code. A nested template is the template of the inner
    one's code; a vector holding a mark is `(apply #'vector TEMPLATE)`; a label defined in the
    template stands for its template, and a circle there is a reader-error, as on the reader's
    other path; a label of a datum outside is a constant, as is a `#.` value.
  - **A comma between two digits is no mark** (`1,000`), so `%rd-list` holds the character before.
  - Cost, wasm P1 raw / gzip -9 and JVM class: templates over the label walk 67,759 / 29,145 ->
    71,948 / 30,629, 176,177 -> 184,572; `(eval (read))` 666,102 / 232,045 -> 670,122 / 233,275,
    1,249,203 -> 1,256,527; a `load` 668,429 / 232,965 -> 673,038 / 234,156, 1,256,962 ->
    1,264,762; a gated program ([readtables.md](readtables.md)) 96,837 / 42,505 -> 110,372 /
    46,715, 460,029 -> 488,512. Every other program that reads loses `_load`'s four messages (-68
    B wasm), and one that does not is byte-identical. ci-spec `runtime-read-backquote-templates`
    (SBCL-checked), `computed-stream-options` (a file).
- **`#nA` and `#P` take any object** (CLHS 2.4.8.12, 2.4.8.14; 2027-01-02): the contents are what
  `make-array`'s `:initial-contents` takes, and `%rd-build` makes the array or the pathname of an
  object known only when the program runs. The source reader (`Token.BuiltFrom`) builds it itself,
  unless a `#.` spells one of the outer levels: that becomes `(%READ-EVAL (%RD-BUILD n 'contents))`
  (read as a list, the marker was the level: `#2A(#.(list 1 2) (3 4))` held `%READ-EVAL`). At run
  time a program that reads and spells one in a string literal (`LispPreludeLibrary.buildsObjects`:
  one digit, and no list where the levels want one; or `#P#`) takes the guards' route for every
  `#nA` and `#P`, `(cl-user::%rd-build k n datum)`. Elsewhere both stay refused. Cost, wasm P1 raw /
  gzip -9 and class: `(read-from-string "#1A\"ab\"")` 27,469 / 13,800 -> 77,545 / 33,397, 59,784 ->
  188,805, most of it the label walk; not selected by `load` or `(eval (read))`, which it would
  cost 4,566 / 1,618 each. A program that changes a readtable and reads pays 7 B (`%rtr-sharp-datum`),
  any other nothing. ci-spec `runtime-read-sharp-radix-and-bit-vector-length` (SBCL-checked),
  `LispReaderTest#anArrayOrAPathnameIsOfAnyObjectBehindIt`.
- **`_read_expr` grows the memory for the text left before it assembles a string literal**
  (`emitReadString`, +19 B in a program that reads; [wasm-gc-strings.md](wasm-gc-strings.md), "Every
  write above"): without it a loop over `read` trapped at 200 KB of text, each new name keeping the
  text it came in.
- **Traps met building it** (2026-12-03, JVM): in a program that reads, a `funcall` of a computed
  function, or an `assoc`/`member` with `:test #'equal` (its runtime funcalls the test), keeps
  every built-in callable by name (`.kb/error-handling.md`): +400 KB class. So does any symbol whose
  member name is `EVAL`, a keyword `:eval` included (the eval gate matches member names). And a
  `format-arguments` report pulls the run-time `format` interpreter (+400 KB wasm): the prelude
  reports through `%text-control` of a built string. Hence the twin, not an evaluator argument.
- Cost of the instance walk and ordinals (2026-12-04, before -> after): a guard program
  (`(read-from-string "(#1=(17) #1#)")`, no instance) 121,838 -> 124,120 B wasm, 191,859 -> 193,984
  B class (the arm is dead there: `%obj-p` compiles to nil, but `%rd-first` stays); the same with a
  `defstruct` 311,443 -> 313,789 / 490,093 -> 492,331; `#.(+ 1 2)` 550,732 -> 556,363 / 645,240 ->
  650,454; a `read` program 96,403 -> 96,471 / 154,899 -> 154,455; a one-call program and programs
  that neither read nor intern byte-identical on P1, component and JVM.
- Cost (2026-12-03, before -> after): a one-call program that names `*features*` 102,626 ->
  122,208 B wasm, 169,286 -> 192,337 B class (the walk, its reports, the array accessors); a `read`
  program 79,305 -> 79,763 B wasm, 158,142 -> 169,104 B class (`%rd-sharp`, now called from
  `%rd-list` too, is a method beside its inlined copy); a one-call program 36,607 -> 36,800 B wasm,
  79,152 -> 79,348 B class (with the colon-name printer arm and the `#C` refusal); `(read-from-string
  "#.(+ 1 2)")` 550,561 B wasm, 644,851 B class (the eval runtime). A program that neither reads nor
  interns, byte-identical on P1, component and JVM.
- Errors: the readers throw a `simple-error` -- JVM with the frontend's EXACT messages, WASM
  `unreachable`, or in EH mode a catchable throw whose message is STATIC
  (`WasmReadRuntimeBuilder.emitErr`). Where a handler can see the class (`typed`, a landing pad), the
  call site's lowering takes that `simple-error` around `%read-from-string-raw` and signals a
  `reader-error` with its control and arguments, and every condition it signals carries a
  `make-string-input-stream` over the text (`expandReadFromStringFailure`): typed on all four, as the
  interpreter's (`LispReadException.isEndOfFile`, `LispEvaluator.foldStructLiteralsOf`). Cost
  (2026-12-03): a typed one-call program 53,683 -> 55,165 B wasm, 75,453 -> 77,759 B JVM.
- `#S`: an omitted slot takes a nil initform, re-reads a baked `EmittedReaderInitforms` constant text,
  or signals — never a silently wrong value. WASM decimal floats are the double nearest the token
  (`.kb/wasm-bignum.md`, "The runtime reader's decimal floats").
- Trailing dot: `5.`, `-5.`, `+5.` are the decimal INTEGER (CLHS 2.3.1) on all four; `1.e5` and `.5`
  floats; `5.e`, `5.x`, `1.2.` symbols. ci-spec `runtime-read-trailing-dot-integers`.
- Explicit `+`: dropped when a digit, or `.` and a digit, follows; a token the number attempts then
  refuse (`+5x`, `+1+`) is the symbol WITH its sign, as in the source lexer (`readNumber("+")`).
  ci-spec `runtime-read-explicit-plus-numbers`, `explicit-plus-number-shaped-symbols`.
- `read-from-string` reads the FIRST datum only. The interpreter parses the whole text and, only when
  that signals, cuts it at `LispLexer.datumEnd`, so `"5.)"`, `"abc)"`, `"1 (2"` answer the first datum
  like SBCL while a stray `)` ALONE or an unfinished datum still signals. ci-spec
  `runtime-read-stops-after-the-first-datum`.
- Dotted pairs: `.` is a dot token only when the next byte is a delimiter (whitespace `( ) ' " ;`) or
  EOF (`LispReader.readList`, `buildReadList`, `buildReadListBody`).

Pinned by `Jvm/WasmLispCompilerTest#compileReadFromString{CharLiterals,VectorsAndArrays,StructLiterals,SymbolParityAndBlockComments,ReaderErrors*}`,
ci-spec `runtime-read-*`, `read-from-string*`.

## A symbol token reads in the current package
**Invariant: a compiled run-time read interns as CL's reader does, on every path into the emitted
readers: `read-from-string`, `read`, a computed `load`, a `#S` type name, a slot value.** A bare token
interns in `*package*`; a qualified one in the package the qualifier names, the current package's
nicknames read first.

- **One definition**, `(%read-home symbol qualifier)` (`LispMacroExpander.injectReadHome`) over
  `intern`'s computed-designator lowering, injected after the prelude and the pruner so a dead read
  costs nothing. The readers call it for a TOKEN only (the interpreter's `symbolHome` rule): not for
  `quote`/`function`, a standard-qualified token (`cl-user::foo` stays bare under `P`), a keyword, or a
  token with a colon past a qualifier's (`p:out:x`, which SBCL refuses). Where `cl-user` is not pristine a
  standard-qualified token asks too, with its qualifier: `cl-user::foo` is the symbol a used package exports.
- **Why not a walk over the datum**: `cl-user::foo` and `foo` leave one spelling, `quote` under a
  package using no `cl` would be re-homed, and `#S` looks its type up during the read.
- **The gate** (`readsUnderAPackage`): the program spells `read-from-string`, `read` or `load`, and
  assigns a package other than `cl-user` at top level, mentions `*package*` anywhere (not counting
  `with-standard-io-syntax`, which binds `cl-user`), defines a package a qualifier can name, names a
  local nickname, or widens `cl-user`. A pristine `cl-user` answers a bare token at once
  (`clUserIsPristine`). What a package reaches is one answer for the whole compile, as for `intern`. A `cl-user`
  with the Gray stream names alone has a definition of its own (`.kb/packages.md`, "The Gray stream names in
  cl-user").
- **What a seeded package passes on is answered for a package the program names, of the symbols it holds**
  (`uiop:getenv` is `uiop/os:getenv`): `PackageResolver.reExportersNamed` takes a qualified token or an
  `:import-from` of the source, and a string of the resolved program that holds such a token or ends in the
  package's qualifier. Of any other the module has no function, and nothing in it is the symbol the read could
  be compared with.
  - Where `%read-home` looks a qualifier's package up, the package has a `%baked-access%` row of those names.
    Elsewhere the readers have a table of their own (`BakedSymbolAccess.reExports`): WASM 6 bytes a symbol over
    the spelling the module holds (`emitReExported`), the JVM a string searched for the token, or as many as
    the lines need (`_rdStandardSpelling`, `.kb/jvm-method-size-limits.md`): 65,535 bytes are about 800
    symbols of `rontolisp` under its two names.
  - WASM leaves out a symbol the module does not spell: a function the program calls and nothing reaches by
    name. Its token then prints as it was read.
  - A program that names `closer-common-lisp` takes the lookup: that package passes on all of `cl`.
  - **Own names of a built-in package a source string qualifies** (`PackageResolver.stringNamedPackages`, noted in `resolveProgram`) enter the table of a reader with no `%read-home`, under every qualifier of the package (`ownedSeededSymbols`, 6 bytes a symbol): `"rl:version"` and `"rontolisp::version"` answer `rontolisp:version`. Gated on a string token because ungated grew 16 of 249 reading corpus cases (all 15 naming `rontolisp:`) by 159..297 raw; with the gate only ci-spec `a-gated-built-in-answers-a-name-a-string-spells` grows (+187 raw / +143 gzip, 2026-12-29); hello-ningle, httpbin, a small reader and `(print (eval (read)))` are byte-identical (a probe with 7 entries +85). A package named only by a qualified symbol, no string, keeps the spelling.
    - **No string of a bundled definition counts** (`ImplementationNames.isBundledDefinition`, by the name it defines): nothing of the program reads a token out of a docstring or a message of the implementation's. Counted, those of `clojure.lisp` alone gave a program that names no package 1,985 lines (`clojure-http-spec.yaml`) and 5,703 (`clojure-spec.yaml`), 78 KB and 231 KB of JVM class, past one constant. Both have none (2026-12-30); the http program's component is the same bytes either way, 749,096 / 234,738.
  - **Under `%read-home`, a held internal name of a seeded package answers itself** when a source string IS the whole internal token (`"asdf::author"`): `PackageResolver.internalNamePackages` names the package (whole-string token, noted in `resolveProgram` so a compiler-expanded string is no source string), and its row carries the held internal names (`heldReExports(..., ownInternal)`). hello-ningle is byte-identical (2026-12-29): its large strings and compiler-made strings mention `RONTOLISP::...` tokens.
  - Cost of the table, P1 `--optimize=size` raw, 2026-12-29: none in a program that reads and calls no function
    by name; 122,245 -> 122,487 for 20 functions of `uiop`, 174,329 -> 174,705 for 47 (ci-spec
    `uiop-temporary-files-staging-and-null-streams`, whose `ensure-function` reads). Rejected: a defun over a
    quoted list of the tokens, 122,990 and 176,236; `%read-home` over the row, 123,791; the whole row in
    hello-ningle, 271 B more than the names it holds.
- **The WASM reader asks `%read-home` in one place**, and a `#S` type name is read by `_read_expr`: 757 to 762 B
  raw in every module that has both. A symbol's id is its offset, so the directory search reads its spelling
  there; a string or an uninterned symbol has a negative one. hello-ningle, its rows of re-exports included,
  533,401 / 266,911 -> 532,875 / 266,811 (`--no-wasi --optimize=size`, 2026-12-29).
- **A baked initform's text must not home** (`EmittedReaderInitforms.initTexts`): a homing program's
  text spells a bare symbol `CL-USER::CAR`, which the reader takes as spelled.
- Cost (2026-11-05): `intern`'s lookup with the 7.4 K standard names, about +20 KB class / +27 KB wasm.
  100,000 tokens under `P` vs `cl-user`: 165 / 38 ms JVM, 400 / 34 ms wasm, 97 / 67 ms interpreter;
  the first read decodes the tables (about 1 s on wasm). No per-package memo: nothing reads that much.
- Limits: a qualifier naming no package keeps the spelling, and a single colon on an internal name
  interns as `::` does, on all four, where SBCL signals; `t` and `nil` read ahead of any package
  (`.kb/pretty-printer.md`). A compiled read keeps the spelling of a name a seeded package passes on where the
  program names the package nowhere (text from outside alone does) or does not hold the symbol, and of a
  single colon on a name the package lacks (`uiop:nosuch`), where the interpreter reads `uiop::nosuch`.
  Own names and internal names answer only from a source string token (whole string for an internal name):
  a token only in a symbol or built at run time keeps its spelling.

Pinned by ci-spec `a-run-time-read-interns-in-the-current-package` (SBCL-checked),
`a-run-time-read-in-a-cl-user-that-uses-a-package`, `a-gated-built-in-answers-a-name-a-string-spells`,
`LispMacroExpanderTest#onlyAProgramThatCanReadUnderAnotherPackageCarriesTheReadersHome`,
`JvmLispCompilerTest#whatARunTimeReadLooksUpIsCutPastOneMethodAndOneConstant`.

## A list's length costs the reader no stack
`_readList` / `_read_list` loop down the list, so depth is nesting, as in `LispTrees`
(`.kb/interpreter-stack.md`). ci-spec `runtime-read-of-a-long-list`.

## `read` is PRELUDE RONTOLISP, not a primitive on any backend
One `LispPreludeLibrary` entry (`read` + the `%rd-*` family), so all four backends run one code path.
It consumes exactly ONE datum's characters and leaves the stream after them.

- **The scanner only DELIMITS** (mirroring `LispLexer.skipDatum`); `read-from-string` parses the
  text, so a syntax gap of the emitted reader is identical for `read`.
- **Except `#+`/`#-`, which the scanner RESOLVES** (`%rd-guard`), at top level and at a token start
  inside a list or vector, so the compiled backends -- whose emitted readers know no `#+` -- read it
  too. The feature expression is read with a `:` prefixed to every unqualified token (the
  `*package*`-is-`KEYWORD` rule, which no backend's reader can be told) and tested against the live
  `*features*`; a qualified name matches a non-keyword entry by NAME, since a symbol read back is not
  `eq` to the one pushed ([[reader-features]]). A nested guard inside a failed guard's form is
  evaluated like SBCL's. Malformed expressions are `simple-error` with SBCL's messages. Pinned by
  `ReadFeatureGuardFixture` (ci-spec `read-skips-a-failed-feature-guard`) in the three backend suites.
- The character a terminator gives back rides the `unread-char` cell — what makes `read` +
  `read-line` on one stream work.
- **After the object, ONE whitespace character is consumed** (CLHS 23.2); a terminating macro
  character is unread instead.
- An INCOMPLETE datum signals `end-of-file` whatever `eof-error-p` says.
- **Trap**: `read` needs BOTH compile-path passes — `LispPreludeLibrary.process` and
  `UnreadCharLibrary.process` — in `CompileFrontend`'s order; neither run = call-time "The function
  READ is undefined".
- Dead: `JvmReadRuntimeBuilder`'s `_read`/`_readStream`.

Pinned by `LispEvaluatorTest#read*`, `JvmLispCompilerTest#compileAndRunRead*`,
`WasmLispCompilerIntegrationTest#read*`, ci-spec `read-stream-datum-by-datum`.

## `read-from-string` answers the STOP INDEX, and honors `*read-suppress*`
**Invariant: the second value and the suppressed mode exist on ALL FOUR backends.**
- The index is `%read-from-string-end`, emitted ONLY by the multiple-value lowering of a
  `read-from-string` producer (`LispMacroExpander.isMvProducerForm`), so a plain call pays nothing.
  The interpreter's `LispLexer.datumEnd` is a RAW-CHARACTER scan, so it answers for text the parse
  refuses.
- **The index counts CHARACTERS (code points)**, as SBCL does: `"日本 x"` -> 3, `"😀 x"` -> 2. The
  interpreter and JVM convert a UTF-16 index; WASM counts non-continuation bytes. ci-spec
  `read-from-string-stop-index-counts-characters`.
- CLHS 23.2 decides the last character, for ANY datum (SBCL-verified): a whitespace terminator is
  CONSUMED, a terminating macro character given back. `"(1 2) x"` -> 6, `"\"str\" x"` -> 6.
- `*read-suppress*` (CLHS 2.2): the datum is consumed and NOTHING parsed, so an unknown package, a
  bogus character name and an out-of-range digit pass; what no datum is (a stray `)`, `#<`, `#)`, `#`
  before whitespace, no datum at all) still signals. The interpreter's built-in reads it through
  `Environment.setReadSuppressQuery` (the built-in holds the GLOBAL environment; the binding is
  dynamic) and scans with `LispLexer.datumEnd`, which signals. The VARIABLE exists on all four: a
  program naming it or `*read-eval*` gets a `defvar` (`LispMacroExpander.PRINTER_MODE_VARS`), so
  puri's `#u` compiles; ci-spec `source-reads-with-the-readtable-an-eval-when-installs`.
- Compiled: a program that names the variable and reads gets the prelude `%read-suppressed` (selected
  by `referencedBySurfaceForm`, rooted in `LibraryDefunPruner.SYNTHESIZED_ENTRIES`), and the presence
  of that defun is the compilers' gate: the one-argument call tests the variable and scans
  (`expandReadFromStringFailure` with `definedFunction`), and `%read-from-string-end` becomes
  `(if *read-suppress* (%read-suppressed s) (%read-from-string-end-raw s))`. Any other program is
  byte-identical. `%read-suppressed` binds the variable to nil for the scan, so a `#+` guard reads its
  feature expression; `read`'s own scan under a true variable does not, so there every guard fails, on
  all four (the interpreter's `%rd-feature` read answers nil too). Cost (2026-12-03): the scanner and
  string streams, a one-call program 33,820 -> 97,105 B wasm, 74,862 -> 156,883 B JVM.
- The scan (`%rd-sharp`, shared with `read`): an infix argument then the sub-character; `#n'`,
  `#n.`, `#n=` take a datum, `#n#` ends; `#<`, `#)` and `#` before whitespace are `reader-error`;
  `#\x` reads a token. `LispLexer.skipDatumOrConditional` follows the same rules. A `read` program
  grew 90,682 -> 95,293 B wasm with them and the reader changes (2026-12-03).
- Measured on the ANSI `reader` chapter (2026-12-03, a diff of passing names): JVM 217 -> 432, wasm
  218 -> 433, interpreter 555 -> 562, none lost; then (feature guards, `"` names, `#0A`, `U+` names,
  `#:a:b`, a supplementary `#\` literal) JVM 432 -> 461, wasm 433 -> 461; then (`#C`, labels, `#.`,
  a colon-leading uninterned name) JVM and wasm 461 -> 478, interpreter 562, none lost; then
  (2026-12-04, the readtable reader, [readtables.md](readtables.md)) JVM and wasm 478 -> 490,
  interpreter 562 -> 573, none lost. What the interpreter passes and the backends do not is the 87
  `set-syntax-from-char` trait tests an `eval`ed macro builds, nothing else; the
  backends pass `read-symbol.11`-`.13` and `.25` where the interpreter does not.
- **`read` must stay SINGLE-valued**: its prelude body ends in `(values (read-from-string
  %rd-text))`; without that `values` the index rides out of the tail.
- **The publication is TAIL-position only** (`spillEscapingMvProducers`): publishing on every call
  leaks a discarded call's index as an enclosing form's second value.
- The producer is recognized at ONE argument only; a call passing more is the next section's defun
  (`settleTail`, `isReadFromStringWithArguments`).

Pinned by `LispEvaluatorTest#readFromStringAnswersTheStopIndexAsItsSecondValue`,
`#aDiscardedReadFromStringLeavesNoSecondValueBehind`,
`#readSuppressConsumesTheDatumAndAnswersNil`, ci-spec `read-suppress-consumes-one-datum`
(SBCL-checked),
`JvmLispCompilerTest#compileReadFromStringStopIndex`,
`WasmLispCompilerIntegrationTest#readFromStringStopIndex`, ci-spec
`read-from-string-stop-index`.

## `*read-base*`: every reader reads a rational token in it
**Invariant: on all four backends, under a base other than 10, a token that is `[sign] digits [/
digits]` in the base is that number, ahead of every other reading; one that would be that shape in
decimal but holds a digit past the base is a symbol; every other token reads as in base 10** (a
trailing dot, a float; so `1s0` is a float in base 16 where `1f0` is 496). Against SBCL 2.2.9: 100
tokens over bases 2 to 36 agree on all four but a double's `d0` (one float type). ci-spec
`read-base-reads-rationals-in-its-radix`.
- Interpreter and source reads: `LispLexer.lexRationalInReadBase`. A token holding an escape is no
  number. JVM `_classify` -> `_readBaseNow` (`JvmRawGlobals.reserved` names the variable, since the
  method reads the field directly). WASM `emitReadBaseArm`, ahead of the qualifier drop (`CL:FF` is a
  symbol, `NIL` in base 36 a number); `--reentrant` reads the task slot (`ReadBaseVar`); no new
  function or local, since an index would shift the component blobs.
- **Only a program naming the variable pays** (its `defvar` makes the global). A base only a run-time
  string names is not honored.
- A value no radix is reads as 10 on all four; SBCL's declared type refuses the binding.
- Limits: `#S`'s type name stays a symbol; `|ff|` and `\ff` are symbols.
- A compile's own source: compile-file semantics ([readtables.md](readtables.md)), so a top-level
  `(setq *read-base* 16)` changes the interpreter's read of the next form and only the run-time reads
  of a compiled program. `load` does not bind the variable, in SBCL neither.

## The one-argument `read-from-string` refuses malformed text
**Invariant: text holding no datum (empty, whitespace, comments) or ending inside one (a list, a
string, a quote, a dotted tail, `#(`, `#S(`, `#|`, `#\`) is `end-of-file`; a `)` where a datum is
due, a `.` token with nothing before it in its list (`( . a)`, `#( . a)`) and a dotted tail followed
by more than one object (`(a . b c)`) are `reader-error`, reporting `Unexpected ')'`, `Nothing
appears before '.' in list` and `More than one object follows '.' in list`, on all four backends**
(SBCL's classes; the interpreter's texts).
- The emitted readers never throw for these; they RECORD how the parse ended -- JVM `_readFail`
  (`JvmReadRuntimeBuilder.FAIL_FIELD`), WASM `READ_FAIL_ADDR`, which SHARES the block-comment depth
  cell (no free word below `DATA_BASE_OFFSET`): bit 0 the text ran out (an OR, so an earlier error
  survives), 2 a stray `)`, 4 a dot with nothing before it, 6 a second object after a dotted tail
  (`ReadFailure`). An error also moves the cursor to the end, so every enclosing reader unwinds through
  its end-of-input path and no later `#|` overwrites the cell; the error is `failure & 6`.
- The call site signals (`LispMacroExpander.expandReadFromStringFailure`): typed behind a landing pad,
  plain `%error` with the same text otherwise (the `lowerParseError` split).
  `READ_FROM_STRING_FAILURE_SITES` stands in for both tags in `conditionNarrowing` / `usedLayoutTags`.
  Typed, the conditions carry a string-input stream over the text (above, "Errors").
- Runtime `load` (`_load`, both backends) reads the same record after each form and answers the text
  from the bad one on as a string, which `%load-source` goes on with by `read`, after the forms
  before it ran (SBCL's order): so a guard, a label, a template or `#.` (bit 8) is read and a
  malformed form signals `read`'s condition, `end-of-file` or `reader-error`, as the interpreter's
  `load` does. In a program that can change a readtable `_load` parses nothing and answers the whole
  text. Kept for speed: a 231 KB file of plain forms loads in 0.10 s, the same file behind one
  `defmacro` with a template in 0.17 s (wasm P1 CPU, 2027-01-02). The reader has one cursor,
  and a form may read or load itself: `_load` keeps where its text goes on in a local and sets
  source, cursor and record again in front of each form. Without that a form calling
  `read-from-string` ended the load, silently. Its answer is told apart by `stringp`: `streamp` is true
  of the `t` a whole file answers, and the load then waited on standard input. Pins:
  `WasmLispCompilerIntegrationTest.loadMultipleForms`,
  `JvmLispCompilerTest.compileAndRunLoadMultipleForms`.
- The interpreter's `load` reads a Common Lisp file FORM AT A TIME (`SourceLanguage.readForms`,
  [readtables.md](readtables.md)); `loadReadError` signals `end-of-file` / `reader-error` reporting
  `LispReadException.reason`, while the Java message keeps `file:line:column:`. A form the lexer cuts
  off reports the LEXER's error (`Unterminated block comment`). A Scheme / Clojure file is lowered
  whole through `SourceLanguage.readUntilError`: a read error there runs no form.
- Compiled-only leniencies left: `(a . . b)` is the "more than one object" report there, `Unexpected
  '.'` on the interpreter (both `reader-error`); `#` alone reads as a symbol everywhere.

Pinned by `ReadFromStringMalformedFixture` (ci-spec `read-from-string-refuses-malformed-text`) in the
three backend suites, `JvmLispCompilerTest.compileAndRunLoadRefusesAFormTheTextEndsInsideOrAStrayCloseParen`,
`WasmLispCompilerIntegrationTest.loadRefusesAFormTheTextEndsInsideOrAStrayCloseParen`,
`LispEvaluatorTest.loadRunsTheFormsBeforeAMalformedOneThenSignalsACatchableCondition`,
`LispReaderTest.aPrefixReadAnswersTheFormsBeforeTheFirstError`.

## `read-from-string`'s whole lambda list is ONE prelude defun
**Invariant: a call passing more than the string is `(%read-from-string-full ...)` on all four
backends, in call position (`LispMacroExpander.expandReadFromString`) and through `#'read-from-string`.
The one-argument call keeps the built-in, byte for byte.** CL's lambda list is the defun's own, so
keyword errors behave as any defun's.
- The body is `read`'s over a `with-input-from-string` window. No datum answers `eof-value` or
  signals as `eof-error-p` says; an incomplete datum is `end-of-file` WHATEVER it says.
- The index is `:start` plus the window stream's `file-position`, on every target (`--no-wasi` too:
  `WasmLispCompilerIntegrationTest.noWasiStringStreamsAnswerFilePosition`). A `read-char` drain would
  make the successive-forms idiom `(read-from-string text nil eof :start pos)` quadratic. The scanner's
  terminator is TAKEN and counted back when kept, so no pushed-back character outlives the stream.
- The bound check is the window's `subseq` (`.kb/sequence-bounding-keywords.md`).
- Selection (`LispPreludeLibrary.referencedBySurfaceForm`, `LibraryDefunPruner`): a call with more
  than one argument, or a designator that may be called with more (`mayPassMoreThanOneArgument`);
  the full `#'read-from-string` wrapper `(s &rest r)` goes in with it
  (`BuiltinFunctionWrappers.HELPER_WRAPPERS`).
- Its `#+`/`#-` is resolved on every backend; the one-argument call resolves it on the interpreter only.
- The full call is slower than the one-argument read: the scanner walks in Lisp what that does natively.

Pinned by `ReadFromStringLambdaListFixture` (`.PROGRAM`, sbcl's answers, ci-spec
`read-from-string-takes-its-whole-lambda-list`; `.REPORT_PROGRAM`) in the three backend suites,
`LispMacroExpanderTest.aReadFromStringCallPassingMoreThanTheStringCallsThePreludeDefun`,
`LispPreludeLibraryTest.theFullReadFromStringIsSplicedOnlyWhereACallCanPassMoreThanTheString`.

## `read-line`, `read-char`, `peek-char`
- **`#'read-line`'s eof-error-p defaults to nil**, as the call site's does. The Gray and pushback
  wrappers (`BuiltinFunctionWrappers` dispatch tables, only beside their dispatch defuns) pass it
  through; the plain wrapper is not reference-gated, so it signals the `end-of-file` through the prelude's
  `%read-line-full`, spliced where the value can be handed a true one (`mayPassEofErrorP`: not for a
  `(funcall #'read-line s nil ...)`), and elsewhere a true one reads as none given. Pin:
  `ReadLineValuesFixture`, ci-spec `gray-stream-operators-as-function-values`,
  `stream-operators-refuse-a-stream-of-the-wrong-direction`.
- `read-line`'s second value, missing-newline-p, comes off a separate read that sees the
  terminator, used only where a consumer or a tail can observe it ([[multiple-values]],
  "read-line's missing-newline-p").
- **A line ends at LF alone; one CR just before the LF (or the end of input) is dropped** -- on all four
  backends, so a lone `\r\n` line reads `""`, and a CR no LF follows stays in the line. SBCL keeps the
  CR before the LF/EOF; the drop is this project's CRLF convention (HTTP over a socket). Never
  `BufferedReader.readLine` (it ends a line at `\r`): interpreter `TerminatedLine`, JVM `_lfLine` /
  `_readLinePair`. Pinned by ci-spec `read-line-ends-a-line-at-line-feed-alone` and
  `ReadLineValuesFixture.carriageReturnProgram` / `carriageReturnFileKindsProgram` in the three suites.
- `read-char`: WASM reads ONE BYTE per host call of an fd. **Trap**: the
  compilers evaluate multi-argument call forms right-to-left, so sequence consecutive `(read-char s)`
  calls through `let*`, not `(list ...)`.
- `peek-char`: only "the next character, left in place" is a primitive (`%peek-char`,
  `PEEK_CHAR_INTERNAL`); the SKIPPING forms are one shared `LispMacroExpander.expandPeekChar`
  lowering, behind a runtime `(null ...)` test for a non-literal peek-type. **The `characterp`
  guard in the loop's end test is load-bearing**: with a nil `eof-error-p` it ends the loop on the
  eof-value instead of skipping forever. Interpreter/JVM `mark(2)`/`reset()`; WASM has no reset, so a
  WASI fd parks the BYTES the character was decoded from in the fd's byte pushback
  (`PUSHBACK_KEY_ADDR` / `PUSHBACK_BYTES_ADDR`, `.kb/character-sequence-io.md` "Malformed
  input"), which every character read takes first.

## `open` / `with-open-file` / `%probe-file`
- `with-open-file` is a plain macro (`expandWithOpenFile`) over `open`/`close`.
- The positional form's direction is ONE literal token so both compilers resolve the mode at
  compile time (`compiler.OpenModes`); `:append`, `:overwrite`, `:io-append`, `:io-overwrite` are
  normalized direction + `:if-exists` spellings (`LispNames.outputDirectionToken`).
- **A failed `open` signals a `file-error` on every backend**, carrying the designator as given
  and reporting `OPEN: cannot open file <namestring>`. Compiled: ONE call-site lowering,
  `LispMacroExpander.expandOpenFileErrorSignal`, over the internal `%open-or-nil`. `%file-error` is
  the `%program-error` split (`lowerFileError`), so the whole-program scans cannot see the
  construction and take `LispMacroExpander.FILE_ERROR_SITES`' presence for the tag
  (`conditionNarrowing`, `WasmLispCompiler.usedLayoutTags`).
- **A `load` that cannot open its file signals a `file-error` on every backend**, reporting
  `LOAD: cannot open file <namestring>` (`expandLoadFileErrorSignal`; `isRawLoadCall`; `LOAD` is in
  `FILE_ERROR_SITES`). So does one whose file cannot be read: a DIRECTORY opens on Preview 1, and the
  errno of `fd_read` is the answer then, its count being what the last write left (`_load`; dropped,
  it read forever). The component answers T for a directory, an empty file to it: `adapter.wat`'s
  `fd_read` drops the read's own result. `_load` closes what it opened -- the adapter has 64 slots.
  Tests: `WasmLispCompilerIntegrationTest#loadMultipleForms`,
  `#loadRefusesAFormTheTextEndsInsideOrAStrayCloseParen`. `require` and ASDF components keep
  `cannot read file <resolved>`. A top-level literal `(load "missing.lisp")` still fails the compile
  in `LoadInliner`.
- **`with-open-file` closes only a stream** when its open may answer nil (`buildWithOpenFileFrom`'s
  `mayBeNil`, CL's `(when var (close var))`); `close` of nil is a `type-error` ("The stream
  operators that take a stream" in `.kb/error-handling.md`).
- `--component`: with no `--dir`, `adapter.wat`'s `$ensure_preopen` caches `-1` and `$path_open` turns
  it into an errno (not a handle-0 trap).
- **`%probe-file` stays a string-in/string-out PRIMITIVE**, not `open` in a `handler-case`: nil is
  cheaper than catching a condition, works outside EH mode, and `--no-gc` rejects catching. Public
  `probe-file` is prelude Lisp over it, probing the `%real-path` spelling. Contract: the namestring as
  given when the file exists (no link resolved, nothing absolutized), in DIRECTORY form (one `/`
  added) for a directory, nil otherwise -- also for a FILE spelled with a trailing `/` (POSIX's
  ENOTDIR, which both WASM hosts give; `File`/`Path.of` drop the separator, so the JVM and the
  interpreter spell the rule). A link counts when its target does. The interpreter goes through the
  installed **`SourceLoader.exists`**, never `Files`, so the playground's in-memory loader answers
  (`fileSystem()` OVERRIDES with `Files.exists` — a read is wrong for a file that is not decodable
  text). JVM `JvmProbeFileCompiler`; WASM `_probe_file` closes the fd (`probeFileLeaksNoDescriptor`).
- **The interpreter's write side is the SourceLoader too** (2026-12-23). `SourceLoader` carries
  `hasFileSystem()` (default true), `openInput`/`openOutput(path, append)`/`fileSize`/
  `deleteFile`/`renameFile`, whose defaults use `Files`; `LispEvaluator.setSourceLoader` installs
  the loader into `Environment.globals.files`, where the interpreter's `open` (char and binary
  streams), `%delete-file`, `%rename-file`, `file-length` and `file-position`'s `:end` read it.
  A loader with `hasFileSystem() == false` (the playground's `UploadedFiles`) gets plain
  `BufferedReader`/`BufferedWriter` char streams and `BufferedInputStream`/`BufferedOutputStream`
  binary ones; `file-position`'s binary query answers `streamPositions`, its set nil, and
  `:io`/`:overwrite` answers the no-seekable-file message. The Web Image's
  `Files.newInputStream`/`newOutputStream`/`deleteIfExists`/`move` work (on an image-private
  store invisible to `UploadedFiles` and to `probe-file`), while `FileOutputStream`/
  `FileInputStream`/`FileChannel`/`RandomAccessFile` throw `UnsupportedOperationException` —
  so binary `open` ran before this and char `open` did not. `UploadedFiles` keeps a `written`
  byte map shadowing the uploads map, with a tombstone set for a deleted upload (`put` clears
  it); a written file is in `exists`/`load`/`listDirectory`/`fileSize`, binary octets
  round-trip, and a flush or close commits it. Pinned by
  `PlaygroundReplTest#aProgramReadsItsStandardInputAndTheFilesItIncludes`.
- **`truename` resolves symbolic links on all four**: prelude `%real-path`, a realpath(3) walk over
  ONE primitive per backend, `%read-link` (WASM: the injected `path_readlink`; the adapter's over
  `readlink-at`, the serve bridge errno 76). The `bufused` cell must be 4-aligned (wasmtime:
  `Pointer not aligned to 4`). A relative path stays relative (no cwd on wasm). wasmtime refuses an
  ABSOLUTE link target (errno 63), so such a link is not there on both wasm backends (the one
  cross-backend difference). **Every WASM `path_open` passes `symlink_follow`**: with lookupflags 0
  the host refuses a link in the LAST component.
- **`:if-exists :append`** normalizes into the `:append` PSEUDO-DIRECTION (not a CL direction;
  `OpenModes.normalizeKeywordForm`, `isAppendIfExists`). WASM opens it with `O_CREAT` alone (O_TRUNC
  would discard what the append keeps) plus `FDFLAGS_APPEND`. With `:direction :input` it is ignored.

Pinned by `LispEvaluatorTest#evalOpenAppendKeepsTheExistingContent`,
`JvmLispCompilerTest#compileAndRunOpenAppend`, `LispEvaluatorTest#probeFile*` + twins,
`#truenameResolvesEverySymbolicLinkInThePath` (+ JVM / WASM twins), ci-spec
`probe-file-existing-and-missing`, `truename-resolves-symbolic-links` (tree staged by
`CorpusFixtures.stageSymlinkTree`), `open-if-exists-append-keeps-the-existing-content`.

## The `:if-exists` / `:if-does-not-exist` table is ONE lowering over `%probe-file`

**No backend learned a mode for it.** The whole table plus `:direction :probe` is a GUARD around the
literal open, built once in `LispMacroExpander.lowerRuntimeOpenOptions` and reached by `open`'s two
compilers. The interpreter's `open` built-in is the
other reading, natively over `Files.exists`; the two must stay in step, pinned across backends by
ci-spec `open-if-exists-if-does-not-exist-and-probe`.

- The guard reads `(%probe-file path)` ONCE and the base open appears once below it. Both arms folding
  to "just open" emits NO guard (`needsOpenExistenceGuard`). The probe is the primitive
  (`existenceProbe`), not `probe-file`: it asks what the open will see, needs no truename, and --
  built after prelude selection -- needs no splice.
- **`:if-exists` is read only on an OUTPUT open**, so `(open p :if-exists :rename)` is the plain input
  open CL says it is. `:supersede` / `:new-version` / `:rename` / `:rename-and-delete` all collapse onto
  the truncating open (no version numbers; SBCL leaves the same content); `:append` and `:overwrite`
  are pseudo-directions ("`:direction :io` and `:if-exists :overwrite`").
- **`:if-does-not-exist` defaults per CLHS**: `:create` for a superseding output or `:io` open, nil for
  `:probe`, `:error` everywhere else -- INCLUDING an APPENDING or OVERWRITING open, which therefore
  does not create the file (sbcl-checked; smart-buffer's disk spill is unaffected because
  `uiop:with-temporary-file` creates the file first).
- **`:direction :probe` is an open followed by a close**: CL's probe stream is an already-closed file
  stream.
- **`close` on an already-closed stream answers `t`** (CL, SBCL): `with-open-file` closes a stream the
  body may have closed. `--component`: `adapter.wat`'s `$fd_close` returns 0 when the slot's live flag
  (offset 12) is already clear, since the host traps on a second drop of one `descriptor`; regenerate
  `adapter.wasm` with `src/wasm-component/regen.sh` after touching it. On the WASM backends a second
  close of a stream VALUE never reaches the descriptor ("A stream is a VALUE, not a handle"): the
  descriptor may belong to a NEWER stream by then. Pins:
  `LispEvaluatorTest#closingAnAlreadyClosedStreamAnswersTrue`,
  `JvmLispCompilerTest#compileAndRunOpenExistenceOptions`; all four: ci-spec
  `open-if-exists-if-does-not-exist-and-probe` and `stream-operators-clear-input-and-friends`
  (double close after reuse).

## Five stream operators that are prelude Lisp over what exists

`clear-input` (nothing here buffers input; a Gray stream's method runs, [gray-streams.md](gray-streams.md)),
`interactive-stream-p` (over `%terminal-p`), `stream-external-format` (always `:utf-8`),
`file-string-length` (the UTF-8 byte length) and `broadcast-stream-streams`: no primitive, no
per-backend compiler, no wrapper entry. The composite constructors carry `stream-read-byte` /
`stream-write-byte` the same way. Pinned by ci-spec `stream-operators-clear-input-and-friends`.

### `%terminal-p`: is a standard stream a terminal

`(%terminal-p fd)`, one primitive per backend, never signalling: `t` is fd 0 AND fd 1, a `:standard`
value its descriptor (`*error-output*` 2), a synonym its target.

- Interpreter `runtime/RontoTerminal.isTerminal` (FFM `isatty`), fd 0/1 only while the evaluator was
  given `System.in` / `System.out` itself (a test capture is no terminal).
- JVM `RontoTerminal.terminalP`, travelling (`TERMINAL_RUNTIME_CLASS_FILES`).
  `isNativeAccessEnabled()` false answers false WITHOUT the downcall, so the JDK's restricted-method
  warning never reaches standard error. `-Pweb` substitutes `false` (`Target_RontoTerminal`).
- Preview 1: an injected `fd_fdstat_get`, a character device (filetype 2) is a terminal.
  `--component`: the adapter over `wasi:cli/terminal-std{in,out,err}` (the five `terminal-*`
  interfaces appended LAST to `uni.wit`); serve answers errno 58; `--no-wasi` a nil stub.

No test opens a pty; ci-spec pins the piped (nil) answers.

## Output left open at the end is WRITTEN, on all four backends

A file output stream the program never closes keeps what it wrote, however the program ends
(last form, `uiop:quit` / Scheme `exit` / `emergency-exit`, uncaught condition) -- as C's `exit` and
Gauche. **SBCL does not** (an EMPTY file under `--script`, `sb-ext:exit` and an unhandled `error`
alike); ANSI leaves it unspecified, and cross-backend identity decided, since wasm writes through
`fd_write` and cannot lose it.

- Interpreter: `Environment.flushOpenStreams`, called by `RontoLispCli.interpret` in a `finally` round
  the form loop and by `repl` at the session's end. An embedder driving `LispEvaluator` directly calls
  it itself.
- JVM: `_flushStreams()V` (`JvmFlushStreamsBuilder`) before `main`'s `RETURN`, in `%host-exit`
  (`JvmExitCompiler`) and in the uncaught handler (`JvmUncaughtHandler`). **Gated on the unexpanded
  program naming `open` or `with-open-file`**; the latter because a quit in its body skips the close.

Pinned by `UnclosedOutputFileE2eTest` (all four backends; reads the file after the process
ends, since the spec corpora compare stdout only).

## Computed open options (the mode is still picked from a LITERAL)
Options passed down as values (uiop's `call-with-input-file`) lower to
`LispMacroExpander.lowerRuntimeOpenOptions`: path and every computed value bound left to right in one
`let*`, checked, then dispatched onto at most SIX literal `open` leaves. No backend learned a runtime
mode — the dispatch IS the mechanism.

- **A spec whose values are all literal never enters it** (`hasRuntimeOpenOption`)
  (`JvmLispCompilerTest#aLiteralWithOpenFileSpecCompilesToTheSameBytesAsBefore`).
- **The accepted value SET is what the program can hold (`macro/OpenAdmission`); only the time
  of the refusal moves.** Six leaves admit `:input`/`:output` and the octet. A computed `:io` /
  `:overwrite` / `:probe` is admitted where the program spells the keyword anywhere (data
  included) AND has a computed open site (a computed `:direction`/`:if-exists` value or key, or
  `'open`/`#'open`; `:io`/`:overwrite` also on a literal bidirectional open): up to 14 leaves plus
  the probe shape behind `(if (eq d :probe) ...)`. A computed wide integer type is admitted where
  the prelude spliced `%open-element-entry` (`opensComputedWideElementStream`: a wide integer type
  held as a value -- quoted, or built by `(list 'unsigned-byte n)`, which a backquote reads as --
  in the top-level form (PROGN-flattened) of a computed element-type site, or in the arguments of
  a call to a `defun` holding one): the binary arm opens octets and `%file-stream-retype`s the
  stream to the classified entry. A value made only at run time (`intern`, `read`) is refused at
  call time. **Trap**: a program-wide "site and value anywhere" gate fired
  on 13 example programs (uiop's computed `with-open-file` beside alexandria `deftype`s, ironclad
  `(list 'unsigned-byte n)`, `'fixnum` in a `declaim`), +2..10 KB each; measured 2026-12-09.
- **The four names (`%open-element-entry`, `%file-stream-retype`, `%integer-type-range`/`-bound`)
  are `ImplementationNames`, not `CL_INTERNALS`**: only a lowering after name resolution emits
  them. The emitted calls resolve in a program package and through a user macro on
  all four backends (probed).
- **`with-open-file` hands any non-folded option list to `open`** as written, on every path; its
  messages are `open`'s. `open` refuses an
  `:if-exists` (output) / `:if-does-not-exist` value outside its table whether or not the file's
  existence consults it, as the compiled open does
  (`LispEvaluatorTest#withOpenFileUnsupportedOptionThrows`).
- **Measured 2026-12-09** (ANSI `ca06bd9`, `streams`): JVM and wasm 690 -> 709 passing, the
  interpreter 705 -> 709 (`file-position.7`/`.8`, `open.65`, `make-two-way-stream.13` through
  its `with-open-file`); `files` unchanged. The 261 example, size-report and bench programs:
  .class and .wasm byte-identical (427 of 427 built). A program that uses the admission pays
  (2026-12-09, wasm raw / gzip -9): computed `:io` + `:overwrite` +866 / +269 B (18.8 KB
  program); a computed wide type +12.6 / +3.9 KB (37.3 KB program), of which the classifier is
  ~8.6 / 3.2 KB and `%integer-type-range` alone ~4.7 / 1.9 KB.
- **A computed option KEY** (CLHS opens with `(open filespec . options)`; ANSI `with-open-file.6`,
  `.8`) calls the function (`callOfFunctionValue`), whose wrapper reads the options with `getf`
  (`openPlistOptions`). The wrapper is reference-gated and an expansion made during codegen is no
  reference: `OpenAdmission.computedKey` is. Pin: ci-spec
  `open-if-exists-append-keeps-the-existing-content`.
- **The options are a keyword tail, judged by `open`'s row** ([error-handling.md](error-handling.md),
  "Argument-shape errors") behind the evaluated arguments and before the path is looked at.
- **One entry**: `OpenModes.lowerRuntimeOptions` in front of `Jvm/WasmOpenCompiler`. What
  `expandWithOpenFile` and `BuiltinFunctionWrappers.openWrapper` build is an `open` call. The
  interpreter's runtime `open` is the other reading of the same table; **keep the two in step**.

Pinned by `LispEvaluatorTest#withOpenFileComputedOptions*`,
`JvmLispCompilerTest#compileAndRunComputedOpenOptions`, its WASM twin, ci-spec
`computed-stream-options`.

## WASM: a path resolves against the PREOPEN TABLE, not fd 3
`_path_dirfd` (`WasmIoRuntimeBuilder.buildPathDirFdBody`) answers the descriptor a staged path opens
relative to and leaves the path that descriptor sees in `PATH_PTR_ADDR` (248) / `PATH_LEN_ADDR` (212).
Every `path_*` import goes through it.

- Relative -> fd 3, unchanged. An absolute path no preopen covers -> fd 3 and the whole path, so the
  failure is an ordinary errno, never a trap (`.kb/wasi-component.md`).
- **A path with a `..` component CLIMBS** and resolves against the SHORTEST covering preopen: a preopen
  is a cap-std sandbox that refuses a `..` leaving it. A RELATIVE climbing path is first joined onto
  fd 3's name when that name is ABSOLUTE (not under `--dir .`); the host resolves the `..` physically.
  Hence a pointer + length answer, not a skip: a joined path is not a suffix of the staged one. The
  `--native` runner stub names fd 3 after `current_dir()` (`.kb/native-output.md`). Pinned by
  `WasmLispCompilerIntegrationTest#relativePathClimbsAboveANamedCurrentDirectory` + its
  `component` twin, and `rontolisp-native/precomp/tests/stub.rs`
  `relative_paths_climb_above_the_current_directory`.
- Absolute: matched against preopen NAMES (`fd_prestat_get`, whose EBADF ENDS the walk;
  `fd_prestat_dir_name`) as a path-COMPONENT prefix, LONGEST wins (`/tmpfoo` does not match `/tmp`); a
  relative preopen name covers no absolute path; the preopen ITSELF becomes `"."`.
- **Trap: a LITERAL absolute path tests none of this**: `CompileTimePathnameFolder` bundles the file's
  COMPILE-TIME contents into the artifact (`.kb/asdf.md`). Every pin BUILDS the path at run time.
- Adding a preview1 import raises `IMPORT_FUNC_COUNT` and `FUNC_START`, shifting every emitted
  function index (`.kb/directory-listing.md`). In step: `--no-wasi` EBADF stubs, `adapter.wat`,
  `adapter-http-server-p1.wat`.
- **`--component` adapter**: `$ensure_preopens` caches the table (16 slots at `0x50500`) and `dirfd`
  MEANS `3 + preopen index`. A COPY on purpose: `get-directories` lifts through `cabi_realloc` at the
  CORE's `HEAP_PTR`, which the core pops after every resolution. A name over 256 bytes is recorded
  with length 0, not truncated.

Pinned by `WasmLispCompilerIntegrationTest#absoluteRuntimePathResolvesAgainstThePreopenThatCoversIt`
+ its `component` twin, ci-spec `runtime-absolute-path-open-probe-and-load`.

## WASM intern table and heap base are COMPUTED, not fixed
`RT_INTERN_BASE_ADDR` (152) and `HEAP_PTR_ADDR` (84) are seeded by active data segments at
instantiation (never in `_start` — hosts can call exports without running it) from the final
static-data size: `rtInternBase = max(8192, 16-aligned end of the string segment)`,
`heapBase = rtInternBase + 8192`; the Preview 1 page count grows with `heapBase`. A fixed base let a
large program's runtime interning overwrite static strings. Pinned by
`WasmLispCompilerIntegrationTest#runtimeInternTableSurvivesLargeStaticData`.

## String streams
`with-output-to-string` / `with-input-from-string` expand over `%make-string-output-stream`,
`%make-string-input-stream`, `%string-stream-contents` (`PackageRegistry.CL_INTERNALS`), in the
with-open-file shape; same handle space as file streams.

- WASM: the handle is a GC record, not an i31 ([wasm-gc-strings.md](wasm-gc-strings.md), "String
  streams"). **A stream costs linear memory NOTHING and keeps nothing there**: a host's
  `__ronto_alloc_reset` between two calls hands every byte above its mark out again, so a cursor or a
  length kept there is the next call's argument, and where no host resets, a dropped stream would leak
  it. A closed output stream has no buffer: a double close is a no-op, a write after one traps. Pinned
  by `WasmStringStreamArenaE2eTest`.
- **`%string-stream-contents` CLEARS the stream as it answers** (CL's contract). The interpreter
  registers `make-string-output-stream`/`get-output-stream-string` as real `LispFunction`s so `#'` and
  native-image mode work. A stream of another kind is a type-error (`.kb/error-handling.md`, "A
  wrong-type argument names its operator").
- `make-string-input-stream` exists because a library needs the stream to OUTLIVE the form that made
  it (yason's `parse`, under `lack/request`). **Trigger**: if another CL stream constructor is withheld
  for "the internal one covers every consumer", check whether a library needs it as a VALUE.
- **The two macros take their full CL spec, as ONE expansion every backend shares.**
  `:index` stores `(+ start (file-position s))` on a NORMAL exit only -- characters, a parked
  `unread-char` not counted, as SBCL. The query is synthesized inside the expression compilers, so two
  things key on the surface form (`LispMacroExpander.indexesStringInput` /
  `isIndexedWithInputFromString`): both compiled backends' `file-position` gate, and
  `UnreadCharLibrary`, which expands an indexed form ITSELF so the query becomes
  `%unread-file-position`. Pinned by `StringStreamPrograms.INDEX_PUSHBACK_PROGRAM` in the three
  backend suites. The runtime `eval` row `%eval-row-with-input-from-string` takes the same spec and
  closes the stream on every exit; its query goes through `%EVAL-WIFS-INDEX` / `-INDEXED`, spliced
  only where an evaluated form can carry `:index` (or the program reads forms), so a program with
  no `:index` does not inherit `file-position`'s runtime. An `:index` place in evaluated data adds
  its place operators and spells `setf` to the eval references scan (`EvalMacroRows.stores` /
  `EvalReferences.Scan.asks`). Ci-spec `eval-expands-the-built-in-macros` pins it.
  `with-output-to-string`'s string argument gets the output appended at exit, and the
  form answers the BODY's values -- so `isSingleValuedOperator` classifies it by its spec, not by name.
  A malformed spec is a CALL-time stub (`callTimeUnsupportedStub`), so a dead branch compiles.
  Pinned by `LispEvaluatorTest#evalStringStreamMacroOptions`,
  `JvmLispCompilerTest#compileAndRunStringStreamMacroOptions`,
  `WasmLispCompilerIntegrationTest#stringStreamMacroOptionsCompileAndRun` and ci-spec
  `string-stream-macro-index-bounds-and-fill-pointer-string`.
- **The direction predicates answer the REAL direction on all four** (sbcl-checked; an `:overwrite`
  open is output only, a CLOSED file stream neither). **Kept lite**: the `t` designator answers both
  (`(input-stream-p *standard-output*)` is t where sbcl says nil), and a closed STRING stream keeps its
  kind's direction on the compile paths. A `:FILE` answers from `LispLayout.STREAM_ABILITY_CELL` -- a
  cell, not a side table, because the stream check needs it on every write of every file program.
  **The gate, decided on size**: only a program that NAMES a predicate (`Ctx.asksStreamDirection`,
  which `WasmAsyncEmit.freshCtx` must carry or a TOP-LEVEL predicate falls back to `streamp`; ci-spec
  `error-output-identity-and-top-level-stream-direction`). Ungated, the dead `#'input-stream-p` wrapper
  every WASM module compiles and drops interned the kind keywords and shifted every later string;
  gating the WRAPPERS (`REFERENCE_GATED_FUNCTIONS`) shifted them too; a classifier defun was measured
  and declined. The composite constructors check their components' direction (`type-error`).
- **`file-position` of a STRING stream is real on all four**, in characters. Input: from the stream's
  own start (a bounded stream starts at 0, as sbcl); an index past the end answers nil and leaves the
  cursor (sbcl moves past it). Output: characters written since the contents were last taken; a set
  succeeds only where the stream already is. A parked `unread-char` counts as unread (one character
  here, its UTF-8 length on a file stream). **Trap**: only ONE wrapper over the pushback may exist;
  two stacked subtract twice. The JVM uses `runtime.RontoStringInputStream` for EVERY string input
  stream (so `listen` answers uniformly), and it TRAVELS. **`:end` on the compile paths is `(or (file-length s) -1)`**
  (`rewriteFilePositionArg`) and every string arm reads -1 as its end (nil would be a QUERY on the
  JVM), so a literal `(file-position s -1)` seeks a string stream's end there where the interpreter
  signals. **Limits**: `--no-wasi` answers for a string stream and nil for a file stream; a CLOSED
  string input stream still answers on both WASM backends, nil elsewhere.
- **Write-through: measured, not built.** A fill-pointer string that sees the output as it is written
  needs a stream kind of its own on every backend. No ANSI test (`WITH-OUTPUT-TO-STRING.3 .5 .6 .10`
  read the string after the form) and no corpus program (cl-who reads it after) depends on it. Also
  why `file-position` of that stream starts at 0, where sbcl starts at the fill pointer.
  **Trigger**: a caller that reads the string mid-body.
- Pinned by `LispEvaluatorTest#directionPredicatesAnswerTheStreamsRealDirection` /
  `#filePositionOfAStringStreamQueriesAndSeeks` /
  `#compositeStreamConstructorsRefuseAComponentOfTheWrongDirection`, their JVM twins,
  `WasmLispCompilerIntegrationTest#directionPredicatesAnswerTheStreamsRealDirectionOnPreview1` /
  `#componentDirectionPredicatesAnswerTheStreamsRealDirection` /
  `#filePositionOfAStringStreamQueriesAndSeeksOnPreview1` /
  `#componentFilePositionOfAStringStreamQueriesAndSeeks` (one text, `testsupport/StringStreamPrograms`),
  `JvmRuntimeClassFilesTest`, ci-spec `string-stream-direction-and-file-position`.
- Runtime `_eval` interpreters and `--no-gc` do not know string streams.
- **`listen` answers whether a character remains on a string input stream, on all four backends**
  -- not `BufferedReader.ready()`, which is true until close. An unread character counts. An echo
  stream echoes only what is READ: its `stream-peek-char` does not write (the default
  read-plus-unread would move the output position).
- Pinned by `LispEvaluatorTest#listenAtTheEndOfAStringStreamAnswersNil` /
  `#echoStreamPeekDoesNotEcho`,
  `JvmLispCompilerTest#listenAtTheEndOfAStringStreamAnswersNil` /
  `#echoStreamPeekDoesNotEcho`,
  `WasmLispCompilerIntegrationTest#listenAtTheEndOfAStringStreamAnswersNil` /
  `#echoStreamPeekDoesNotEcho`, ci-spec
  `listen-at-the-end-of-a-string-stream-and-echo-peek`.

## Binary streams and binary standard I/O
`open`'s element type `'(unsigned-byte 8)` (and every one-unsigned-octet spelling: `'unsigned-byte`,
`'bit`, `'(unsigned-byte 3)`) is this section; a wider or signed type the next section's. WASM: a WASI
fd is element-type-agnostic, so `WasmOpenCompiler` masks the mode with `& OUTPUT_BIT` (raw 2/3 would
mis-select write oflags/rights); hence `read-byte` on a text-opened stream "works" there while
interpreter/JVM signal — out of contract.

- **Binary stdin/stdout is the standard-stream DESIGNATOR**: `t` is the process standard stream, an
  explicit `nil` resolves through `*standard-input*`/`*standard-output*` (`compiler.StreamDesignators`),
  handle 2 is stderr. **Runtime dispatch is "is it a handle", never "is it nil"**, because `t` is a
  value: WASM tests `ref.test (ref i31)` (a `ref.cast` on the `t` struct would trap), the JVM
  `instanceof Long`.
- **The JVM reads `System.in` directly, not the `_stdinReader` the character reads share**: a shared
  `BufferedReader` would swallow bytes the next `read-byte` owes the caller.
- **The JVM needs an explicit flush; the other three do not.** A single-byte `write(int)` only
  flushes on `'\n'`, so `JvmLispCompiler` emits `System.out.flush()` before `main`'s `RETURN`, gated
  on the source naming `write-byte`/`write-sequence`; **any new path to `_writeByte`'s
  standard-output branch must join that gate** or its output truncates silently.
- **A raw octet moves no column** (SBCL 2.2.9,
  [standard-output-redirect.md](standard-output-redirect.md), "A stream's line start"), so `(write-byte 10 t)` +
  `fresh-line` past column 0 writes a second newline (ci-spec `binary-standard-output`).
- `--component`: in an ASYNC component `%stdin-read-byte-or-raw-f` is a raw passthrough, so octets come
  from the adapter's stdin, not the chunk buffer. Limit: an async program reading stdin BOTH as bytes
  and as lines/characters holds two host stdin streams. **Trigger**: if a pending BYTE read must
  suspend, route that nil designator to `%stdin-read-byte-f`.
- `read-sequence`/`write-sequence` are shared macro expansions into a `while` loop, so no per-backend
  codegen exists for the loop. The keyword tail is read the way a lambda list reads one (CLHS 3.4.1.4,
  `parseSequenceArgs` over `BuiltinKeywords.problem`), and a bad tail is a `program-error` the CALL
  signals -- never an expansion-time refusal, which loses the whole enclosing form. A packed buffer is
  first offered to `%read-sequence-packed`/`%write-sequence-packed` (`.kb/binary-sequence-io.md`), a
  character buffer to `%read-sequence-chars` (`.kb/character-sequence-io.md`). A LIST buffer works.
  **The stream picks the element** -- see that section.
- **A provably byte-only buffer skips the dispatch** (`compiler/SequenceIoNarrowing`). **When a
  string stream can reach the site** (`%character-stream-p` spliced) an element-type-`t` buffer may
  receive characters, so only a NUMERIC-typed buffer narrows (ci-spec
  `read-sequence-into-a-character-buffer`). Runs backend-locally after the gate scans, never in
  `CompileFrontend`: the gates that emit the packed runtime key on the unexpanded spelling. **It sees
  only the top-level forms, never a defun**, so `characterStreams` and `wide` come from the backend's
  function table; reading `wide` off the forms made it always false and a narrowed octet buffer read
  raw octets from an `(unsigned-byte 16)` stream
  (`JvmLispCompilerTest#compileAndRunANarrowedSiteKeepsTheWideGuard`, its WASM twin).
- The `_eval` interpreters know none of this, nor `require`/`provide` (a file read by the runtime
  `load` of compiled output must not contain them — `.kb/load-inliner.md`). The `CiSpecE2eTest`
  driver passes `--dir . --dir /tmp` to both wasmtime invocations.

## The stream picks the element

CLHS: `read-sequence` / `write-sequence` move elements of the STREAM's element type. On all four
backends (sbcl-checked):

- a STRING buffer moves characters on any stream;
- any other buffer -- a general vector, a fill-pointer vector, a LIST -- moves characters on a
  STRING stream (`%character-stream-p`: kind `:STRING-INPUT` / `:STRING-OUTPUT`), bytes on every other;
  but `write-sequence` writes an element that IS a character as one on any stream (2027-01-01: cl-csv
  writes its rows as lists of characters to `*standard-output*` and to files). The element says it, so
  no stream is asked. The test's 8 bytes a site are won back in the same expansion.

- **One prelude defun, not an inline test** (no per-site copy). `%character-stream-p` is selected
  (`LibraryDefunPruner.SYNTHESIZED_ENTRIES`) when the program names the operators (or their `-raw`
  aliases) AND can build a stream value (`mayCreateStreamValues`); otherwise every stream is a
  bivalent standard stream, the buffer alone decides, and the expansion is unchanged. The interpreter
  (`evalSequenceWithGrayDispatch`) and gray.lisp's `%gray-read-sequence-dispatch` /
  `%gray-write-sequence-dispatch` hand the built-in the stream VALUE, not the unwrapped handle
  (`JvmLispCompilerTest#compileAndRunAStringStreamPicksTheElementThroughTheGrayDispatchers`).
- **A standard stream keeps the buffer rule**: it is bivalent (sbcl answers characters for a general
  vector from `*standard-input*` and bytes for an octet vector).
- **A FILE stream keeps the buffer rule -- measured, not chosen.** Telling a character file from a
  binary one needs the element-type registry (next section) or a distinct kind keyword; both cost
  corpus-wide bytes for no ANSI test (every failing test reads a string stream). The ability cell does
  know, but a sequence operator's stream check does not see the buffer. **Trigger**: an ANSI test, or
  any corpus program, READING a general vector or a list from a character FILE stream.
- The first-class `#'read-sequence` / `#'write-sequence` / `#'write-string` wrappers
  (`BuiltinFunctionWrappers.boundedSequenceIo`) expand ONE call with `:end (getf kw :end)`.
- **A rank-2+ general array** (2026-12-24) is refused by `write-sequence` as `WRITE-SEQUENCE: The
  value ... is not of type SEQUENCE` -- `%check-sequence` in its array arm after
  `%write-sequence-packed` declines (a packed rank-2 buffer is still the bulk arm's), and in
  `%gray-write-sequence-dispatch`. `length`, `subseq`, `copy-seq` and `loop ... across` refuse it the
  same way (`.kb/error-handling.md`, "A wrong-type argument names its operator").
- **The argument check**: every expansion first calls `%check-sequence-bounds`, on all four backends
  -- a dotted-list buffer, a bad bound, or a range outside the buffer is a `type-error`, as in SBCL. A
  `write-sequence` that gives no bound calls `length` of `%check-sequence` instead, where its loop needs the
  length: a program of such calls alone carries no `%check-sequence-bounds` (2027-01-01, the size report's zlib
  45,415 -> 45,190, 77,530 -> 77,043 without `--optimize=size`).
  One defun for the per-site reason above; the Gray dispatchers (and the interpreter's
  `evalSequenceWithGrayDispatch`, which bypasses the expansion) call it too. `constructsInstance`
  counts the operators and wasm's layout scan keeps the `type-error` tag on their presence (the
  `FILE_ERROR_SITES` situation). The cost is FIXED per program (the `type-error` machinery); no
  narrower gate keeps the guarantee. Two traps: the expansion calls it only when it is in the function
  table (a direct backend compile without the front end never splices it;
  `binaryStandardStreamDesignators`); a quantized-matrix buffer is answered a nil length, since its
  transfers count block bytes no Lisp-level reader measures.

Pinned by `LispEvaluatorTest#readAndWriteSequenceMoveTheElementTheStreamCarries`,
`#readAndWriteSequenceReadTheirKeywordTailTheWayALambdaListDoes`, their JVM twins,
`WasmLispCompilerIntegrationTest#readAndWriteSequenceMoveTheElementTheStreamCarriesOnPreview1` /
`#componentReadAndWriteSequenceMoveTheElementTheStreamCarries`, `SequenceIoNarrowingTest`, ci-spec
`read-and-write-sequence-move-the-element-a-string-stream-carries`. The argument check by
`LispEvaluatorTest#readAndWriteSequenceSignalTypeErrorForABadSequenceOrBound` /
`#readSequenceOnAGrayStreamValidatesItsBoundsToo`, their JVM twins, the Preview 1 and component
twins of the first, `SequenceBoundsFixture`, and ci-spec
`read-and-write-sequence-signal-type-error-for-a-bad-sequence-or-bound`.

## `write-line` takes `:start` / `:end`

**Invariant: `(write-line string [stream] :start s :end e)` writes the bounded substring plus the
newline and returns the whole string, in call position and first class, on all four backends.** The
keyword tail follows the sequence-I/O rule (`BuiltinKeywords.problem`, shared with the
interpreter's first-class validator so the two cannot disagree).

- `LispMacroExpander.lowerWriteLineBounds` rewrites a keyword call into `write-string` with the
  original tail plus `terpri` -- the Gray protocol's own write-line shape. The keyword-free shape
  keeps its dedicated path (the WASM literal-print fold, the socket writes), byte-identical. First
  class: `BuiltinFunctionWrappers.writeLineWrapper`.
- A Gray instance honors the bounds after ONE check (`.kb/gray-streams.md`, "Bounds on `write-line` /
  `write-string`").
- A bounded `write-line` to a socket stops at `terpri`, which has no socket arm on any backend.
- ANSI `WRITE-LINE.4-.10` print the right bytes but fail on a `#.` expectation form the runner
  compares unevaluated (harness gap).
- Pinned by `LispEvaluatorTest#evalWriteLineTakesStartAndEnd`,
  `JvmLispCompilerTest#compileAndRunGrayWriteLineHonorsItsBounds`,
  `WasmLispCompilerIntegrationTest#grayWriteLineHonorsItsBounds`, ci-spec
  `write-line-start-end-keywords`, `write-line-takes-start-and-end`.

## Element types wider and narrower than one octet

An integer `:element-type` opens a binary stream whose ELEMENT is a fixed number of little-endian
octets, two's complement when the type admits negatives; `stream-element-type` answers the widened
type; `file-length` / `file-position` count elements. One classification, `macro/StreamElementType`
(over `macro/IntegerTypeRange`), read by all four backends.

**sbcl's layout (checked): no packing, no bias.** A type needing b bits takes 1 / 2 / 4 / 8 octets for
b <= 8 / 16 / 32 / 64 and `ceil(b/8)` beyond (`(unsigned-byte 100)` -> 13 octets, answered as
`(unsigned-byte 104)`); `(unsigned-byte 1)` and `(integer 100 200)` write the raw value in one octet;
`bit`, `unsigned-byte` and `(mod n)` are `(unsigned-byte 8)`, `signed-byte` is `(signed-byte 8)`, an
`(or ...)` takes its hull. So every descriptor keeps moving octets and the element is composed above
it. sbcl signals on `stream-element-type` of a CLOSED stream; ours answers `character` on all four,
because close forgets the entry.

- **Compile paths: a REGISTRY in prelude Lisp (`%file-stream-*`, `%wide-*`), not a runtime mode**;
  the interpreter keeps `Environment.streamElementTypes`. The packed arm of every sequence expansion is
  guarded by `%wide-width` (`guardPackedSequenceForWideStreams`), since the packed primitive moves raw
  octets. The helpers reach the primitives through internal names the lowering does not rewrite again
  (`%read-octet`, `%write-octet`, `%file-octet-length`, `%file-octet-position`); **every name-keyed
  runtime gate still sees the public name** (the JVM `FileMeta` / stdout-flush gates, the WASM
  `file-position` import).
- **Keyed by the handle, forgotten at close -- both measured, not chosen.** Checking the stream VALUE
  fails: gray.lisp's dispatchers resolve `%stream-target` FIRST and pass the raw handle. A stale entry
  on a reused descriptor is prevented at close. Closing a SYNONYM forgets nothing; a raw handle, which
  the Gray close dispatcher can pass, forgets.
- **Two SURFACE selection facts**: the wide half on `LispMacroExpander.opensWideElementStream` (a
  literal wide `:element-type`); the registry also on "names `stream-element-type` AND `open` /
  `with-open-file`" (so an octet stream answers `(unsigned-byte 8)`). A wide leaf compiled without the
  registry signals at call time (`wideElementTypeUnavailableStub`) rather than open octets.
- **A computed wide type is classified at run time by `%open-element-entry`**, the prelude twin of
  `StreamElementType.of` over `IntegerTypeRange.covering` (`%integer-type-range`); keep the two in
  step. Gated per "Computed open options", so every uiop wrapper and `#'open` stay off the helpers
  unless the program holds a wide type as a value.
- **An octet spelling emits exactly `'(unsigned-byte 8)`** (`elementTypeLiteral`)
  (`JvmLispCompilerTest#theOctetElementTypeSpellingsCompileToTheSameBytesAsUnsignedByte8`).
- ANSI `STREAM-ELEMENT-TYPE.2-.4` rely on the integer-interval `subtypep` rule in
  [declarations-type-checks.md](declarations-type-checks.md).

Pinned by `LispEvaluatorTest#wideAndNarrowElementTypesRoundTripTheWaySbclStoresThem`,
`#aClosedFileStreamForgetsItsElementTypeButClosingASynonymDoesNot`,
`JvmLispCompilerTest#compileAndRunWideAndNarrowElementTypes` /
`#compileAndRunStreamElementTypeOfAnOctetFileStream` / `#compileAndRunWideElementTypesThroughTheGrayDispatchers`,
`WasmLispCompilerIntegrationTest#wideAndNarrowElementTypesOnPreview1` /
`#componentWideAndNarrowElementTypes` / `#streamElementTypeOfAnOctetFileStreamOnPreview1`,
`StreamElementTypeTest`, ci-spec `wide-and-narrow-stream-element-types`.

## Component stdin (stdin.lisp over wit-imported `wasi:cli/stdin@0.3.0`)
On `--component`, an ASYNC program that reads stdin (not serve) gets `stdin.lisp` +
`stdin-dispatch.lisp` spliced by `eval/StdinLibrary`. The interface is bound FROM the fixed import
block (`WasmComponentBuilder.BLOCK_INTERFACES`; `validateFixedMembers`), so the WIT world is
unchanged and no new `-S` flag exists. It is the preview1 adapter's stdin cache in Lisp: ONE
`read-via-stream` stream, a chunk buffer, and async-defuns so a pending stdin read SUSPENDS the task
(`WasmSocketsRewrite`). EOF: `read-line` -> nil; `read-char` signals the CLASS `end-of-file`
(`LispMacroExpander.endOfFileSignal`), not a look-alike message.

**The eof-argument reads drain the same buffer**: reading fd 0 there would skip what the chunk
buffer already holds.
Pinned on the interpreter, JVM, Preview 1 and the component by `ReadLineValuesFixture.ASYNC_STDIN_EOF_*`
(SBCL 2.2.9's answers). `read-byte` stays raw. `peek-char` looks at the same buffer
([tcp-sockets.md](tcp-sockets.md), "peek-char on a socket").

**A NON-async stdin program is deliberately NOT migrated**: it keeps the adapter's `fd_read` branch,
byte-identical (`componentNonAsyncStdinKeepsTheAdapterPathAndItsFlags`). Under serve (no stdin in the
wasi:http world) `stdin-stub.lisp` supplies raw passthroughs. Limits: reads buffer one host chunk; a
migrated program that ALSO consumes stdin through forms the rewrite leaves native holds TWO host stdin
streams.

## The stream table is CONCURRENT on the interpreter and the JVM
`http-handler`/`serve` run one virtual thread per request (`.kb/mutexes.md`) over a process-wide
table, so the allocator is atomic: "reserve `count`, then store" hands two requests the SAME handle
(against PostgreSQL: random connection loss inside the trust-auth handshake).

- Interpreter (`Environment.createGlobal`): a `ConcurrentHashMap` plus an `AtomicLong`. Never put a
  `null` value in it — `close` REMOVES.
- JVM: every producer appends through the ONE allocator `_addStream(Object) -> Long`
  (`ACC_SYNCHRONIZED`), so **a new stream-producing built-in MUST call it**. `_closeStream` is
  synchronized with it, `_streams` is `ACC_VOLATILE`. Producers build the stream BEFORE calling it, so
  a connect or file open stays outside the lock.
- WASM: single-threaded by construction.

Wider rule `.kb/concurrent-served-requests.md`. Pinned by
`HttpHandlerTest#concurrentRequestsGetTheirOwnSocketHandle` and its `HttpHandlerJvmTest` twin
(fixture `StreamHandleConcurrencySupport`: 24 simultaneous requests x 3 rounds).

## `file-length`, `file-write-date`, and the three write-side operators
**`file-length` is REAL on ALL FOUR backends, and `nil` only where a stream genuinely has no length**
(a standard stream, a socket, a closed handle; SBCL signals there). **A stream that is no file's is a
`type-error`**, SBCL's `(OR FILE-STREAM SYNONYM-STREAM BROADCAST-STREAM)`: a string, terminal,
concatenated, two-way or echo stream; a synonym is what it names, a broadcast its last component.
`StreamOperandChecks` puts the prelude's `%check-file-stream` where the other operators get
`%check-stream`, except on the variable of a `with-open-file` whose body only hands it to stream
operators (`certainFile`): the common spelling pays nothing (P1 raw 14,750 -> 14,668). The check has two
forms: a program that makes no string, synonym or broadcast stream links the bare `%STREAM` test
(+199 B in a lone `file-length` of a parameter), any other the one that reads the kind (+539 B).
Interpreter and JVM keep a path side table (a `Reader`/`Writer` does not remember its path) filled by
`open` only, and flush an output stream first so the answer counts what was WRITTEN. WASM stats the
descriptor (`fd_filestat_get`, `WasmFileLengthCompiler`), nil for the same set: a string or standard
handle, an errno, a non-regular file.

**Trap: a `filestat` staged at `HEAP_PTR` must be rounded UP to 8 first** — it has u64 fields, so
wasmtime REFUSES an unaligned buffer (`Pointer not aligned to 8`). Advance over it for the call and pop
after (the `_open` discipline, load-bearing under `--component` because the adapter allocates through
`cabi_realloc` at that cell). `adapter.wat` re-encodes the preview1 `filestat` from a SYNC-lowered
`descriptor.stat` (result at `0x51600`; dev/ino zero-filled, but `path_filestat_get`'s keyed form
fills them from `metadata-hash-at`, [java-frontend.md](java-frontend.md), "Hard links and a file's
key"; `$p1_timestamp`).

**`file-write-date` is REAL on all four backends.** It names a PATH, so WASM stats it through an
INJECTED `path_filestat_get` (`.kb/wasm-import.md`), gated on the program naming it (or `%file-stat`),
and answers `mtim / 1e9 + 2208988800` truncated toward zero (a SIGNED division: the adapter's
`$p1_timestamp` of a time before 1970 is negative ns), nil on an errno or an `mtim` of 0 (the JVM's
`lastModified() == 0`). A file dated 1960-06-01T00:00:00.5Z answers 1906502401 on the interpreter, the
JVM and `--component`; **Preview 1 answers nil** (wasmtime 51.0.0 reports `mtim` 0 for any time
before 1970, measured with `%file-stat` too, so no Lisp-side read can tell it from 1970-01-01).
`Files.setLastModifiedTime` reads a pre-1970 time as the epoch on Linux (JDK 25): a test stages such a
file with `touch -d` (`CorpusFixtures.writePre1970File`). The serve bridge answers errno 44, so a served program's date is nil.

**`%file-stat` / `%file-set-times`** (`stat` / `lstat` with no file opened; the Java subset's files
are their one caller, [java-frontend.md](java-frontend.md)) are real on all four; creation time and
permission bits are nil on both WASI backends; the device and the inode are the host's
(wasmtime's on WASI, which are no inode). The interpreter's `BasicFileAttributeView` opens the
file, so a file the program may not read takes its modification time through `File.setLastModified`.
WASM reads a timestamp signed and writes a time below zero as 0 (Preview 1's is unsigned). wasmtime
51.0.0: both calls serve a mode-000 file and directory, a link to an absolute path is errno 63, a
pre-1970 time reads 0 on Preview 1.

The JVM side is GATED per operator (`JvmIoRuntimeBuilder.FileMeta`); `#'file-length` /
`#'file-write-date` are in `REFERENCE_GATED_FUNCTIONS` because their wrapper bodies call those
helpers and the gate scans the SOURCE program. The WASM side is not gated — `--optimize` drops the
body and the import when unused.

**Three write-side operators share one shape: prelude Lisp over one primitive that answers nil rather
than signalling**, so "a failure is a `file-error`" lives once in the Lisp above it. The further values
of `ensure-directories-exist` and `rename-file` come with a wide form a compiled program links only
where it can read them (`.kb/multiple-values.md`, "Further values that cost bytes").

- `ensure-directories-exist` over `%make-directories` (WASM `_make_directories`,
  `WasmMakeDirectoriesCompiler`). Preview 1 creates ONE level per call, so the body walks the prefixes.
  A nonzero final WASM errno is VERIFIED by opening the path as a directory, which turns "already
  there" into T whatever errno the host used; the JVM re-checks `File.isDirectory()` after `mkdirs()`
  (whose false means both "already there" and "refused").
- `delete-file` over `%delete-file` (`WasmDeleteFileCompiler`). **An EMPTY directory is removed on all
  four**, as `Files.deleteIfExists` / `File.delete` do: when unlink refuses, WASM calls the injected
  `path_remove_directory` with the path minus ONE trailing slash -- wasmtime refuses `rmdir("dir/")`.
  `uiop:delete-empty-directory` / `delete-directory-tree` and Clojure's `.delete` ride it.
- `rename-file` over `%rename-file` (`WasmRenameFileCompiler`, `TYPE_PATH_RENAME`); the new name is
  MERGED with the old one, so a bare file name keeps the directory.
- `adapter-http-server-p1.wat` answers all three errno 76 (the serve world has no filesystem), so the
  Lisp callers signal identically there.

**`uiop:read-file-string` must NOT size its buffer from `file-length`**: prelude Lisp over
`with-open-file` + a CHUNKED `read-sequence` loop, both properties load-bearing. **The loop stops on
the first SHORT read, so EOF is read at most ONCE** — a SECOND read past EOF traps on the
`--component` backend alone, because `adapter.wat`'s `$fd_read` calls `stream.read` after the
writable end dropped (`cannot read after being notified that the writable end dropped`). Any slurp
loop hits it. **Trigger**: the adapter answering 0 bytes/EOF idempotently.

Pinned by `LispEvaluatorTest#evalFileWriteDateAndFileLength`/`#fileLengthOverEveryStreamKind`,
`#renameFileMovesTheFileAndSignalsWhenItIsNotThere`, their JVM twins,
`WasmLispCompilerIntegrationTest#fileWriteDateAndFilesystemWritesRunForReal`/
`#fileLengthAnswersTheSizeOfARealFile`/`#componentFileLength`/
`#uiopFilesystemProbeReadsAndMutations`, ci-spec
`file-length-of-a-file-of-a-known-size`,
`filesystem-write-create-rename-delete-and-probe` and
`file-write-date-and-deleting-an-empty-directory`.

## `file-position` is REAL on ALL FOUR backends for every FILE stream

Binary, character and bidirectional alike, query and set. A binary stream counts in elements, a
character stream in BYTES -- sbcl's answer: a character advances it by its UTF-8 length, a line
`read-line` returned ends after its terminator (both bytes of a CRLF, although the line drops the CR),
a character `peek-char` looked at or `unread-char` pushed back is not consumed yet, and an
`:if-exists :append` stream starts at the end of the file. A socket, a standard stream and a closed
handle answer `nil`; a STRING stream its character position ("String streams"). The served-request
body keeps its own REAL `file-position` (`HttpRequestBodyStream`).

- **Interpreter / JVM**: a binary stream keeps a per-handle position side table (a `read-byte` at the
  end advances nothing; ci-spec `file-position-round-trips-on-a-binary-file-stream`). A character
  file is `runtime/RontoCharFileReader` / `RontoCharFileWriter` -- always on the interpreter; on the
  JVM they TRAVEL, gated on `FileMeta.characterPosition` (names `file-position` AND
  `LispMacroExpander.mayOpenCharacterFileStream`), so a program whose every `open` is literally binary
  keeps its single class file. A parked `unread-char` is subtracted (query) or dropped (set).
- **The two classes carry the whole mechanism**: each extends `BufferedReader` / `BufferedWriter`, so
  every existing dispatch takes them with no arm, but each decodes / encodes UTF-8 over its OWN byte
  buffer, so the position is the channel's less (reader) or plus (writer) what is buffered. A
  `BufferedReader` over an `InputStreamReader` cannot answer this: the decoder reads ahead, neither
  layer says how many bytes the characters took, and `readLine` hides `\n` vs `\r\n`. The reader
  consumes a CRLF WHOLE, decodes a malformed sequence to U+FFFD over its valid prefix, and drops its
  mark past the limit `mark(n)` asked for (else a `peek-char` pins every later byte); the writer
  encodes an unpaired surrogate as `?` -- `FileReader` / `FileWriter`'s replacements.
- **Cost floor (measured, accepted)**: the JVM gate scans post-splice, so a library-internal
  reference ships the two classes -- load-bearing, since the library takes its stream from ITS caller.
  No cheaper sound gate exists (no per-site stream dataflow; one class cannot extend both
  superclasses); splitting reader/writer by open direction would save one class at most.
- **Both WASM backends: the descriptor offset IS the position**, through ONE injected import each,
  gated on the program naming `file-position` ([[wasm-import]], "This, not a new index-pinned preview1
  slot"). Nothing buffers ahead of it: `_read_line` / `_read_char` read ONE BYTE per `fd_read` of a
  file (only fd 0, which has no position, is buffered: `.kb/character-sequence-io.md`), writes
  go straight through, and `read-sequence`'s bulk character path asks for at most one byte per
  character still wanted (`WasmCharIoRuntimeBuilder`). Two corrections: the query subtracts the bytes
  the fd's byte pushback holds (the set drops them); an APPENDING open moves the descriptor to the end
  at the `open` call site (`WasmOpenCompiler`), because an append descriptor sits at 0 until its first
  write.
- **Preview 1**: one `fd_seek` serves both directions. **The read-mode `path_open` asks for `FD_READ`
  alone and `fd_seek` still works** -- wasmtime's preview1 does not enforce rights; a host that did
  would answer `ENOTCAPABLE` (read as `nil`), and the fix would be the read rights
  `FD_READ|FD_SEEK|FD_TELL` = 38.
- **`--component`** has NO cursor (WASI 0.3 reads are offset-based), so the adapter tracks a per-fd
  byte offset and exports `file_position_get` / `file_position_set`, EBADF below 100 or for a dead
  slot; serve sees the same. Its `path_open` still resets an unread per-fd slot at `0x51a00`, left
  alone because touching `adapter.wat` means regenerating the adapter blobs.
- **`--no-wasi`**: the operator compiles to `nil`.
- `uiop/os:parse-windows-shortcut` / `parse-file-location-info` navigate the `.lnk` with
  `file-position` on every backend, WASI included. Pinned against a fixture built at run time with
  `write-byte` by `WasmLispCompilerIntegrationTest#uiopOsHostIdentityAndGetenvOverrideCompileAndRun`,
  and against the shipped `src/test/resources/lnk/sample.lnk` by
  `LispEvaluatorTest#evalUiopOsWorkingDirectoryAndTheWindowsShortcutFamily`,
  `JvmLispCompilerTest#compileAndRunUiopOsHostIdentityAndGetenvOverride` and ci-spec
  `uiop-os-host-identity`.

Pinned by `LispEvaluatorTest#binaryFileStreamPositionQueriesAndSeeks` /
`#characterFileStreamPositionIsTheByteOffset`,
`JvmLispCompilerTest#compileAndRunBinaryFileStreamPositionQueriesAndSeeks` /
`#compileAndRunCharacterFileStreamPositionIsTheByteOffset`,
`WasmLispCompilerIntegrationTest#filePositionQueriesAndSeeksOnPreview1` /
`#componentFilePositionQueriesAndSeeks` (one `FILE_POSITION_PROGRAM`) /
`#characterFileStreamPositionIsTheByteOffsetOnPreview1` /
`#componentCharacterFileStreamPositionIsTheByteOffset` (the character program is ONE
`CharacterFilePositionFixture`, sbcl's answers), `compileAndRunLiteStreamBuiltins`, the
Gray rewrite case, `JvmRuntimeClassFilesTest`, and ci-spec
`file-position-round-trips-on-a-binary-file-stream` /
`file-position-of-a-character-file-stream-is-its-byte-offset`. **Test trap**: a
compiled test of a program that uses `unread-char` must go through the front end
(`CompileFrontendAccess.withSystemPath`) -- the pushback is a library splice, and the
bare compiler refuses `unread-char` as "not supported as a function value".

## `:direction :io` and `:if-exists :overwrite`: ONE stream kind that owns its cursor

The two modes the existence guard cannot express, because each opens the file DIFFERENTLY: `:io` reads
and writes one file through one cursor, `:overwrite` writes from 0 without truncating. Both are the
same stream (an `:overwrite` open is an `:io` one whose read half goes unused), and `file-position` on
it is real whatever its element type. sbcl: a fresh `:io` open answers position 0, `CHARACTER`, both
direction predicates `t`; `write-sequence "wxyz"` over `abcdefghij` under `:overwrite` leaves
`wxyzefghij`.

- **Interpreter and JVM run ONE class**, `runtime/RontoIoFileStream` (a `RandomAccessFile`, UTF-8 by
  hand so the byte cursor is never ahead of what was consumed; it TRAVELS). It extends `Writer`, so
  every OUTPUT dispatch takes it with no arm; reads, bytes and position are explicit arms. End of file
  is `ready()`, never a null line: the class cannot spell `@Nullable`.
- **Preview 1** opens ONE descriptor (`WasmOpenCompiler.wasmMode` 3 overwrite: neither `O_CREAT` nor
  `O_TRUNC`; 4-6 the `:io` three, adding `FD_READ` to the write rights).
- **`--component`** has no cursor, so the adapter writes through `descriptor.write-via-stream` AT its
  tracked per-fd offset (`adapter.wasm` and `import-block.bin` regenerated by `regen.sh`); only an
  APPEND fd keeps `append-via-stream`. After every write the cached readable stream is dropped and the
  EOF latch cleared, or the read after a seek replays stale bytes. `$path_open` derives
  descriptor-flags from the requested RIGHTS, not oflags, since `:overwrite` writes with oflags 0.
- **`file-position`'s `:start` / `:end` are ONE shared call-site rewrite on the compile paths**
  (`LispMacroExpander.rewriteFilePositionArg`). A COMPUTED position is resolved at run time, because
  the Gray dispatcher and `#'file-position` pass the designator down as a value (a literal-only rewrite
  threw `ClassCastException` in `JvmDeadMethodEliminationCorpusTest`). `:end` introduces a
  `file-length` call the source never names, so `FileMeta.fileLength` also keys on
  `filePositionMayNeedLength`.
- **`:io :append` only STARTS the cursor at the end** on the interpreter/JVM (one cursor serves the
  reads too), where CL's `:append` sends every write to the end; the WASM backends append for real.
  No test writes after seeking an appending `:io` stream.

**Gate.** The JVM arm, the travelling class and the WASM `_open` body key on
`OpenAdmission.bidirectional` ("Computed open options"): a literal bidirectional open, or the
keyword spelled beside a computed open site.

Pinned by `LispEvaluatorTest#openDirectionIoReadsBackWhatItJustWroteThroughOneCursor` /
`#openDirectionIoTruncatesByDefaultAndCarriesTheByteHalf`,
`JvmLispCompilerTest#compileAndRunOpenDirectionIoAndOverwrite`,
`WasmLispCompilerIntegrationTest#openDirectionIoAndOverwriteOnPreview1` /
`#componentOpenDirectionIoAndOverwrite`, `JvmRuntimeClassFilesTest`, ci-spec
`open-direction-io-and-if-exists-overwrite`; byte identity of the rest by
`JvmLispCompilerTest#aLiteralWithOpenFileSpecCompilesToTheSameBytesAsBefore`.

## A stream is a VALUE, not a handle
**Every OPEN stream is an instance of the fixed `LispLayout.STREAM` layout** — tag `%STREAM`,
declared slots `HANDLE` and `KIND` — so `streamp` answers off the value, and `file-stream` /
`string-stream` are exact everywhere. A LAYOUT ONLY in `ClosRegistry` (the `%PATHNAME` precedent):
`%obj-new`/`%obj-is` resolve the tag on all four backends while the type joins no `typep` tag table,
and no `structure-object`/`standard-object` enumeration.

- **The HANDLE is a declared slot**: `equal` is structural over DECLARED slots and CL's `equal` on
  streams is `eq`, so with the kind alone any two file streams would compare `equal`. The handle is
  backend-local, so the layout is `OPAQUE` and a stream PRINTS as `#<STREAM>` everywhere
  (`.kb/emitted-output-determinism.md`, `.kb/instance-syntax.md`). A test that must tell two streams
  apart uses `equal` in-program (`StreamHandleConcurrencySupport`).
- Reserved cells past the declared slots (pushback `.kb/gray-streams.md`, path `.kb/pathnames.md`,
  ability `.kb/error-handling.md`) are invisible to printing and `equal`. The KIND keyword is compared
  with `equal`, not `eq`.
- **The standard stream variables hold one**: `*error-output*` `:STANDARD` over handle 2,
  `*standard-output*` / `*standard-input*` `:STANDARD-OUTPUT` / `:STANDARD-INPUT` over the handle
  `t` where the program names them ([standard-output-redirect.md](standard-output-redirect.md)).
- **One gate, both halves**: `LispMacroExpander.mayCreateStreamValues(program)` answers
  `Ctx.usesStreamValues`, gating the WRAP a producer emits AND the UNWRAP a consumer emits, so the two
  can never disagree. It also forces `mayCreateInstances` on.
- **An integer is no stream** (`.kb/error-handling.md`, "A stream operator's argument is a stream"),
  except in the next bullet's case.
- **A `with-output-to-string` the gate never saw**: a seeded condition's `:report`
  (`no-applicable-method-error`, `unbound-slot`) renders through one `expandTypedSignal` writes while
  the body compiles, in a program the gate answered no for. Its stream is a raw handle, consistent
  with every consumer there except `close`, so the backends pass `usesStreamValues` and that close is
  `%close`. Turning the gate on instead would move every program with a generic function to stream
  values for a line only a failure prints. Pinned by `UncaughtReportParityTest` /
  `WasmReportLocationsTest#aConditionOnlyTheRuntimeSignalsRendersItsReport`.
- **Producers wrap in the BACKEND, not in an expansion** (`JvmObjCompiler.emitWrapStream`,
  `WasmInstanceCompiler.emitWrapStream`), so the I/O runtime helpers keep their exact bodies — on wasm
  their `FUNC_*` indices are fixed and the `--component` adapter blobs depend on them.
- **Consumers unwrap at ONE seam per backend**: `StreamDesignators.throughStream` (`streamDesignator`
  without the `*standard-output*` designator rule, for consumers taking their argument as written);
  interpreter `Environment.streamTarget`.
- **The prelude splice of `%STREAM-TARGET` is best effort**: a stream value can arrive from a form
  injected AFTER selection (the condition renderer, the print-object seam), so both seams fall back to
  `StreamDesignators.throughStreamInline`. **`sockets.lisp` carries its own `%sock-handle`** and the
  WHOLE resolution, because the component socket splice is used by pipelines without prelude selection.
- **Stream TYPE names are all EXACT.** `file-stream`/`string-stream` are
  `LispMacroExpander.makeStreamKindTest`. **The test must be a `let` plus a nested `if`, tag test
  first**: `%obj-ref` on a non-instance is undefined on the compile paths. `readtable` is
  `(%obj-is x '%READTABLE)` ([readtables.md](readtables.md)). All are in `PackageRegistry.CL_TYPES`
  and `LispMacroExpander.makeTypeTest`; **a name in the first without a case in the second is a hard
  expansion error in `typecase`, not a silent nil.** `subtypep` places them below `stream`
  (`.kb/gray-streams.md`).
- **Open or closed is a fact about the VALUE on wasm.** A WASI descriptor has no table behind it and
  the host reuses the lowest free one, so a second `close` would close -- and forget the registry
  entries of -- whatever stream reused it. `WasmExprCompiler.compileClose` wraps every `close` /
  `%close-raw` in `LispMacroExpander.markingClose` (the first close sets `STREAM_CLOSED_CELL`, a later
  one answers t and touches nothing; the `*error-output*` value is never marked -- a standard stream
  outlives a close, ci-spec `error-output-designator`), and `open-stream-p` reads it
  (`expandOpenStreamPOnValue`, a synonym resolved to its target VALUE first). A socket's close is a
  library's (`%io-close`), which owes the same mark ([tcp-sockets.md](tcp-sockets.md)). The interpreter
  and the JVM answer from their table. Every read, write and flush refuses a closed stream off the same
  answer (`.kb/error-handling.md`, "A closed stream and a stream of the wrong direction"). Pinned by
  `WasmLispCompilerIntegrationTest#openStreamPAnswersNilAfterCloseOnPreview1` /
  `#componentOpenStreamPAnswersNilAfterClose` (both splices included) and the two ci-spec
  cases above.
- **A wasm program of two `close` sites or more shares one close** (2026-12-25): `%close-runtime`
  (`LispMacroExpander.closeRuntimeWrapper`, the whole of a close from the check of its argument to
  the descriptor), injected beside the other shared runtimes ([position-runtime.md](position-runtime.md)).
  The gate `sharesCloseRuntime` counts `close` and the four stream macros over it in the program of
  a module with stream values; one site stays in line, byte-identical. An `unwind-protect` spells
  its cleanup twice, so a site in one paid for two. The JVM keeps a close at each site.
  - A site 179 -> 2 B (`WasmLispCompilerTest#aLengthSiteDoesNotCarryItsOwnCopyOfTheSharedDispatch`).
    Raw / gzip -9: hello-clack Worker 533,634 -> 530,502 / 230,351 -> 229,662, httpbin-ningle Worker
    1,084,625 -> 1,084,216 / 442,918 -> 442,819, `targets.star` 173,144 -> 173,006, a program of
    `uiop:with-temporary-file` 455,498 -> 452,989.
  - It grows a program that spells two sites and reaches one, by 14 B.

Pinned by `LispEvaluatorTest#evalStreamp`/`#theStreamAndReadtableTypeNamesResolve`,
`JvmLispCompilerTest#compileAndRunTheMissingStandardNames`, its WASM twin, ci-spec
`a-stream-is-a-self-describing-value`.

## Synonym streams
**A synonym stream is a distinct VALUE forwarding EVERY operation to the current value of the symbol
it names — for any symbol.** `LispLayout.SYNONYM_STREAM`: ONE declared slot holding the symbol, ONE
RESERVED cell holding a zero-argument closure that reads the variable (`expandMakeSynonymStream`; a
COMPUTED symbol falls back to `symbol-value`). The closure is why `symbol-value` — a force of the whole
eval runtime (`.kb/symbol-runtime-api.md`) — is not in the lowering. It sits outside `slotNames`, so
it reaches neither the printers (`#<SYNONYM-STREAM :SYMBOL *STANDARD-OUTPUT*>` on all four) nor `equal`.

**`%STREAM-TARGET` resolves BOTH kinds**, recursively; a cycle is the only thing that cannot resolve.
Callers beyond the two seams: interpreter `Environment.synonymTarget`, applied BEFORE the
`instanceof LispInstance` test by every Gray-dispatching built-in wrap (`resolveSynonymArg`);
**`gray.lisp`'s `%gray-*-dispatch` helpers**, which resolve FIRST because a synonym is an instance too
and would otherwise take the CLOS arm and die on "no applicable method" (rove); **the `close` guard
exists TWICE on wasm** — at `close` and at the `%CLOSE-RAW` alias the `--component` socket rewrite
falls through to, or a component hands the synonym to the handle-typed close and traps; and **the
`--component` spliced dispatchers**, which REPLACE the read built-ins so the compiler's seam never sees
those call sites.

**Two exceptions in gray.lisp**: `%gray-close-dispatch` does not resolve a synonym and so tests
`%STREAM` by tag ahead of `%obj-p`; the three PREDICATE dispatchers hand the ORIGINAL designator to the
built-in.

**Gating**: the SYNONYM arm on `make-synonym-stream` in the source (`Ctx.usesSynonymStreams`; no read
syntax), the `%STREAM-TARGET` call on `usesSynonymStreams || usesStreamValues`. **Two LIBRARY splices
pay unconditionally**: gray.lisp's dispatch helpers and the `--component` I/O dispatchers. Hence a
program using the GRAY protocol splices `%STREAM-TARGET`, a prelude definition. The component splices
run BEFORE prelude selection.

Pinned by `makeSynonymStreamResolvesTheNamedVariable`/`makeSynonymStreamIsAStreamValue`/
`synonymStreamOverStandardOutputFollowsALaterBinding`/
`makeSynonymStreamOverStandardInputFollowsALaterBinding`/
`synonymStreamOverAUserSpecialFollowsALaterBinding` (JVM + WASM), their `eval*` twins, ci-spec
`synonym-stream-value`.

## Load-context variables and `load` options
`*load-pathname*` / `*load-truename*` hold the file being loaded on EVERY backend: the interpreter's
`loadFile` binds them per file (the first to a COMPONENT's resolved path or a plain `load`'s
spelling, the second to what `truename` answers); the compile paths ASSIGN them per SPLICED file from `LoadInliner`'s
`%begin-file` brackets, so the value agrees byte for byte and equals `asdf:component-pathname`.
The entry file counts as loaded: a compiled program answers its source path, not nil. The ANSI tests `load-pathname.1`/`load-truename.1` assume a non-loading run and the suite's drivers remove them when `*load-pathname*` is set, so they are not a gap.
**Established at READ time too** (`loadFile` before its read, `UserMacroExpander` around the spliced
forms): otherwise a `#.` reading `*load-truename*` answers nil, since the bracket's `setq` runs long
after the datum resolves. Mechanics/gate/tests `.kb/load-inliner.md`; the family `.kb/asdf.md`.

A load that stays for run time runs under `%load-source` (prelude), which binds both to the path AS
GIVEN: `*load-truename*` is not absolute there, where the interpreter's is (`truename` is 39 KB of
wasm with its family). It binds `*package*` and `*readtable*` too, as CLHS has `load` do.

**A stream is a source** (CLHS `load`): `%load-source` reads and evaluates it form by form, the
interpreter's built-in calls the same defun. Its path is the stream's `STREAM_PATH_CELL`
(`.kb/pathnames.md`), so a program that can load at run time records its opens' paths. SBCL 2.2.9: t,
the stream left open at its end, an error of the text after the forms before it ran, a malformed text
a `reader-error` (`end-of-file` here). Cost where a `load` survives, 2026-12-24: +526 B wasm of
1,060,995 (gzip -9 +145), JVM +1.1 KB; every other program byte-identical.

`*load-verbose*` / `*load-print*` are nil and proclaimed special on every backend. `load`'s
`:if-does-not-exist` is REAL; `:verbose`/`:print`/`:external-format` are accepted and dropped, every
value still BOUND in written order (`LispMacroExpander.lowerLoadOptions`, an `(or <value> (streamp
path) (%probe-file path))` guard; an UNREADABLE file answers nil too). The guard is built after prelude
selection, so it calls the primitives and splices nothing. A keyword `load` does not take is a
`program-error` by its `BuiltinKeywords` row, `#'load`'s value included.

The SUCCESS value is `t` on every backend. Pinned by `LispEvaluatorTest#loadAcceptsTheKeywordOptions`,
ci-spec `computed-stream-options`.
