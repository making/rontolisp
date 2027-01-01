# Readtables: the value on every backend, every SOURCE read reads with it

**Invariant**: a readtable is a VALUE on all four backends -- the fixed `LispLayout.READTABLE`
layout (tag `%READTABLE`, OPAQUE: prints `#<READTABLE>`), built and changed by ONE prelude
definition (`LispPreludeLibrary`, the `%rt-*` family). Source is read with one on every
backend: the interpreter's reader with the current `*readtable*`, the compile paths with the
compile-time evaluator's (`ReadTimeImage`, below). A run-time read under one that is not plain
is the prelude's readtable reader on all four ("The run-time reader"). Under a PLAIN one an
undefined dispatch sub-character, Backspace and Rubout are `reader-error`s on all four, as under
any other ([read-load-streams.md](read-load-streams.md)).

## The value
- Slot 0 `CASE` (`:upcase`/`:downcase`/`:preserve`/`:invert`), slot 1 `CHARS`: an eql table
  holding ONLY the characters whose syntax differs from the standard one -- the standard
  readtable is an empty table, a copy costs nothing. Entry = `(KIND FN NON-TERMINATING-P SUBS
  STD)`: KIND `:whitespace`/`:constituent`/`:macro`/`:single-escape`/`:multiple-escape`; SUBS a
  dispatch character's table `sub-char -> (FN . STD-SUB)` (upcased keys, ALL entries explicit
  once materialized, `%rt-own-entry`); STD the standard character whose standard function FN is.
- **Standard functions are memoized objects, EQ in every readtable** (`%rt-std-fn`,
  `%rt-std-subs`): named-readtables' merge compares with `eq` and signals
  `reader-macro-conflict` otherwise. **Every dispatch character, `#` included, has the ONE
  `%rt-dispatcher`** -- the standard `#` and one `make-dispatch-macro-character` made must
  answer the same function (measured: jonathan's `use-syntax` merge failed on it).
  `set-macro-character` derives STD by reverse lookup (`%rt-std-of`), so `(set-macro-character
  #\] (get-macro-character #\)))` is a `)` under `]`.
- Calling a standard function: `%rt-call-standard` (`;` reads the line, `)` signals, others
  unread + `%rt-read-as`). **The unread character reads by the STANDARD function, not by the
  current readtable** (2026-11-06): a plain `read` dispatched to whatever the readtable installed
  under it, which is the caller when that function falls back to the standard one
  (pythonic-string-reader's `"`): a stack overflow, and 40ants-doc did not load. The
  interpreter's source reader serves `%rt-read-as` on its own text (`readWithSyntax`,
  `Forms.readingFirstAs`: that ONE lexical unit is `Standard(std)`, the datum's elements and
  everything after read with the readtable, the trailing whitespace stays); elsewhere it is
  `read-preserving-whitespace` under a plain readtable and `%rtr-standard` under any other. A
  standard `#` sub-function signals when called in a program that cannot read with a readtable,
  and does what it stands for (`%rtr-sharp`) in one that can and on the interpreter
  (`READTABLE_SOURCES`). The dispatcher signals a `reader-error` for a sub-character with no
  function. ci-spec
  `a-standard-reader-macro-function-reads-its-own-character-by-the-standard-syntax` (`" ' ( ` ,`
  wrapped, all four).
- `*readtable*` seeds a fresh standard readtable: interpreter `Environment.newStandardReadtable`,
  compile paths `injectMvSpillGlobal` (`(%obj-new '%READTABLE :upcase (make-hash-table))`, the
  instance gate answered by the variable's name in `mayCreateInstance`). Special on the
  interpreter (`specialVars`). `with-standard-io-syntax` binds it to another fresh one on the
  interpreter and in a compiled program naming the variable (since 2026-11-05).
- `typep`/specializer `readtable` = `%obj-is` (`makeTypeTest`, `isSupportedTypeSpecializer`);
  `type-of` a prelude clause. `get-macro-character` is in `passesMultipleValues`.
- Gone: the call-position stubs (`expandCopyReadtable` & co.), their wrappers,
  `ShadowedBuiltins` entries, and the pruner's dead-hook exception -- a hook `#'name` is a
  reference now (ironclad's `array-reader` lives, with `read`, while its `*ironclad-readtable*` does).

## The run-time reader (`%rtr-`, `LispPreludeLibrary`)
**Invariant: a run-time read (`read`, `read-preserving-whitespace`, `read-delimited-list`,
`read-from-string`) under a readtable that is not PLAIN is ONE definition on all four backends
-- CLHS 2.2's algorithm over the readtable value, in the prelude. What it does not build it
hands to the standard syntax as text, and refuses where that text would read another way:
honored or signalled, never misread.**

- **Plain** (`%rt-plain-p`; Java twin `ReadtableSyntax.plain`, where a disagreement costs only
  the route): `:upcase`, and every entry the standard syntax of its character -- an empty table,
  named-readtables' refill. Narrower than "no view": `#` less a sub-character is no view and not
  plain.
- **The gate** (`honorsReadtables`): the program spells a mutator (`set-macro-character`,
  `make-dispatch-macro-character`, `set-dispatch-macro-character`, `set-syntax-from-char`, or
  `readtable-case` as a `setf` place) AND a read operator. Only there are `read`,
  `read-preserving-whitespace`, `read-delimited-list`, `%read-from-string-full` and `%rt-read-as`
  spliced as `(if (%rt-plain-p) <the standard body> <arm>)` -- `READTABLE_ARMS`, built from the
  standard defun, so the standard read keeps one text -- and the one-argument
  `read-from-string` lowered behind the same test (`expandReadFromStringFailure`; the stop index
  is `%rtr-end-of`, kept by the text's identity so the macro functions run once). The readtable
  test sits OUTSIDE the `*read-suppress*` one: the suppressed scan delimits by the standard
  syntax. The interpreter always loads the armed forms.
- **What it reads itself**: whitespace, constituents, single and multiple escapes under any
  character, terminating and non-terminating macro characters, the case (`:invert` over the
  whole token); a function of the program's (`funcall`, no value = a comment); dispatch
  characters and `#` sub-characters with their decimal argument; under whatever character
  holds them the standard `(` (a character holding the standard `)` closes it, the consing dot)
  `'` `;` `"` (closed by the character that opened it, escapes by the readtable); `#'` `#(`
  `#n(` `#|` `#+` `#-` (the feature expression's tokens homed in `keyword`, `%rtr-keywords`)
  and `#n=`/`#n#` (`%rtr-labels`, a placeholder patched once the object is whole; shared by a
  recursive read; the walk enters each label's object once, `%rtr-entered`, since every circle
  passes through one -- no `eq` table, which opens the identity gate of the whole program,
  [hash-tables.md](hash-tables.md)). A whitespace character made a constituent is a `reader-error` (the invalid
  trait, CLHS 2.1.4.2), and so are Backspace and Rubout, as in the plain readers: **a text the
  readtable changes nothing of must read the same through this reader and through the plain
  one**, which is what lets the interpreter take the second.
- **A token goes to the emitted reader as text** (`%rtr-token-text` -> `%rtr-standard-text`,
  `read-from-string` under a bound standard readtable): each character in the readtable's case,
  behind a backslash wherever the standard syntax would fold it or take it for anything but a
  constituent. So numbers, packages and interning have the one definition they had. A number
  must keep its letters bare, and nothing interns to find out: `%rtr-numeric-p` knows a float
  with an exponent marker and, past base ten, a rational, the base being what the standard
  reader makes of `"10"`. `#\`, `#:`, `#b`/`#o`/`#x`/`#nR` and `#*` are tokens too. **The
  standard read must consume the whole text**, or it is refused.
- **A datum only the standard syntax builds** -- `#S`, `#C`, `#nA`, `#P`, `#.`, `#f(`/`#d(`
  (`%rtr-sharp-datum`) -- is delimited by
  the scanner, `#nA` and `#P` with whatever object stands behind, and read by the standard syntax when `%rtr-check-standard` passes: no character
  outside a string has a non-standard entry, no letter converts another way than `:upcase`
  does; inside a string only an escape counts. Otherwise a `reader-error`. Native `#nA` and
  `#P` were measured and dropped: `make-array` over computed dimensions and `pathname` made
  every such program array- and pathname-capable (+40 KB wasm in functions that grew arms).
  A backquote template and a comma (`%rtr-template`) are such a datum only in a program whose
  reader expands none.
- **A template is read with the readtable** where the program may read one
  ([read-load-streams.md](read-load-streams.md), "A template takes the same route"):
  `%rtr-backquote` reads the object behind a backquote or a comma with `%rtr-inner`, so a macro
  function inside the template and its recursive reads are the readtable's, and builds the
  marker lists `%rd-template` expands. `%rtr-level` is twice the number of templates around the
  object, and one more where it is template and not the code behind a comma: there a comma stays
  a mark for the template around it, a label of an object outside is the constant it is, and a
  `#.` value is one too.
- **The interpreter** (`LispEvaluator.readsThroughThePrelude`): a run-time read under a
  readtable that is not plain is the prelude's unless a reader macro function of the SOURCE
  reader is running (`readerMacroCalls`): that function reads the reader's own text, inside its
  backquote templates, natively (`readWithSyntax`). `%rtr-template` and `%rtr-sharp-datum` on a
  string stream are always the source reader's (the latter only under `#` itself, the stream
  moved back by its `back` argument), so the interpreter still reads a reader macro inside a
  template or a `#S` at run time. What the prelude fixed there against SBCL (measured
  2026-12-04, each wrong before): the stop index after a reader macro (`"[1 2]z"` answered 3),
  the whitespace a recursive read took, `#+(or) !x y` (answered `(:BANG X)`), an escape inside
  a string under another character, `read` off a file stream and through `#'read`.
  **A `read-from-string` of a text none of whose characters the readtable changes** (`:upcase`,
  `ReadtableSyntax.standardText`) stays the interpreter's own: the prelude's reader is
  interpreted there, 135 us against 15 us for a one-token read and 1 ms for a 50-character
  list (2026-12-04; JVM 0.11 ms, wasm 0.05 ms compiled), and a program that leaves a library's
  readtable current calls `read-from-string` on plain text. A `read` off a stream is not
  shortened; what kept it from that, a recursive read taking the whitespace behind its datum,
  ended 2027-01-02.
- **Cost** (wasm P1 / JVM class): a program that changes no readtable is byte-identical on P1,
  component and JVM (2026-12-04); one that names the readtable API without changing one and
  reading +762 B / +445 B (the dispatcher's `reader-error`). A gated program carries this reader
  and the scanner: `(set-macro-character ...)` + `(read-from-string ...)` is 97,939 / 461,899 B
  against 27,532 / 59,900 B of the read alone (2027-01-02). On wasm the macro functions are
  followed like any function value, so no built-in stays for its name
  ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A name keeps a wasm
  function only while a symbol can arrive at a call"); the JVM has no such flow and keeps every
  built-in of two and three arguments callable by name. Speed, 2,000 reads of a 50-character
  list under a readtable: JVM 0.11 ms each, wasm 0.05 ms, the interpreter 1 ms (2026-12-04).
- **A computed `load` in a gated program reads by this reader** from the first form on, whatever
  the readtable: a form of the file may change it ([read-load-streams.md](read-load-streams.md),
  "Runtime `load`"). Loading gates like reading does (`LispPreludeLibrary.reads`).
- Not honored: a label defined outside and referenced inside a datum the standard syntax builds; the limits
  of the token text in [read-load-streams.md](read-load-streams.md) (`1,000`).

## The interpreter's reader (`reader/ReadSyntax`, `eval/ReadtableSyntax`)
- `ReadtableSyntax.of` turns the table into a `ReadSyntax` view holding only what reads
  differently: `Whitespace`/`Constituent`/`Escape(multiple)`, `Standard(as)` (a standard function
  under another character: `( ) ' ` , ; "`), `Call(fn, sharpSubs)` (a user function, or the
  dispatcher of a non-`#` dispatch character, which reads as `#` itself behind a sub-character
  whose own standard function its table holds: `lexAs`/`skipAs`), `Sharp(subs)` (`#` with its
  table). A readtable
  reading as the standard one -- an empty table, or named-readtables' full standard refill --
  has NO view (`null`), the reader's own fast path.
- `LispLexer.lexSyntaxEntry` consults the view first in every lexical unit; `isSymbolChar` asks
  it (`continuesToken`); `readSymbol` converts the case (escape mask,
  `:invert` over the whole token), takes the escapes of the view (`isEscape`, a string's too)
  and refuses a whitespace character made a constituent (CLHS 2.1.4.2). A call is
  `ReadSyntax.Invoker` ->
  `LispEvaluator.callReaderMacro`: a `RontoStringInputStream` over the SAME text at the offset
  (`StringStreamTable`, the stream table's view), `(fn stream char)` / `(fn stream sub arg)`,
  zero values = a comment (`consumeValues`), the stream's position (pushback counted back) is
  where lexing resumes; one value becomes `Token.Datum`. In a backquote template a datum is
  quoted DATA (`readTemplateElement`).
- **A reader macro in a backquote template reads the template's commas** (CLHS 2.4.6, h71):
  `LispLexer.followTemplateDepth` counts the backquotes and commas open at the macro
  character, the `Invoker` hands that depth to the call, `LispEvaluator.callReaderMacro`
  holds it (`readerMacroTemplateDepth`, dynamic like CL's) for every `read` /
  `read-delimited-list` the function makes (`readWithSyntax` -> `Forms.withinTemplates`) and,
  since h74, every `read-from-string` under the readtable (`Environment.readOneWithSyntax`,
  through `setTemplateDepthQuery`), and that read takes a comma outside its own templates as
  the CLtL2 raw marker
  (`LispReader.readOuterComma`: `(%bq-comma x)` / `(%bq-comma-at x)`, identity sentinels), its
  operand one level further out. The datum comes back as a `Token.Datum`; `readRawTemplate`
  finds the marker (`holdsComma`) and the template takes the CLtL2 path
  (`bqCompletelyProcess`), which consumes it, `,,x` across a nested template included. rutils'
  `` #`(member % var :test ,test) `` (iter.lisp:3162) reads. Deviations: the function sees
  the marker as a two-element LIST where SBCL's comma is an atom (a `listp`/tree walk over
  it differs); a read off a non-string stream (the prelude scanner) starts at depth 0.
- **`#L` and `#N@` stay native whatever function the table holds** (`isNativeSub`): the
  compile paths open no image for them (`ReadTimeImage.changesSyntax`), and the interpreter
  reads them as the compiled backends do. A library giving either another meaning is
  misread.
- **Reading is FORM AT A TIME**: `SourceLanguage.readForms` -> `LispReader.Forms` ->
  `LispLexer.tokenizeNextDatum` (stops at depth 0 behind a complete datum; prefixes and `#0A`
  keep it going; `stopAt` for `read-delimited-list`). `LispEvaluator.loadFile` (`loadForms`)
  and the CLI entry (`evalSource`) read each form with `currentReadSyntax()` after the forms
  before it ran, and so does a typed buffer (`SourceSession.read`, the REPL's and the
  playground's; `endsOutsideADatum` says under a view whether a line ends it, the macro functions
  run suppressed); `load` binds `*readtable*`. A read error is signalled after the forms before
  it ran (the CLI entry included, since 2026-10-30).
- **A reader macro function's value in SOURCE is respelled** (`respelledForResolver`,
  `requalifyShadowedClNames`; 2026-11-05): the form goes through the resolver as spelled, so a bare `cl`
  name it answered read as the package's own where the package uses no `cl` (coalton's readtable
  returning `cl:declaim` read by eclector: `T1::PRINT is undefined`). A run-time `read`'s datum is not resolved
  and must keep its symbols (`The function CL:PROGN is undefined` the other way round), so the
  interpreter's source reads take `sourceReadSyntax` and the image's `currentReadSyntax(check)`.
  ci-spec `a-reader-macro-answers-a-cl-symbol-in-a-package-using-no-cl`.
- Run time, inside a reader macro function this reader called (every other read under a
  readtable that is not plain is the prelude's, "The run-time reader"): one-argument
  `read-from-string` under a view reads ONE datum (`readOneWithSyntax`; the stop index is cached
  for `%read-from-string-end`, a second read would run the reader macros twice). `read` /
  `read-delimited-list` on a STRING stream under a view are served natively by `evalReadCall`
  (the `evalSequenceScan` shape: only while the name resolves to the prelude's defun); a plain
  readtable runs the prelude scanner. **Symbols such a read answers are homed in the current package** as each
  token is read (`LispReader.Forms.homingSymbols` over `PackageResolver.readSpelling`, the
  same hook every interpreter runtime read uses -- `.kb/packages.md`): cl-annot looks an
  annotation's arity up on the symbol it read, and a bare spelling names cl-user's.
- **`*read-base*` rides the same view** (`ReadSyntax.readBase`, `ReadtableSyntax.of`): a base
  other than 10 makes a view of an empty table, so every path above reads with it, the source
  reads and the image's included (`LispLexer.lexRationalInReadBase`,
  [read-load-streams.md](read-load-streams.md) "`*read-base*`").
- **A failed `#+`/`#-` skips by the readtable at the datum's first character**
  (`skipBySyntax`, 2026-12-04): a function of the program is CALLED with `*read-suppress*` true
  and its value dropped (`Invoker.call`'s `suppressed`; no value = keep skipping), a standard
  function under another character skips what it reads, a readtable's own closing character
  closes a skipped list (`standardCharAt`). Before, the raw skip took a macro character for
  the end of a token and skipped NOTHING: `#+(or) !x y` read the macro's datum on all four,
  the guard silently ignored. A read the called function makes of the text is suppressed too
  (`readWithSyntax` -> `Forms.skip`: nothing is built, no package looked up), and a skipped list
  is walked element by element under a view (`skipElements`), raw under the standard syntax
  (2027-01-02). A comment under
  another character ends through its newline (`skipCommentFrom`): a comment character that is
  Newline never ended (the ANSI `set-syntax-from-char.semicolon` hang).
- Not honored by this reader (source, and the reads of its own reader macro functions;
  `.todo/h77`): SWANK and the playground's compile buttons (a whole text, by the standard syntax); `#.`
  under another character in a text that spells no `#.` (`usesReadEvalMarkers` decides by the
  text); `#` less a standard sub-character (still reads it). ci-spec
  `source-reads-with-the-readtable-an-eval-when-installs`.

## The compile paths' read (`eval/ReadTimeImage`, since h57)
- The compile path read a whole file before `UserMacroExpander` evaluated anything, so no
  compile-time readtable change reached the read. Now `LoadInliner` reads EVERY Common Lisp
  file (the entry included: `inlineSource`, which `CompileFrontend.run` and
  `CompileFrontendAccess.corpus` call) FORM AT A TIME through a `FormSource` -- a whole read
  of the entry went stale when a `ql:quickload` in it opened the image (cl-interpol's
  `#?` after `in-readtable` read as a symbol). Once an image exists, each form reads with
  `ReadTimeImage.syntax(out)`: the image first feeds every form appended to `out` since the
  last call (the spliced program so far, markers included, component brackets skipped) to a
  SHALLOW `UserMacroExpander.Session`, then answers that session's evaluator's
  `currentReadSyntax(check)`. Lazy: the first file whose text can change the syntax
  (`changesSyntax`: `set-macro-character`, `make-dispatch-macro-character`,
  `set-syntax-from-char`, `(setf (readtable-case`, a `set-dispatch-macro-character` other
  than `#\# #\@` / `#\# #\L`, an assignment of `*read-base*`: `setq`, `setf`, `psetq`, `psetf`,
  `set`, a binding ending before the next form) opens the image, which catches up on all of `out`; before it
  every form reads with the standard syntax. ironclad (`#@`) and iterate (`#L`) do not open
  one. The package bracket's push now lands in front of the first `in-package`
  ([packages.md](packages.md)).
- **The image is thrown away** after the read: the passes between the read and
  `UserMacroExpander` in `CompileFrontend.expand` rewrite and splice the program, so the
  real pass reprocesses it from scratch (nothing restates the pipeline). A shallow session
  is the same per-form code (`Session.accept`) with four differences: top-level macro
  expansion only (`expandTopLevel`: a head macro call, and the members of a
  progn/locally/eval-when it becomes -- CLHS 3.2.3.1), nothing emitted, nothing printed
  (its `CompileWarnings` go through `discarding`), and a spliced system's
  `defvar`/`defparameter`/`defconstant` EVALUATED where the real pass parks it lazily
  ([defmacro-backquote.md](defmacro-backquote.md)): cl-syntax's `defsyntax` is
  `(defvar NAME (defreadtable NAME ...))`, and the readtable jonathan's `use-syntax` finds by
  name is that value form's effect. A form the image cannot process (a package a later pass
  synthesizes) is skipped; the real pass reports it. Measured 2026-10-31: the ci-spec corpus
  (opened by `readtable-objects-and-the-reader-macro-api`) compiles to `.class` in 24.1 s vs
  23.3 s without the image, and its output and compile warnings are unchanged on all four
  backends but for the new case.
- A reader macro function runs in the image; its value must have a literal form (`check`:
  numbers, symbols, strings, characters, conses, arrays, packed vectors, instances by slot --
  not a readtable, closure, hash table, stream). Otherwise, and when the function signals,
  `ReadSyntax.Refusal` -> `LispLexer` turns it into a read error at the macro character.
- **The image's ASDF answers from the compile path's registry** (2026-11-06,
  `LispEvaluator.answerSystemsFrom`): what `LoadInliner` registered, and as loaded what it spliced
  so far, as the macro-time pass's baked `%asdf-registry%` does. coalton's parser picks its only
  `make-expression-result` arm by `(eval-when (:compile-toplevel) (if (uiop:version<
  (asdf:component-version (asdf:find-system :eclector)) "0.10.0") (pushnew ...) ...))`; the image
  signalled `Component "eclector" not found`, skipped the form, read the method with neither arm,
  and the method answered nil: `No applicable method: CONCRETE-SYNTAX-TREE:RAW on SYMBOL` at
  `library/types.lisp:20`. Pinned by `AsdfMetaobjectsE2eTest` (`meta-demo`).
- **A form of the program's own that a reader macro function read is read again by the
  macro-time pass**, at its turn, in its own evaluator (`ReaderMacroReads`, 2026-11-06). The read's
  effects on the compiling image are part of compile-file's semantics -- coalton's
  `coalton-toplevel` reader macro typechecks the form and stores what it defined in
  `*global-environment*`, where the next `(coalton ...)` macro looks -- and the image is thrown
  away, so the pass had `Unknown variable COLOR-NAME` for a program read with `in-readtable`.
  `LoadInliner` records the form, the text and offsets and the features it was read with, when the
  image's reader-macro count moved during the read and no system is splicing; `UserMacroExpander`
  reads the text again at the form's turn, before it takes the members the flatten split it into, with
  its evaluator's readtable. The image's read stands when this one runs no reader macro function or
  ends elsewhere (a readtable this pass holds otherwise, e.g. one a spliced `defvar` made that the
  image evaluated and this pass parks). A spliced system's forms are not read again: a system is
  loaded, and its load-time forms are what the pass replays (coalton's generated code updates the
  environment itself), as loading a fasl never reads source. Cost: the reader macro runs twice per
  such form. ci-spec `a-reader-macro-reads-into-the-compiling-image` (all four and SBCL: the second
  line was NIL on the compile paths).
- **compile-file semantics**: only what the compile evaluates changes the read. A
  source-level `eval-when` whose situations evaluate at compile time (`:compile-toplevel`,
  or `:execute` in compile-time-too mode) has its members recorded by
  `flattenTopLevel(program, compileTime)` and EVALUATED by the session (`evalAtCompileTime`,
  a defvar eagerly -- lazily it captured the readtable AFTER the change); before h57 only
  their definitions registered. The mode carries into a macro-expanded `eval-when`
  (`processExpandedEvalWhen(.., compileTimeToo)`: named-readtables' `defreadtable` is
  `(eval-when (:load-toplevel :execute) ...)`), and inside a spliced system its
  `:load-toplevel`/`:execute` members replay like the system's plain forms (the system is
  LOADED). So a `defreadtable` the same compile selects needs an `eval-when`, as
  named-readtables' own doc says; the interpreter evaluates everything anyway.
- **`load` binds `*readtable*`**: at macro time each `%begin-file` level binds it
  (`pushReadtableBinding`), and at run time `lowerLoadContextMarkers` pushes the current one
  on `rontolisp::%load-readtables` at a level's start and pops it back at its end, in a
  program that mentions `*readtable*` at all (a whole-program gate: a file may change it
  through a function another file defines).
- `#L`/`#N@` stay native here too (`isNativeSub`), and a `#.` still rides the marker read.

## named-readtables and its dependents (measured 2026-10-30, interpreter)
- Derived form `eval/NamedReadtablesForms` (tier 4, `.kb/asdf.md`): `src/cruft.lisp`'s
  portable `%make-readtable-iterator` grovels `char-code-limit` (1,114,112) code points, twice
  per dispatch character: 26.5 s to load named-readtables. The port walks
  `%readtable-macro-entries` (the table plus the standard macro characters): 0.43 s.
- `swank:*readtable-alist*` exists (nil) on the interpreter: the swank package always does,
  so `in-readtable`'s `%frob-swank-readtable-alist` reaches it (`(boundp nil)` is true). A compiled
  program has it where it loads `swank` (the shim's). Pinned by `NamedReadtablesE2eTest`.
- Load on the interpreter: named-readtables, cl-interpol (`#?"..."`, 9.7 s with cl-unicode),
  cl-annot (`enable-annot-syntax`, `@export`), cl-syntax, cl-csv (since h35's `.asd` as Lisp),
  and (h58, 2026-10-31, output = SBCL 2.2.9) jonathan (`parse`/`to-json`) and parenscript (`ps`).
  What h58 fixed, none of it reader work: a `shadowing-import` of a symbol its home uninterned
  (`.kb/packages.md`, member table), a library's own `while` (`.kb/packages.md`), a `go` in a
  `return-from`'s value form (`.kb/interpreter-tail-calls.md`), the `ratio` type test
  (`.kb/declarations-type-checks.md`). rutils loads since h71 (its `iter` `:unioning`
  reads `` #`(member % var :test ,test) `` in a template, 2026-10-31); cl-redis then stops
  in its own `connection.lisp`, which names `sb-sys:fd-stream` with no feature guard
  (`No such package: SB-SYS`, measured 2026-11-04; cl-redis 20250622 loads on SBCL only).
- Compile paths (h57, 2026-10-31): named-readtables runs on all four (its `defpackage` sits
  under `(handler-bind () ...)` -- the SBCL binding is `#+sbcl` -- in an `eval-when`, which
  `flattenTopLevel` now splices like `progn`). Through `ql:quickload`, output = the
  interpreter's: cl-interpol (`#?"..."`) and cl-csv (`read-csv`/`write-csv`) on all four,
  jonathan on the JVM, and (re-measured 2026-10-31, `to-json`/`parse`) on WASM, and cl-annot's
  `@export` on the JVM and WASM since h74 (its `(progn (export 'x) ...)` is top level member by
  member, [packages.md](packages.md)), and parenscript's `ps` (h74: its `loop` pattern
  `(var p)`, [flet-labels.md](flet-labels.md)) -- verified by hand, no test (the Quicklisp
  cache).
  rutils runs on all four since 2026-12-04 (`flatten`, `split-sequence`, `mapcat`, `aif`, the
  interpreter's output): what stopped it last was `abbr`'s `(setf (fdefinition 'short) ...)` arm
  once `short` was a macro -- `UserMacroExpander.foldMacroFboundp` made the place an
  `(%operator-function 'short)`, which `setf` refuses; a place keeps its accessor now
  (`foldSetfValues`, ci-spec `setf-macro-function-at-run-time`). Before it, a keyword-named
  block (h74, [do-return-block.md](do-return-block.md)) and `merge-hash-tables-with`'s free `v` (it
  calls `dotable` before `hash-table.lisp` defines it; a warning and a run-time
  `unbound-variable`, as SBCL). Re-measured the same day, all four, output = the
  interpreter's: cl-interpol, cl-csv, jonathan, cl-annot, parenscript.

## Tests
ci-spec `runtime-reads-honor-the-current-readtable` (the run-time reader on all four,
SBCL-checked); ci-spec `runtime-read-sharp-syntax-and-invalid-constituents` (the plain readers'
refusals and the printers' escapes, SBCL-checked); `LispPreludeLibraryTest#theReadtableReaderIsSplicedOnlyWhereAProgramCanChangeAReadtableAndRead`
(the gates); ci-spec `runtime-read-backquote-templates` (SBCL-checked);
ci-spec `readtable-objects-and-the-reader-macro-api` (the API, all four backends) and
`source-reads-with-the-readtable-an-eval-when-installs` (source reading on all four: macro and
dispatch characters, a no-value comment, a remapped `)`, `read-delimited-list`, the case, the
restore, a template's commas read by a reader macro, `,,` across a nested template, a failed
feature guard over a reader macro's datum);
`LispEvaluatorTest.theReaderHonorsTheCurrentReadtable` (the interpreter's run-time
reads -- a template's commas, one outside every template signalling -- and form-at-a-time
`load`, homed symbols);
`LoadInlinerTest.aLoadedFileReadsWithTheReadtableItsEvalWhenInstallsAtCompileTime` (a loaded
file on the compile path, the readtable restored at compile and run time, a refused datum);
`NamedReadtablesE2eTest` (vendored named-readtables 0.9 on all four: `defreadtable`,
`in-readtable` in a loaded file).
