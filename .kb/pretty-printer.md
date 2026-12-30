# The printer entry points and the pretty-printer subset

**Invariant: every CL printer-control variable EXISTS and holds the value the printer actually
behaves as, identically on the interpreter, JVM and both WASM GC backends.** A logical block
(`pprint-logical-block`, `format`'s `~<...~:>`, `pprint-fill`/`-linear`/`-tabular`) is LAID OUT
at the margins ("The layout of a logical block"); the ordinary printing operators (`print`,
`prin1`, `princ`, `pprint`, `write`, `~A`/`~S`) lay nothing out, a list on one line however long.
Text-changing: `*print-escape*`/`*print-readably*` (which conversion runs), `*print-pretty*` (the
conditional newlines), the three widths (a block's layout), and the seven the `%print-cased` walk
honors (`*print-case*`, `*print-length*`, `*print-level*`, `*print-gensym*`, `*print-base*`,
`*print-radix*`, `*package*`).

## What is real
- `write` (`LispPreludeLibrary` defun): keywords are BINDINGS of the control variables around one
  print. `:escape`/`:readably` pick `prin1-to-string` vs `princ-to-string`;
  `:case :length :level :gensym :base :radix` -> `%print-cased`; `:pretty :circle :array` + the
  three widths inert.
- `write-to-string`: same keywords as a Pass-2 `let` lowering
  (`LispMacroExpander.expandWriteToStringKeywords`). **No `with-output-to-string`** — it flips the
  WASM exception-handling gate (`.kb/format.md`). Wired into `LispEvaluator.evalConsRareOperator`,
  the first-class wrapper and both `ExprCompiler`s. `#'write-to-string` as a VALUE takes the
  keywords too (2026-09-27): on the compile paths its wrapper hands a runtime tail to the prelude
  `%write-to-string-keyed`, which judges it with the call position's report and binds all fifteen
  variables. That defun names every variable, so splicing it routes the program (`defvar`s +
  renderer, like `write`): it is spliced only for a program spelling the designator somewhere
  other than an exactly-one-argument position (`(funcall #'f x)`, `(mapcar #'f l)` and siblings
  over one list, `(map 'list #'f s)` -- `LispPreludeLibrary.mayPassMoreThanOneArgument`), and the
  wrapper takes the keyed shape exactly where it is spliced (`BuiltinFunctionWrappers
  .HELPER_WRAPPERS`); `(mapcar #'write-to-string ...)` and every
  program without the designator are byte-identical.
- `pprint`: fresh line, `write` with `:escape t :pretty t`, no values.
- `copy-pprint-dispatch` / `set-pprint-dispatch` / `pprint-dispatch`: real entries, `typep`
  matching, priority order. A table is a one-element LIST so `set-pprint-dispatch` can `rplaca` one
  handed to it (esrap's idiom); `pprint-dispatch` -> `#'%pprint-dispatch-default`, else nil.
- `pprint-logical-block`: `LispMacroExpander.expandPprintLogicalBlock` in `CL_MACROS`, wired into
  evaluator + both compilers + `FreeVarAnalyzer`; an ATOM prints with `write` and skips the body.
  The compilers build that call after the prelude splice, so a block whose object may be an atom selects
  `write` and roots it in the pruner (`LispMacroExpander.mayPprintLogicalBlockOfAnAtom`,
  `LispPreludeLibrary.referencedBySurfaceForm`, `SYNTHESIZED_ENTRIES`), and the program pays for the
  renderer below like any `write` user. An object spelled as a list (`nil`, `'(...)`, lisp-namespace's
  `print-object`) expands without the arm and pays nothing. ci-spec
  `pprint-logical-block-of-an-atom-in-a-program-not-naming-write`, standalone because the concatenated
  corpus names `write`.
- `pprint-pop` / `pprint-exit-if-list-exhausted` (`expandPprintPop`, SBCL's order; 2026-11-05, fset's
  printers): over the block's `__plb_object`, `__plb_count`, `__plb_stream` and `(block __plb_block ...)`,
  which every block now binds, a nested block's shadowing the outer's. Atom rest: `. ` + `write`, leave;
  `*print-length*` out: `...`, leave. `withPprintOperatorsExpanded` replaces a call the body spells when the
  block expands, because the capture analyses read the block through its expansion, and a closure may
  mutate the variables. Only the interpreter meets a call a user macro makes (the `LispEvaluator` arms; a
  compile path expanded the macro before the block). A closure may cross the exit (`do-set`'s body), and
  `CrossLambdaExitLowering` runs before the compilers expand a block, so it expands one spelling either
  operator (`spellsPprintExit`). `write` is selected for a program naming `pprint-pop`, which also defines
  `*print-length*`. ci-spec `pprint-pop-and-the-exit-take-the-list-of-their-block`, SBCL's answers.
  `*print-level*` and `*print-circle*` are not consulted by the block.
- `pprint-newline` / `pprint-indent` / `pprint-tab` and `~_` / `~I` / `~T`: markers on the pretty stream of
  a block in progress, nothing on any other stream or under a nil `*print-pretty*` (CLHS, SBCL); a wrong
  kind is a type-error either way.
- `pprint-fill` / `pprint-linear` / `pprint-tabular`: prelude defuns, CLHS's Notes shape (`write` of each
  element, so they bring `write`).
- `~<...~>` / `~<...~:>` (`.kb/format.md`): justification padded, logical block laid out.

## One shared renderer: `%print-cased`
`LispPreludeLibrary` defun (`%print-case-fold` beside it): interpreter and all three compiled
backends run the SAME recursive renderer. It walks the VALUE, not rendered text — only symbol
spellings are cased; leaves are the RAW `%princ-to-string`/`%prin1-to-string`, taken directly by
the "every default" (`:upcase`/nil/nil/t/10/nil) fast path, so a routed program is byte-identical
to an unrouted one. Covers `princ` `prin1` `print` `princ-to-string` `prin1-to-string`
`write-to-string` `write` (+ `%princ-piece`/`%prin1-piece`), `~A`/`~S`. Text identical to SBCL
2.2.9 on four backends.

- Gate = the program MENTIONS a control variable (`LispMacroExpander.usesPrintControls`,
  `PRINT_CONTROL_VARS`). The same scan gives the `defvar` (`injectMvSpillGlobal`), roots the
  prelude splice (`LispPreludeLibrary.referencedBySurfaceForm`, `LibraryDefunPruner`) and flips
  `Ctx.printControls`; naming none => BYTE-IDENTICAL output. Interpreter gates on the CURRENT VALUE
  (`LispEvaluator.printControlsInEffect`).
- Under a package the gate is whether a `prin1` is in reach (`reachesPrin1FromTheSurface`). A literal
  control is read: `(format x "~a")`, `(error "text ~a" y)`, `(warn ...)` and `(signal ...)` with no `~s`, `~w`, `~/` or
  `~?` do not count, and a `handler-case` clause's head is a type, not a call (`controlReachesPrin1`,
  `LispMacroExpanderTest.printsUnderAPackageIsThePackageGateOfThePrinter`). Before 2026-11-05 any mention of those
  names counted, so a `~a` log under a package carried the renderer, 8.5KB, and a call of it per piece. ci-spec
  `a-format-of-tilde-a-under-a-package-spells-no-qualifier` runs the raw conversions on all four.
- It also flips for every `write` user (prelude `write` binds all fifteen variables): the compilers
  scan the SPLICED program, so `LispPreludeLibrary.process`'s selection fixpoint asks
  `referencedBySurfaceForm` for `%print-cased` over each PULLED entry's forms too — the only entry
  that does. Large `.wasm` growth then (the Unicode case-fold tables alone).
- Sits UNDER the `print-object` route (one `expandPrintObjectHook` seam rewrites both).
- Pure-builtin fold stands down for `princ-to-string`/`prin1-to-string`/`%princ-piece`/
  `%prin1-piece`: `nil`/`t` are SYMBOLS (`.kb/pure-builtin-fold.md`).
- `:capitalize` != `string-capitalize` (CLHS 22.1.3.3 converts only UPPERCASE): first character AS
  IT STANDS, rest downcased — `foo-BAR` -> `foo-Bar`, `*FOO*` -> `*Foo*`, `A1B2-C3` -> `A1b2-C3`.
  `:downcase` IS `string-downcase`.
- Heavy leaves gate on a variable being NAMED: `%pc-fold`/`%pc-radixed` lower to
  `%print-case-fold`/`%print-radixed` only then (`Ctx.printControlVariables` =
  `mentionsPrintControlVariable`, decided BEFORE `expandTopLevelDefinitions` injects the defvars).
- `*print-length*` n: first n then ` ...`, only when the unprinted rest is a CONS — `(1 2 . 3)`
  under 2 keeps its dotted tail; 0 -> `(...)`/`#(...)`. `*print-level*` n: list/vector AT depth n
  prints `#` (top level 0; atoms never truncate). `'x`/`#'x` is TRANSPARENT to the level but still
  opens a cycle-guard frame, so the walk carries TWO counters, `%pc-depth` (256-frame cap) and
  `%pc-lvl`. `*print-gensym*` nil strips `#:` under prin1. `*print-base*`: integers and ratios in
  upper-case digits (floats keep their text). `*print-radix*` t: `#b`/`#o`/`#x`, trailing `.` for a
  base-10 INTEGER, `#<base>r` otherwise.
- Both walks carry length+level in lockstep — `%pc-walk` and generated `%pos-walk`
  (`LispMacroExpander.PRINT_OBJECT_CONS_ARM`/`PRINT_OBJECT_VECTOR_ARM`); gensym and base/radix are
  leaf facts in `%pc-walk` alone. `%pos-walk` reads both variables UNCONDITIONALLY — one cons arm
  to keep in step, not two.
- **Cost: linear.** `%pc-text` writes the walk to one string stream, every piece through `%pc-put`.
  The stream is `(%pc-open)`/`(%pc-close s)`, lowered INSIDE the expression compilers
  (`expandPrintCasedStream`): a stream constructor spelled in the prelude would flip
  `mayCreateStreamValues` for every program carrying the renderer. A 20,000-symbol list under
  `:downcase`, concatenated: 18.8 / 11.0 / 3.8 s (wasm / JVM / interpreter); written: 0.10 / 0.20 /
  1.2 s, the module +183 B and the class +740 B; with the constructor in the prelude +995 B and
  +3.9 KB (2026-12-05). `WasmLispCompilerIntegrationTest#printCase` holds 40,000 to 20 s.

**An instance is walked** (2026-11-05, `%pc-instance`, the twin of `%pos-instance`, `.kb/clos.md`): its
type name and slot keys are cased, its slots count against `*print-length*` (`#S(I :A 1 ...)`), it is a
level for `*print-level*`, and its values are the walk's own. Text as SBCL 2.2.9 prints it. Only `#<...>`
having slots at all, and `:|A|` under a `*print-base*` reading `A` as a digit, differ. ci-spec
`instances-follow-the-printer-controls-in-a-program-with-no-method`.

**A rank-1 `bit` array whose elements are all 0/1 prints `#*bits` in BOTH walks** (`%pc-walk`, `%pos-walk`), ahead of
the general vector arm, and ignores `*print-length*` and `*print-level*` (SBCL 2.2.9, probed 2026-12-06: `#*101` under
length 2 and level 0). A walk without the arm printed `#(1 0 1)` wherever the raw renderer was bypassed: a package of
the program's own, any print control. A non-bit element falls to the general vector, in the raw renderers too, and a
displaced view of bits prints as bits (`packed-int-vector-make-array-masks-and-reads-unsigned`). On wasm one element
loop prints both (`bitsSlot`): a loop and a return of their own for the bits are 485 B raw of the size report's `zlib`
(the printer is there twice, 2026-12-25). ci-spec
`a-bare-symbol-prints-qualified-where-the-package-reads-another`, `print-length-level-gensym-base-radix`.

**Known gap (all seven):** a symbol inside a hash table, array of rank != 1 or packed float vector is
neither cased nor truncated, and keeps its qualifier, which SBCL drops. The raw printers that ask about one
(`compiler/PackagePrinter`, below) do not ask for the elements of such an array, so the backends agree.
`%print-object-str`'s walk (`.kb/clos.md`) has the SAME guard and gap — read
them together. A structure goes through one of the two: a program with a `print-object` route and a
print control holds both, and its `%print-object-leaf` hands `%pc-walk` only atoms. Also inert: `*print-array*` nil,
`*print-circle*` t, `~@W`.

## Quote/function abbreviation and `|...|` symbol escaping
**Invariant:** a two-element list headed by `quote`/`function` prints `'x`/`#'x` (CLHS 22.1.3.7,
unconditional); three or more elements, or an improper tail, print in full. A symbol whose name is
empty, not upcase-invariant, holds a character the reader rejects in a bare token, or would not read
as a symbol (below), or holds a colon (a package marker to a bare re-read, CLHS 2.3.5: `|a:b|`,
`P::|b:c|`, `:|k:w|`, `#:|u:v|`), prints `|...|`-framed under `prin1` with embedded `|`/`\` doubled; `princ` never
escapes. Abbreviation applies under BOTH
`prin1` and `princ` (ECL behavior); the two gate independently.

- Five copies of the shape check: `LispCons.render` (inline inside the same `RenderCycleGuard`
  section a normal list opens), `_consToString` (`JvmRuntimeBuilder.buildConsToStringBody`, shared
  with `_consToDisplayString`), `emitPrintConsList` (`WasmRuntimeBuilder`, shared by
  `FUNC_PRINT_VAL`/`FUNC_PRINC_VAL`), plus `%pc-walk`/`%pos-walk` by hand.
- The escape lives in `LispSymbol.print()` (`needsEscape`/`escape`): a keyword's `:`, an uninterned
  symbol's `#:` and a `pkg:`/`pkg::` qualifier stay verbatim — only the trailing MEMBER text is
  tested. Compiled twins `_symEsc` (`JvmRuntimeBuilder.buildSymEscBody`) and `_sym_esc_gc`
  (`WasmStringRuntimeBuilder.buildSymEscGcBody`, `FUNC_SYM_ESC_GC`), called only from the
  bare-symbol arm, never the princ arms.
- The lowercase check is ASCII `a`-`z` only on the three compiled renderers, not the interpreter's
  `Character.toUpperCase(char)` fold (the general fold would need `WasmCaseFoldRuntimeBuilder`'s
  range table reachable from EVERY symbol-printing program). **Narrow gap:** a symbol whose only
  non-constituent characters are non-ASCII lowercase letters prints unescaped on all four backends
  and mis-reads — matched everywhere, not a divergence.
- **A name a bare token would not read as a symbol** (`LispSymbol.readsAsNoSymbol`, inline in the two
  compiled twins): dots alone, or CLHS 2.3.1.1's potential number -- digits, signs, `/`, `.`, `^`, `_`
  and letters no two of which are adjacent, a digit, beginning with neither a letter nor `/`, not ending
  in a sign. `|10|`, `|1E5|`, `|1/2/3|`, `|...|`; `1+`, `E1`, `1AB`, `%1` stay bare. 45 names agree with
  SBCL 2.2.9 on all four (ci-spec `prin1-escapes-a-name-that-reads-as-no-symbol`), and the rule costs
  the bytes of those two functions in every program printing a symbol. Limit: the digits are decimal,
  where SBCL also escapes `FF` under `*print-base*` 16 (the twins read no variable). `(read-from-string
  (prin1-to-string (intern "10")))` reads the symbol back on all four (`.kb/read-load-streams.md`,
  "Escapes").
- The empty name: `||`, `#:||`, `:||` and `P::||` come out of the twins' empty-member arm. `cl-user`'s has
  the spelling of its own `.kb/symbol-runtime-api.md`, "The empty name", describes, as has a `cl-user`
  name holding a colon, and the twins print both as bare (`LispSymbol.framedClUserMember`: `_symEsc` drops
  the `CL-USER::` prefix, `_sym_esc_gc` skips it where the string table can hold such a name,
  `StringTable.holdsFramedClUserName`).
- The member princ and `symbol-name` answer is what follows the first colon and a second right behind it
  (`_lispToDisplayString`, `FUNC_PRINC_VAL`'s symbol arm, `LispSymbol.memberName`), so a member keeps its
  colons; both took what follows the LAST colon until 2026-11-06.
- An element prints by the conversion of the whole, at any depth: `(princ (list :eof))` is `(EOF)`,
  `(prin1 (list :eof))` is `(:EOF)`, in the raw renderers and in both walks. 861 keyword names (61 chosen,
  800 random over the reader's special characters) in a list, a dotted tail and a vector are SBCL 2.2.9's
  text on all four (2026-12-24). ci-spec `prin1-princ-terpri` (the walks, on the compile paths) and
  `a-format-of-tilde-a-under-a-package-spells-no-qualifier` (the raw conversions).
- `%print-case-fold` converts only what stands ahead of the first `|`: the escaped member is never
  recased (`|Foo|` under `:downcase`, `pkg::|1E5|`). Until 2026-11-05 it folded the whole text.
- Non-constituent set (space, tab, newline, CR, form feed, `(`, `)`, `'`, `"`, `;`, `,`, `` ` ``,
  `|`, `\`, `#` anywhere as SBCL escapes it (`|A#B|`), Backspace, Rubout -- the last three what the
  readers refuse bare, [read-load-streams.md](read-load-streams.md)) is enumerated identically in
  `LispSymbol.isBareConstituent`, `buildSymEscBody` and `SYM_ESC_FORBIDDEN` — change one, change
  all three. The colon is in the two compiled lists and in `LispSymbol.needsEscape` beside
  `isBareConstituent` (a constituent, but a package marker). Wasm tests the bytes below 64 as one
  `i64` mask (`SYM_ESC_LOW_MASK`) and the four above one by one: -154 B on every module printing a
  symbol (2026-12-08: 922 of 1,386 ci-spec and size-report programs, the Spring Worker 5,578,620 ->
  5,578,466 raw, 1,580,529 -> 1,580,460 gzip -9); a program that reads pays +58 to +157 B net for the
  refusals.
- `%symbol-home` (`symbol-package`) reads the package off `%prin1-to-string`'s text, so it follows the
  escaping rule: a text a bar opens is a bare name's (`|a:b|`), any other's first colon ends the
  qualifier, before whatever bars. An instance's type is never read off its tag's text
  (`%obj-type`, `.kb/instance-syntax.md`): the tag's bars are not the name's. A qualified tag's raw
  text is `%class-P::NAME`, the name in bars where it needs them, on all four (`LispSymbol.print`; the
  text a front end reads back differs, `.kb/ir-dump.md`).
- `LispVal.print()` is reused by ~100 tests as an AST-dump convenience.

## The package qualifier follows `*package*` accessibility
**Invariant:** `prin1` (and `print`, `prin1-to-string`, `write-to-string`, `~S`, escaping `write`)
spells a qualifier only when the symbol is NOT accessible in the current `*package*` (CLHS
22.1.3.3.1); `princ`/`~A` never spell one.

- **Interpreter trap (2026-11-01)**: the print-object renderer is ONE generated defun pair
  (`ensurePrintObjectRuntimeLoaded`), so a print in progress -- expanded for the `%print-cased`
  leaf because the package is not the pristine `cl-user` -- used to run the RAW leaf a print
  nested in its argument under a `*package*` rebound to `cl-user` had regenerated, and spelled
  every symbol qualified (contextl's `map-symbol` does exactly that with
  `with-standard-io-syntax`). Once generated for a control, the pair now keeps the
  `%print-cased` leaf, which takes the raw conversion itself under the defaults. ci-spec
  `print-object-nested`.
- Rides `%print-cased` as the seventh control: the `prin1` symbol leaf goes through
  `%pc-unqualified`, which parses the qualifier off the canonical `PKG:NAME` and asks
  `%symbol-print-bare-p`. Interpreter: LIVE registry (`PackageResolver.printsBare`,
  `resolveUnqualified` in quoted-data mode). Compile paths:
  `LispMacroExpander.expandSymbolPrintBareP` lowers onto a `SymbolPrintTable` baked from the
  resolver's FINAL registry (`PackageResolver.symbolPrintTable`, in both `Ctx`s beside
  `packageTable`).
- Table = rule + corrections. Rule: home is `(%princ-to-string *package*)`, or the current package
  uses the home and the colon is single (a package that uses nothing but `cl` has no row). Divergences
  for symbols OCCURRING in the program (in quoted data alone, where it can print no name it does not
  spell) bake per package into `extra` (`:import-from`, re-export, late
  `export`) and `excluded` (`:shadow`, an earlier used package exporting the same name, `unexport`); a
  run-time intern of a computed name follows the rule alone (pin
  `internIntoAMissingPackageSignalsACatchablePackageError`). A bare spelling has its own lists, below.
- **A name a string literal spells is one the program spells** (2026-12-29). `HeldText.names` hands the table every
  symbol of a text `read-from-string` or an evaluator of `uiop`'s is given (in quoted data too) and the literal name
  of an `intern` or a `find-symbol`; the table reads each in every package that can be current there, as the run-time
  reader does, and corrects the rule for what it finds.
  - Not quoted into the program instead: the pruner, the `do-symbols` and `find-symbol` tables and every other gate
    would see the datum.
  - A package a top-level `in-package` leaves for good (`CurrentPackageScan.leftAt`) neither reads nor prints what
    stands behind, so a program in a package of its own is not charged for `cl-user`'s symbols (eight names, 493 bytes
    raw), nor for those of its other packages.
  - P1 raw / `gzip -9`, JVM class: `(eval (read-from-string "(print '(own out car cl-user::mine))"))` under a package
    importing `out` 189,936 / 66,047, 450,171 -> 190,198 / 66,157, 450,350; without the `eval` 45,276 / 23,371,
    83,178 -> 45,509 / 23,469, 83,523. Five of 1,497 ci-spec programs grow, by 40 to 165 bytes raw. Byte-identical:
    what prints in `cl-user` alone, hello-clack, hello-ningle, httpbin, spring-di and the other examples.
  - Pinned by standalone ci-spec `eval-names-what-the-text-the-program-holds-spells`, `CurrentPackageScanTest`,
    `PackageResolverTest#symbolPrintTableCarriesTheCorrectionsForTheSymbolsTheProgramSpells`.
- Gate: `LispMacroExpander.printsUnderAPackage` — a top-level `in-package` leaving `cl-user`, the row of an
  evaluated one (it quotes `%in-package-run`, whose definition, spliced behind the gate, assigns the variable), or
  any other mention of `*package*`. The prelude pulls the renderer for such a program (which
  `compiler/PackagePrinter` drops again, below) only when a
  `prin1`-style conversion is in reach from the surface (`reachesPrin1FromTheSurface`). **Keying
  the route on the renderer being DEFINED matters:** a program the splice passed over must keep raw
  spellings, not call an absent renderer. Interpreter: `printControlsInEffect` is true outside
  pristine `cl-user` (`PackageResolver.currentPackageIsPristineClUser`); `princ` always takes the
  raw conversion. A program that stays in a `cl-user` it has not widened is byte-identical.
- **A program with no printer control needs no walk: the raw `prin1` asks** (2026-12-28).
  `compiler/PackagePrinter` (both backends, right after `resolveProgram`) drops the spliced walk and defines what
  the symbol escape of the raw `prin1` calls (`buildSymEscBody`, `buildSymEscGcBody`):
  - *In packages of its own*: `%pc-package` holds the value of `*package*` while a printing operator converts,
    nil otherwise. The escape compares the qualifier with that name itself, so a package that uses `cl` alone
    and prints its own symbols has no function more. `%pc-bare-p (symbol own [qualifier])` is the use lists and
    the corrections of the table above, `%pc-prefix (symbol)` its bare half (a string to put in front), each
    defined where the table says anything; 8 items or fewer are compared one by one, more are looked up.
  - *In a `cl-user` it has widened* (`use-package`, the one a Gray stream name makes included, `import`,
    `shadowing-import`, `shadow`), a mention of
    `*package*` beside it or not: what `cl-user` reads is known when it compiles, so `%pc-asking` is a flag and
    `%pc-bare-p` the whole answer (`PackageResolver.widenedClUser`: the printable symbols that print bare, where
    they are 8 at most and the program can print no other name; else the rule and the corrections for that one
    package). With a printer control the walk's `%symbol-print-bare-p` is lowered onto the same function, and the
    raw `prin1` is as ever. A form ahead of the widening that can print, itself or through a function its value
    reaches, makes the answer wait for it (`%pc-widened`).
  - **The walk stays** for a printer control or the readable half (`walksForAPrinterControl`), and where the raw
    `prin1` would have to convert or writes a name it does not ask about: a package made at run time, a
    package-local nickname (the qualifier's own text), a package that reads no `cl`, or another `nil`, `t`,
    `stream`, `readtable` or `random-state`, and one not named in upper case that a computed value can make
    current. Linked classes keep it too (`JvmLinkage`: a class would have to agree with its host).
  - **The raw text is a symbol's identity** (`%symbol-home`, `%operator-named-p`) and what the implementation's
    own reports spell, the interpreter's too (`CAR: The value LIB:FOO is not of type LIST`). So the functions
    answer only while the variable is on, and a printing operator alone turns it on: on wasm around its own
    conversion (`WasmPrintCompiler.emitConversion`; nothing the program wrote runs in there), elsewhere in a
    `%print-cased` of two arms, on the JVM by a `let`, as another thread may ask a `symbol-package` meanwhile.
    The array printers turn it off through `%pc-ask` (a rank other than 1 keeps the qualifiers).
  - The gate is not `printsUnderAPackage`: a library definition's own mention of `*package*` (the prelude's
    `shadowing-import`) splices no walk and makes nothing but `cl-user` current
    (`CurrentPackageScan.leavesClUser`).
  - **Trap (wasm): `_prin1_to_str` and `_princ_to_str` are not re-entrant** (one capture flag, one cursor): what
    the raw `prin1` calls must convert nothing, so no `%prin1-to-string`, no computed `%symbol-name`, no
    `string=` of a symbol. A `string=` of two strings and an `eq` of symbols are safe, a type name read off a
    layout included (one string id).
  - The registry read is the final one, as the table's is: an `unuse-package` or `unintern` further down is not
    told apart.
  - Unchanged: a program that stays in a `cl-user` as it was, prints no symbol `cl-user` has come to read or
    reaches no `prin1`. A symbol made at run time and spelled nowhere that a BUILT-IN used package exports for
    another (`uiop`'s, whose homes are `UIOP/OS` and the like) keeps its qualifier: too many to list.
  - P1 raw / `gzip -9`: `(in-package :app) (print (list 'foo (car '(bar))))` 11,109 / 5,007 -> 2,423 / 1,343 (in
    `cl-user` 2,230 / 1,240); `(use-package :lib) (print 'foo)` 1,509 / 942 (1,438 / 900 with the qualifier
    left), with `(print *package*)` 8,169 / 4,071 -> 1,596 / 997. Workers: hello-clack 164,617 / 92,506 ->
    163,032 / 91,649, hello-tiny-routes 172,247 / 97,042 -> 170,845 / 96,463, httpbin-clack 169,785 / 95,297 ->
    168,310 / 94,435, httpbin-tiny-routes 186,039 / 104,085 -> 184,840 / 103,433, btc-ticker 168,793 / 94,596 ->
    167,393 / 93,819, dog-relay 177,049 / 99,583 -> 175,551 / 98,888; `examples/net/hello-clack.lisp` as a
    component 552,938 / 177,262 -> 547,766 / 175,129; the size report's `zlib` 87,242 / 34,053 -> 82,267 /
    32,585. hello-ningle and httpbin-ningle (they print readably), httpbin, spring-di and the Java, Clojure and
    Scheme examples measured: byte-identical.
  - 330 ci-spec cases compiled one by one (every standalone one, every one that names a package, each 12th of
    the rest): 57 are 24 to 17,448 bytes smaller, one is 18 bigger, whose first line printed `FOO` for
    `CI-UP-W:FOO` (a function the value of a `defvar` ahead of the `use-package` calls prints it).
  - Pinned by the standalone ci-spec cases `a-program-in-a-package-of-its-own-prints-by-what-the-package-reads`,
    `a-program-in-a-package-it-computes-prints-by-what-the-package-reads`,
    `a-cl-user-that-uses-a-package-prints-its-symbols-bare` and
    `a-cl-user-that-uses-a-package-prints-its-symbols-bare-under-a-printer-control` (the corpus always names a
    control), `LonePackageOperationFixture`,
    `CurrentPackageScanTest#aProgramThatPrintsByItsPackagesAloneIsToldWhatPrintsBareAndHasNoWalk`.
- Two bugs found alongside: a computed `(string x)` went through the routed `%princ-piece` on both
  compile paths, so `(string 'foo)` under `:downcase` answered `"foo"` —
  the computed coercion (`JvmSymbolApiCompiler`/`WasmSymbolApiCompiler.compileString`) takes the
  raw conversion; and a `write-to-string` keyword
  that was a program's ONLY binding of a printer variable failed the JVM compile because
  `SpecialVarCollector` never saw the Pass-2 `let`, which it now walks.
- **An instance's type name is a symbol under `prin1`**: `#<K>`, `#S(K :A 1)` in `K`'s package, `#<PKG::K>`
  outside it, as SBCL prints them (no `{address}`; a raw `#<NAME :SLOT value>` otherwise). The walk prints the type symbol of whatever has
  a print frame (`%pc-instance`), so an imported class, structure or condition drops its qualifier on all four
  (2026-12-28). `%pc-instance-text` is left for the others: it takes the name off the raw text, a STRING, which
  the compile paths' correction lists, of symbols, never hold. prove's own suite matches `#<MY-CONDITION`
  against this.
  ci-spec `instance-type-name-follows-the-current-package`.
- A qualifier it keeps is the current package's nickname for the home when it has one (`%pc-qualifier`,
  `.kb/packages.md`, "Package-local nicknames").
- **A bare spelling gets a qualifier where the package reads that name as another symbol** (i30,
  2026-11-04, SBCL 2.2.9 checked): `COMMON-LISP:CAR` under a package using no `cl` or shadowing `car`,
  `COMMON-LISP-USER::FOO` outside `cl-user`. Two different symbols no longer print alike. The names are
  the standard's, not this implementation's `cl`/`cl-user`, and `package-name` and `package-nicknames`
  answer them too (`.kb/packages.md`, "Nicknames"). `%pc-unqualified` asks `%symbol-print-prefix`;
  the prefix goes through `%pc-qualifier`, so a local nickname of `cl` prints `C:CAR`.
  Interpreter: `PackageResolver.bareSymbolPrefix`, `printsBare`'s bare arm, the same resolution question.
  `nil`, `t` and the names `cl` exports without implementing are no `isClSymbol` names: the bare arm
  answers them for a package using `cl`, so `cl:function-keywords` prints bare there although a read of
  `function-keywords` is the package's own (`.kb/packages.md`, "The `cl` external list").
- The compile path's half of the table (lowered by `LispMacroExpander.expandSymbolPrintPrefix`) is rule +
  corrections like the qualified half, both for the packages the program can make current alone.
  Rule: a name in `clUserSymbols` is qualified outside `cl-user`; any other prints bare under
  `clPackages`, and a standard name is qualified under the rest, the eight lambda-list keywords and
  `quote` excepted (`PackageRegistry.isClLambdaListKeyword`) but under `KEYWORD`. Corrections
  (`bareExtra`, `bareExcluded`) are asked of `printsBare` for the names that can differ: what the program
  can print, a standard name the package imports or shadows, and every standard name for a package using
  no `cl` with a non-empty use list.
  - `clUserSymbols` holds what the printer can meet: bare names in QUOTED data, those a string literal spells
    (above) and the names of `defstruct`/`defclass`/`define-condition`, as strings compared by `string=`. A datum an
    `eq`, `eql`, `equal`, `typep` or `%obj-is` compares with is left out where the program can print no name it does
    not spell. A walk of every position
    was not taken: a spliced prelude's
    local variables are bare `cl-user` symbols too, and they would all travel. A `CL_INTERNALS` name is left out
    (it prints bare): source read under any package spells it so.
  - `clPackages` is by majority: a package re-exporting most standard names (`closer-common-lisp`,
    `clim-lisp`) reads as `cl`, and what it misses is `bareExcluded`.
  - **The packages that can be current** (`compiler/CurrentPackageScan`): those the literal values of
    `*package*` name, or every one where it gets a value any other way (a computed one, a parameter,
    its name in quoted data). An occurrence the scan does not know is such a way. `KEYWORD`, in no
    registry, is one where a literal value names it, or beside a computed value where the program holds a
    folded `(find-package :keyword)` as a value, or gives an operator `:keyword` and calls `find-package`
    on a computed name. `(intern x :keyword)` and `(eq p (find-package :keyword))` change no byte.
    Beside a computed value every package stays, spelled by the program or not: `find-package` of read text,
    `list-all-packages` and `symbol-package` answer any. Without the unspelled built-in ones a small program
    is some 120 bytes smaller, and no measured Worker computes one (2026-12-28).
  - **An evaluated `in-package`** makes the package it names current (`CurrentPackageScan.directives`: of the
    program's data, and of held text, for which `EvalReferences` quotes them, with a `prin1` where the text
    prints); one apart from a literal name, as `(list 'in-package x)` spells it, every package. The definition of
    `%in-package-run` is not scanned: its computed value would mean every package always.
    2026-12-29, P1 raw / `gzip -9`, JVM class, a program that prints after one (before, as under `cl-user`):
    `(eval '(in-package :app))` 156,562 / 49,830, 308,807 -> 157,084 / 50,066, 309,664; as text 190,938 / 66,307,
    451,269 -> 191,456 / 66,739, 452,132; of `:uiop`, which reads no `cl`, so the walk stays, 157,149 / 50,129,
    309,866 -> 188,406 / 64,002, 334,870; an `in-package` in data `eval` is not handed 156,140 / 49,572 ->
    156,529 / 49,860. The 81 ci-spec programs that spell `in-package`, the examples and the Workers: byte-identical.
    Not taken: no table where the program defines no package an evaluated form could make current. On P1 it takes
    797 to 1,063 bytes raw off 3 of 1,498 ci-spec programs and nothing off an example or a Worker; one class of the
    three grows by 5,013 (62 prints inline, each keeping its local slot in every later frame).
  - **A form the program evaluates** gives `*package*` a value by spelling it, in the program's data or in the
    names `EvalReferences` quotes (`.kb/eval-runtime.md`), which is such an occurrence. That pass does not count
    what a `compile` or a quoted `eval` or `load` reads, so those mean every package too. The rest is a form a
    spliced system reads and evaluates (`clack::%load-file`): the packages the program defines stay
    (`CurrentPackages.evaluated`), a built-in one goes unless a value names it. That the program spells its
    name elsewhere says nothing of a form it does not hold; kept for that, hello-clack is 217 bytes bigger.
    2026-12-28, raw / `gzip -9`: hello-clack 163,033 / 91,648 -> 161,781 / 90,806, hello-ningle
    615,172 / 298,399 -> 614,479 / 297,857; six other clack programs 1.1 to 1.4 KB raw smaller.
  - **`%standard-name-p`** (`injectPrintStandardNames`, a 7.4 K table) is there only where such a package
    uses no `cl` AND the program can print a name no quoted datum spells: `intern`, a run-time read, or an
    operator that hands out names the implementation chose (`CurrentPackageScan.ANSWERS_NAMES`: a
    condition, a class, an element type). There every name is told `cl`'s or `cl-user`'s, under a package
    using `cl` too. Every other program carries the standard names it spells.
  - Before (a table over every registered package) and after, 2026-12-24, one `print`, P1 raw / `gzip -9`,
    JVM class: under a package using `cl` 15,257 / 6,431, 52,843 -> 9,263 / 4,211, 41,311; under one using
    none 29,533 / 14,414, 64,444 -> 10,654 / 4,765, 44,046; under `KEYWORD` 19,018 / 7,460, 53,157 ->
    14,500 / 5,858, 44,537. A computed `intern` under `KEYWORD` brings the names table, the one shape that
    grows: 16,629 / 7,132 -> 26,149 / 13,316. `examples/net/hello-clack.lisp` as a Worker 612,735 /
    258,996 -> 611,233 / 257,999.
  - **A package made at run time** is asked of its entry (`%runtime-package-reads-p`): its members, then the
    externals of what it uses. A program that makes one tells every name `cl`'s or `cl-user`'s by `cl`'s
    externals, as with `%standard-name-p`: a table lookup (`.kb/packages.md`, "Runtime tier").
- **What a compile path still prints bare:** a `cl-user` symbol of a computed name, or of a text that is computed or
  comes from a stream, that the program spells nowhere, under a package using `cl` in a program with neither
  `%standard-name-p` nor a package made at run time. Its name is all there is, and no intern table says it was
  `cl-user`'s. And a standard symbol
  under a `KEYWORD` that only `symbol-package` or a computed string names. The interpreter's answer is
  exact. `'nil` read under a package using no `cl` is `cl`'s `nil` on every backend (the reader folds it
  ahead of the resolver), so it prints `COMMON-LISP:NIL` where SBCL prints the package's own `NIL`.
  An imported one keeps its qualifier there (`LIB:OUT`): the symbols a program imports are too many to list for a
  text nobody has seen.
- **What a compile path still prints qualified:** under a built-in package that only a form a spliced system
  reads makes current, a symbol the package inherits, imports or re-exports
  (`UIOP/IMAGE:PRINT-CONDITION-BACKTRACE` under `UIOP`). It reads back as the same symbol.
- **`print-unreadable-object :type t` follows the package**: `%pc-type-name` lowers, where a control can
  be in effect (`Ctx.printControls`, the interpreter's `printControlsInEffect`), to `%print-cased` of the
  type, so a `cl-user` class prints `#<COMMON-LISP-USER::HF-C>` under another package, a class of the
  current package `#<D>` and a pathname `#<PATHNAME>` under every one using `cl`, as SBCL prints them.
  Elsewhere it is the raw conversion. An array's type is a list there: `*print-length*` abbreviates it
  where SBCL writes it whole, and `*print-base*` reaches its numbers on both.
- **A printed qualifier reads back:** the compiled run-time readers drop `CL`, `COMMON-LISP`, `CL-USER`
  and `COMMON-LISP-USER` qualifiers at the token (`JvmReadRuntimeBuilder.buildClassify`,
  `WasmReadRuntimeBuilder.emitDropStandardQualifier`), one colon or two. Until then `(read-from-string
  "cl:car")` was a symbol `CL:CAR` that was not `eq` to `car`.
- `type-of` answers an instance's type under any package as the symbol the type was defined by: the
  layout's (`%obj-type`), interned by nothing at run time. On wasm it is the literal's `(name, len)` string,
  so it is `eq` to the name the program spells and to an `intern` of it.
- Pinned by ci-spec `a-bare-symbol-prints-qualified-where-the-package-reads-another`, standalone
  `eval-reaches-what-a-macro-expands-to` (an evaluated `in-package`: a case where nothing else spells the variable),
  `PackageResolverTest#{aBareSymbolPrintsTheQualifierOfItsHomeWhereThePackageReadsAnother,symbolPrintTableCarriesTheCorrectionsForTheSymbolsTheProgramSpells}`,
  `CurrentPackageScanTest`.

## A cyclic value prints finitely instead of overflowing the stack
**Invariant: no default renderer runs without bound on a cycle.** One mechanism
(`RenderCycleGuard`), two disciplines:

- Render path + depth cap: an instance, cons chain or array (general OR packed) opens ONE frame. A
  value already on the current path prints `#` in both escape modes, as does a frame opening past
  **256** (`RenderCycleGuard.MAX_RENDER_DEPTH`). The check is IDENTITY along the current path — not
  equality, not "rendered before" — so every finite rendering under 256 frames is byte-identical to
  before.
- Floyd over the cdr chain: a cdr cycle is an OutOfMemoryError, not a StackOverflowError, so the
  path guard cannot see it. The chain is walked ITERATIVELY with the cycle detected up front; the
  SECOND arrival at the cycle-start cell prints as the improper tail `" . #"` — `(1 . #)` for
  `(setf (cdr x) x)`.

Four implementations: interpreter `RenderCycleGuard` (ThreadLocal path array) from
`LispInstance.render`, `LispCons.render` (+ `cycleStart`), `LispArray.render`,
`LispFloatArray`/`LispIntVector.print`; JVM `_renderPath`/`_renderDepth` statics in EVERY class
(`JvmRuntimeBuilder.emitRenderGuardEnter`/`ExitAndReturn` + the Floyd prewalk in
`buildConsToStringBody`); both WASM backends two module globals after the hash/equalp counters,
unconditional; and the two Lisp walks, which thread path and depth as arguments and pre-scan with
Floyd (`%pos-chain-stop`/`%pc-chain-stop`), same text byte for byte, on a path SEPARATE from the
raw renderers' — so only a mixed nest past 256 frames renders differently routed vs unrouted.

The guard is unconditional; every artifact pays a small fixed size. It sits UNDER the
`print-object` route. `*print-circle*` proper (`#1=`/`#1#`) is unimplemented — the finite `#`
cutoff is deliberately label-free.

## The layout of a logical block
**Invariant: a logical block's lines break when the OUTERMOST block ends, decided by one Lisp
engine (`eval/pretty-printer.lisp`, `PrettyPrinterLibrary`) on all four backends; where CLHS leaves
a choice the answer is SBCL 2.2.9's, measured.**

- **Mechanism.** A block opened on a stream that is no pretty stream writes into a fresh string output
  stream, the pretty stream; the special `%pp-streams` (`PRINTER_MODE_VARS`, seeded on the interpreter)
  holds those of the blocks in progress, bound by the expansion (`expandPprintLogicalBlock`, which also
  binds the stream symbol; nil is `*standard-output*`, t `*terminal-io*`). A nested block on the same
  stream writes into it. The operators write markers: noncharacters U+FDD0..U+FDDF, a number as one
  private-use character (U+EC00 +- 3000). `%pp-end` of the outermost block lays the text out and writes
  it to the target. The body runs to its end first: a non-local exit out of the outermost block loses
  its text. The block's stream variable is read through `(%check-stream s 'pprint-logical-block t)`, and
  `pprint-fill`/`pprint-linear`/`pprint-tabular` check theirs as their own operator before the block: a
  closed stream (or one that is no character output stream) signals before the body runs, the closed one
  a `stream-error` on all four rather than a trap in `%pp-column` (2026-12-26). `pprint-newline`,
  `pprint-indent` and `pprint-tab` on a closed stream answer nil, as SBCL 2.2.9 does. The block's
  `%check-stream` site exists only in its expansion, so the compile paths inject `%check-stream-runtime`
  on `LispMacroExpander.programCallsPprintLogicalBlock` and wasm adds its operator row there.
- **Decisions** (CLHS 22.2.1.1, the boundaries fixed by fuzzing against SBCL): a block's SECTION runs
  from its start to the next newline at its own or a lesser depth. Linear breaks iff its block's section
  cannot be printed on one line (a mandatory or literal newline in it, or its flat end from the block's
  start column past the margin); fill iff the section after it does not fit on the rest of the line, a
  break happened since the block's last newline, or miser style and the block's section cannot fit;
  miser iff miser style and that; mandatory and a literal newline always. Miser style: the block's
  first column within `*print-miser-width*` of the margin (indentation then ignored). Blanks before a
  conditional break are dropped; the next line gets the per-line prefixes of the OPEN blocks at their
  start columns, then (not after a literal newline) the indentation. Past `*print-lines*`: ` ..` and
  the open suffixes. Margin nil = 80; `*print-miser-width*` defaults to nil, as SBCL's.
- **Tabs**: a section tab measures from its block's first column or the column of the block's last
  newline, broken or not; a tab's blanks count in a fit decision only once printable text follows.
- **Fuzz** (2026-12-05, against SBCL in SBCL, random block trees, margins 4..39, miser nil/0..20, lines
  nil/1..5, start column 0..12): without tabs 0 differences in 56,000 trees, indentation and literal
  newlines included; with tabs 45 and 34 of 6,000, all where SBCL's XP measures a section
  tab after a closed nested block from that block's start while the line fits, or counts tab blanks in
  an overflow -- no CLHS basis, not copied. SBCL also prints the per-line prefix of an ENDED block on a
  later line of an enclosing one (up to 3 per 1,000 trees, ahead of a `*print-lines*` ` ..` too); CLHS
  gives a prefix to the lines in the block, so only those get one here.
- **The target's column**: a string output stream's own (`%pp-column` takes its text and writes it
  back: O(length) per outermost block), any other stream 0 -- CLHS 22.2.1.5's left margin where the
  column cannot be determined. Re-evaluate with a column on standard output and files: `%pp-column`
  is the one place that asks.
- The renderer's `~&` in a block (or after a laid-out one) is a fresh-line marker the layout resolves:
  a newline unless the line is empty, so `~<a~:@_~&b~:>` is `"a\nb"` where SBCL's queue still sees the
  `a` and prints `"a\n\nb"`. The `fresh-line` function on a pretty stream answers from the buffer's last
  character.
- Not consulted: `*print-level*` (SBCL prints `#` for a block deeper than it), `*print-circle*`; a list
  `write` prints inside a block is flat text (SBCL lays it out as a nested block).
- **Gate**: `PrettyPrinterLibrary.process` splices the whole file after the prelude where the program
  names one of its definitions (the prelude's `pprint-newline` family does), spells
  `pprint-logical-block`, or a string literal spells `~_`, `~I`, `~:T` or `~:>`
  (`FormatRenderer.spellsPrettyDirective`); the renderer takes its real pretty arms exactly where
  `%pp-layout` is defined (`FormatRenderer.definesPrettyLayout`). Interpreter: loaded on the first
  `%PP-` resolution. Anything else is byte-identical.
- **Cost** (2026-12-05, P1 / JVM class): one block +32 KB / +49 KB; `pprint-fill` (brings `write`) 73 KB /
  117 KB in all; a `format` `~<...~:>` +26 KB / +42 KB over the renderer. Kept down by: no
  `parse-integer` (it flips the multiple-value channel for the WHOLE program: `pprint-fill` was 236 KB on
  the JVM), `%string-stream-piece` for the engine's own buffers (`get-output-stream-string` expands a
  checked capture per site), integer declarations (-7 KB P1). **Trap:** those declare columns and
  indices within +-10^9, which a backend trusts; `%pp-layout` clamps the margin there, as a program may
  set `most-positive-fixnum` (the ci-spec SBCL driver does). A program that prints no block to a stream
  it names is byte-identical: hello-clack Worker 346,552 / 174,773 raw / gzip -9 and httpbin 74,096 /
  38,313 unchanged (2026-12-26).

**The ordinary printing operators do NOT consult `*print-pprint-dispatch*`.** `princ`/`prin1`/
`print`/`~A`/`~S` are a per-backend primitive on the hottest path; the one hook above them,
`%print-object-str` (`.kb/clos.md`), is gated on the program defining a method. A dispatch entry
fires only where the program calls the entry function itself, as esrap does. The same seam is what a
list printed inside a block would need to become a nested block.

**`char-name` answers nil for a graphic character**, which is CL; SBCL additionally returns the
Unicode NAME — the only difference between esrap's parse-error report here and on SBCL.
`name-char` (a prelude defun, 2026-10-31) inverts exactly what `char-name` answers, plus
`Linefeed`/`Nul`, so no Unicode name either: before it existed, cl-unicode's
`character-named` compiled `name-char` as an undefined `CL-UNICODE::NAME-CHAR`. ci-spec
`lite-builtins-residue`.

## The printer-control variables
`LispMacroExpander.PRINTER_MODE_VARS` is the single table: name -> global value. The interpreter
seeds it in `Environment.createGlobal` plus `LispEvaluator`'s special-variable set (they are BOUND,
not merely read). Compile paths get a top-level `(defvar name value)` from `injectMvSpillGlobal`
per variable the program MENTIONS — run after `expandTopLevelDefinitions`; "mentions" includes a
`write-to-string` keyword binding it (`LispMacroExpander.mentionsPrinterVariable`).

| variable | value | honored? |
| --- | --- | --- |
| `*print-escape*` | `t` | yes — picks prin1 vs princ; the `print-object` route binds it |
| `*print-readably*` | `nil` | yes — forces escaping, overrides length/level/gensym, signals `print-not-readable` (below) |
| `*print-pretty*` | `t` | yes — gates the conditional newlines, indentations and tabs |
| `*print-circle*` | `nil` | no labels — the guard prints a cycle as `#`/`" . #"` |
| `*print-right-margin*` / `*print-miser-width*` / `*print-lines*` | `nil` | yes -- a logical block's layout (margin nil = 80) |
| `*print-length*` / `*print-level*` | `nil` | yes |
| `*print-base*` | `10` | yes — integers and ratios re-spelled |
| `*print-radix*` | `nil` | yes — `#x`/`#b`/`#o`/`#Nr`/trailing `.` |
| `*print-case*` | `:upcase` | yes |
| `*print-gensym*` | `t` | yes — nil drops `#:` under prin1 |
| `*print-array*` | `t` | the value IS the behavior |
| `*print-pprint-dispatch*` | a fresh empty table | entries and lookup, but see above |

Every default is what the printer ACTUALLY does, so a program that only READS one sees the truth;
binding an inert one to a non-default value is what has no effect. The four standard STREAM
variables (`*trace-output*`, `*debug-io*`, `*query-io*`, `*terminal-io*`) ride the same table with
the `t` designator — esrap's rule tracing formats to `*trace-output*`
from inside a closure, and a captured free variable must be a declared global.
`*read-eval*`, `*read-suppress*`, `*read-base*` and `*read-default-float-format*` ride it too, each
special on all four since 2026-11-05 (the float format was a `setq`-seeded global, so a `let` of it
was lexical, and `*read-base*` did not exist).

## `with-standard-io-syntax`
**Invariant: the body sees CLHS 23.1.2's table on all four backends** (2026-11-05, SBCL 2.2.9 agrees on
ci-spec `with-standard-io-syntax-binds-the-standard-table`; quri's `*print-base*` pins made
`quri-test` `All 6 files passed`).

- One table, `LispMacroExpander.STANDARD_IO_VALUES`: only `*print-pretty*` nil, `*print-readably*` t,
  `*read-default-float-format*` `single-float` and a fresh `*readtable*` differ from the globals.
- The interpreter's `let` binds all of it. **A compile arm binds only the program's specials**
  (`expandWithStandardIoSyntax(cons, ctx.specialVars)`): a name nothing mentions has no defvar and
  nothing reads it, the printer included, so a program naming no control variable keeps its
  `(let ((*package* :cl-user)) ...)`, its bytes and no case-fold tables. The renderer naming
  `*print-readably*` is a mention, so a routed program binds it.
- `*print-readably*` on: `prin1` ignores `*print-length*`/`*print-level*` and keeps `#:`
  (`%print-cased`, `%print-object-str` as a binding at the entry, not a test in each walk); `princ`
  binds it nil around a `print-object` method (`printObjectCall`, for a program naming the variable);
  `write`, a `write-to-string` keyword and a one-argument `write-to-string`
  (`expandWriteToStringConversion`; `(let ((*print-escape* nil)) (write-to-string "a"))` printed
  the quotes until then) take `prin1` when it or `*print-escape*` is on.
- Inert under it: `*read-default-float-format*` (`1.5d0` prints `1.5`, SBCL `1.5d0`).

## `print-not-readable`
**Invariant: under `*print-readably*` and `prin1`, a value with no readable syntax signals, at any depth, on
all four** (2026-11-05, SBCL 2.2.9 agrees on ci-spec `print-readably-signals-print-not-readable` but for the
spelling of a table with entries). Consumer: serapeum's `same-literal-p`, where any two lambdas answered true.

- **Where it signals.** `%pc-readable-leaf` (the walk's leaf: raw text starting `#<`),
  `%pc-readable-instance` (a frame spelled `#<`, in `%pc-instance` and `%pos-instance`, before the method-less
  text is built) and `print-unreadable-object` (before its body, whichever way `*print-escape*` stands).
  `%pc-not-readable` is the one `error` call. A method on the value is asked first, as SBCL's is.
- **`%print-cased`'s raw arm stays the fast path**: `%pc-readable-raw` takes the raw text and walks only when it
  holds `#<` (a big list holding none pays no walk). A string's or a
  symbol's `#<` then comes back from the walk unchanged; a pathname's does not start the text.
- **A gate like `expandPrintCasedLeaf`'s.** `error` and the class reach `printsConditionReports` and
  `mayCreateInstance`, so only a program that can get there carries them: `printsReadably` is a mention of
  `*print-readably*`, `with-standard-io-syntax` or `:readably` outside the renderer and the `write` family, with an
  operator in `READABLE_SURFACE_OPERATORS` (the signalling ones are out: their message binds it nil). It selects
  the four roots (`%pc-not-readable` and the three above, `LispPreludeLibrary`, `LibraryDefunPruner`). The
  leaves `%pc-raw`, `%pc-leaf`, `%pc-instance-check` and `%pc-without-readably` lower on
  `ctx.functions.containsKey(%pc-not-readable)` (`expandPrintReadableLeaf`), so splice and lowering cannot
  disagree; off, the print is what it was. `usesPrintControls` counts the defun, which routes a program naming
  the variable alone without the case-fold tables (`mentionsPrintControlVariable` still gates those).
  Interpreter: `printControlsInEffect` is true while the variable is, and the leaves are functions calling the defuns.
- **Messages bind it nil** (`%pc-without-readably`): `error`, `warn`, `signal`, `cerror`, `assert`, `check-type` render
  under `princ`. Around `formatMessagePieces`, the object arm's
  `FormatRenderer.call`, a `warn`'s inlined report and the body of `%condition-report-str`, which covers a
  report printed by `~A` and an uncaught one. A handler still sees the variable as bound: only the text is wrapped.
  The let appears in Pass 2, so `SpecialVarCollector` counts the `%pc-not-readable` defun as a binding (a program
  may name the variable only in data; the JVM then refused the let, ci-spec `print-readably-named-only-in-data`).
  The readable roots are not `PULLED_SURFACE_ENTRIES`: `macro-function`'s table of standard names is no mention.
- **A hash table prints** as SBCL's does, `#.(MAKE-HASH-TABLE :TEST (QUOTE EQ))`, `:TEST` left out for `eql`, and
  signals under a nil `*read-eval*` (`%pc-readable-table`). With entries SBCL calls `SB-IMPL::%STUFF-HASH-TABLE`;
  here `#.(LET ((H ...)) (SETF (GETHASH (QUOTE k) H) (QUOTE v)) ... H)`, which reads on SBCL and on the interpreter
  (`.kb/reader-features.md`: compiled readers refuse `#.`). `:SIZE` is not kept. `(QUOTE EQ)` is SBCL's spelling under a
  nil `*print-pretty*`; it writes `'EQ` under `(let ((*print-readably* t)) ...)`.
- **An array of rank other than 1 is re-spelled** only when its raw text holds `#<` (`%pc-readable-rows`), so a
  method and a table in it apply; the raw renderer does not walk it. Elements and table entries go through
  `prin1-to-string`, the program's own route. A table or array holding itself signals (`%pc-readable-path`);
  SBCL does not finish.
- **Not signalled, by the value model**: a package is a keyword, readable text.
  **Signalled where SBCL prints**: a random state (`#S(RANDOM-STATE ...)` there). A cons cycle still prints `#`.

## Tests
`LispEvaluatorTest.evalWriteAndPprintDispatch`/`evalPprintLogicalBlock`/`evalPrintCase`/
`evalPrintLengthLevelGensymBaseAndRadix`/`evalWriteAndWriteToStringKeywords`/
`evalPrintDropsTheQualifierOfAnAccessibleSymbol`/`evalPrintOfACyclicConsIsFinite`;
`PackageResolverTest`; `JvmLispCompilerTest.compileAndRunPrintCase`/`compileAndRunPrintControls`/
`compileAndRunStringOfASymbolIsNotFoldedByPrintCase`/
`compileAndRunWriteToStringKeywordAloneBindsThePrinterVariable`/
`compileAndRunPrintOfACyclicConsIsFinite`; `WasmLispCompilerIntegrationTest.printCase`/
`printControls`/`printDropsTheQualifierOfAnAccessibleSymbol`/`printOfACyclicConsIsFinite` and
their component twins; ci-spec `print-case`, `print-length-level-gensym-base-radix`,
`symbol-print-accessibility`, `backquote-quoted-splice`, `print-cyclic-instance-graph`,
`print-cyclic-cons`, `esrap-enablement-language-group`, `pretty-printer-lays-out-logical-blocks` (the
layout on all four, SBCL's text), `stream-operators-refuse-a-closed-stream` (the block and the three
list printers on a closed stream); `EsrapE2eTest`, `RoveE2eTest`. The SBCL fuzz of the engine is no test:
rerun it by loading `pretty-printer.lisp` into SBCL beside a random block generator when the engine changes.
