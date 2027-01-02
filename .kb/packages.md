# Packages

Three built-in packages: `cl`, `cl-user` (default, uses `cl`; "The Gray stream names in cl-user" below),
`rontolisp` (does NOT use `cl`).
One read/compile-time pass, `PackageResolver` (root `am.ik.rontolisp`), runs before the evaluator
and both compilers and rewrites every form into a canonical shape. Two tiers: the read/compile-time
tier (built-ins plus every `defpackage` the COMPILE path resolves -- static, immutable at run time)
and the runtime tier (`make-package` products and every `defpackage` the INTERPRETER resolves -- a
live table on every backend; "Runtime tier" below).

**Canonical shape**: bare names for `cl`/`cl-user` symbols; `pkg:name` external, `pkg::name`
internal -- canonical forms re-resolve to themselves. `*package*` stays the bare cl variable, read at
RUN time. `(in-package P)` is consumed and replaced by `(setq *package* :P)`.

**A package's name is kept as written** (2026-12-28): `(defpackage "low" (:use :cl))` registers
`low`; `(in-package "low")`, `*package*`, `symbol-package`, `find-package` and the symbol spelling
`low::a` all carry `:|low|`/`low` on every backend, and `(find-package "LOW")` is nil (SBCL agrees).
The package value keyword is the canonical name verbatim (`KEYWORD` for the pseudo-package); the
built-in and seeded packages are uppercase already. Lookups are exact (the old lower-twin fallback of
`findGlobalPackageName`/`registeredPackageName` is gone). Census (2026-12-28): of 3,208 files under
`src/test/resources`, `examples`, `src/main/resources`, no library spells a package designator as a
string differing in case from another spelling of it; the only lowercase package string designator
is `"no-such-pkg"` (ci-spec). Keeping the name as written therefore splits nothing, so no library
needs upcasing; `make-package`/`rename-package` still upcase their names on all four (existing
runtime-tier rule, not changed). Pinned by ci-spec
`a-package-named-in-lower-case-keeps-its-spelling`.

`LispEvaluator.evalTopLevel` takes a literal `progn`/`eval-when` holding an `in-package` member by
member (`membersAroundInPackage`), so later members resolve in the selected package, as on the
compile paths (SBCL reads the whole form first).

Hard errors (`LispPackageException`): a single-colon reference to a non-external member, an unknown
package. Adding a package is a registry change, not a resolver change; the registry is
per-resolver-instance and the backends only see canonical strings, so no per-backend codegen exists.

## A package that does not read a standard name as `cl`'s
**`car` in a package that does not use `cl` and inherits no symbol of that name is that package's
own symbol, in every position** (`resolveUnqualified`, ANSI). Keeping an error for "code positions"
was rejected: the resolver runs ahead of the macro expansion that tells a call from a binding, a
`case` key or a slot, and a reference ahead of the package's own `(defun car ...)` is legal. LOOP
compares keywords by name (`loopKeyword`), as CL does. Pinned by ci-spec
`a-standard-name-read-in-a-package-using-no-cl-is-its-own` (SBCL agrees),
`PackageResolverTest#aStandardNameReadInAPackageUsingNoClIsItsOwnWhereverItStands`.

**The report keeps the advice.** `PackageRegistry.standardNameAdvice` answers ` (use CL:CAR)` for an
internal `PKG::CAR` of an implemented `cl` name (not for an exported one). Appended by
`CompileWarnings.warnUndefinedFunction` and the free-variable refusals; the interpreter prints it
under an uncaught report and at the REPL (`LispEvalException.advice`, `UncaughtReport.adviceLine`).
The condition's text is untouched: the JVM landing pad recovers the class from it and `princ` is
pinned across backends. Exception: a misspelled `let` inside a `lambda` reports `Cannot capture
variable: NOCL::X` (`FreeVarAnalyzer` walks it as a call). Pinned by
`RontoLispCliStreamsTest#{aReferenceToAnUndefinedFunctionWarnsAtTheReferenceOnEveryBackend,anUndefinedStandardNameIsReportedWithTheSpellingToUse}`.

Consequences that must hold:
- `resolveFunction`'s last resort (a shared image function spelled from another package) never
  answers a name `cl` owns.
- **`eval` and `compile` re-read their datum** in the current package; a canonical bare `CAR` is not
  re-readable under a package that uses no `cl`, so `PackageResolver.resolveDatum` leaves a bare
  symbol alone and still takes directives (a bare `while` re-reads: a definition may claim it).
  `PackageResolverTest#aDatumKeepsItsBareSymbolsAndItsDirectivesTakeEffect`.
- **Raw-spelling gates must accept `cl:defmacro`** etc. (the only spelling such a package has):
  `UserMacroExpander.expand`'s gate, `flattenTopLevel`, `LoadInliner`'s `load`/`require`/`provide`,
  the load-context gate all ask `LispMacroExpander.clOperatorSpelling`.
  `UserMacroExpanderTest#aDefinitionSpelledClActivatesThePass`.
- **What the macro pass emits is re-read by the backend's resolver**: folded `deftype`s, deftype
  instances and both macro tables go through `requalifyShadowedClNames`; the load-context `setq` is
  spelled `cl:`. `UserMacroExpanderTest#aMacrosFormsSpelledClAreExpandedAndEmittedForTheCompilersRead`.
- **A pass after the resolver that writes operators into source forms** uses the reader's own
  symbols (`ReaderSymbols`, left alone by identity, like backquote's): Gray streams' `format`
  rewrite ([gray-streams.md](gray-streams.md)), the `make-load-form` substitution
  ([make-load-form.md](make-load-form.md)).
- **A test for a standard function the program defines matches the canonical name**
  (`LispMacroExpander.definesFunction`): a package's own `compile` must not drop `cl:compile`.
  ci-spec `a-package-of-its-own-compile-keeps-cls`.

**`quote` is no exception**: the token is the package's own, `(quote x)` in form position included
(SBCL 2.2.9), and `cl`'s is what `'x` and a backquote hold, the reader's symbol. So a pass ahead of the
resolver writes `ReaderSymbols.QUOTE`, never a new symbol of that name, and one that tells a quote by
its head's member name asks `LispNames.isQuote(LispSymbol)`, bare or `cl:`-qualified: `P::QUOTE` is a
call. `in-package` and `defpackage` do go by member name: a bare `(in-package :x)` works there, where
SBCL calls an undefined function. A package function (`export`, `shadow`) does not: "Directives
consumed at read/compile time".

## T and NIL in a package that does not read them as cl's
**A bare `t`/`nil` token reads as any other name does**: `cl`'s constant where `cl`'s symbol is
accessible (uses `cl` without shadowing/importing another, imports `cl`'s, or uses a package
re-exporting it), else the package's own or a used package's (`coalton:nil`). `()`, `cl:nil`,
`cl:t` stay `cl`'s; `pkg::nil` is what `pkg` has (`cl-user::nil` is nil). SBCL 2.2.9 agrees.
- **The reader decides, asking where the read happens** (`LispReader`'s `clTOrNil`,
  `Forms.readingTOrNil`, `readPrefixIn`): a token it does not fold stays a bare symbol `NIL`/`T`,
  which `PackageResolver.tOrNilIn` resolves (neither name is in `isClSymbol`, so the resolver needs
  this arm). Folding where `cl`'s is certain stays the rule because the passes ahead of the resolvers
  test raw nils (`.asd` data, `FeaturePushes`, top-level scans).
- **Who answers**: interpreter source reads ask the live resolver (`readsClTOrNil`: `loadFile`,
  `evalSource`, `SourceSession.attach`, SWANK text). The compile paths read a form before earlier
  forms ran, so `LoadInliner.Reading` follows the literal top-level package directives spliced so
  far into its own resolver (`followReadPackageDirective`). A package it has no definition of (made
  by a macro, a `#.` clause, or using such a package) reads `cl`'s -- so a macro-made package using
  no `cl` reads its own `nil` interpreted and `cl`'s compiled. Scans and data reads always fold.
- **Run-time reads ask too**: interpreter via `readSpelling` (`internSpellingExact`); compiled via
  `%read-home`, which answers the symbol spelled `NIL` for nil (`_rdHome`, the WASM reader).
- **A `let` binding `cl`'s `t` or `nil` is refused** for every backend
  (`LispMacroExpander.letBindingList`: `T names a constant, and cannot be bound`); a package's own
  `t` binds.
- Quicklisp census (256 systems): every no-`cl` package with bare `t`/`nil` gets `cl`'s through an
  import or a re-exporting package, or is coalton's (read through eclector).
  `ContextlE2eTest` covers the re-export case.

Pinned by ci-spec `a-standard-name-read-in-a-package-using-no-cl-is-its-own`,
`a-run-time-read-interns-in-the-current-package`,
`PackageResolverTest#{aStandardNameReadInAPackageUsingNoClIsItsOwnWhereverItStands,theCompilePathsReadKnowsTheLiteralPackagesAheadOfAToken}`,
`LoadInlinerTest#loadSystemDoesNotLeakTheCurrentPackageToTheCallerOnJvm`,
`LispMacroExpanderTest#aLetBindingTOrNilIsRefusedForEveryBackend`.

## A package defining a name of `cl`'s implementation
`PackageRegistry.CL_INTERNALS` (names lowerings emit) read bare in every package, since an
expansion may land anywhere. A program defining one (cxml's `%error`) would otherwise call the
operator: `resolveProgram` first lists top-level `defun`/`defmacro`/`defgeneric`/`defmethod`/
`rontolisp:wasm-import` of such names per `in-package` (`definedClInternals`), and there the name is
the package's own. Census: of 245 internals, cxml's `%error` is the only one defined across 226
Quicklisp systems.
- **`cl-user` is refused, on every path** (`PackageResolver.clUserInternalDefinitionRefusal`): its
  canonical shape is bare, so the compilers' `resolveProgram`, which also sees the spliced libraries'
  own `cl-user` definitions of these names, cannot tell the program's apart. Asked of program source
  only: `LoadInliner.refuseClUserImplementationDefinitions` on what the entry and its loaded files
  read to, before the ASDF runtime splice (asdf.lisp defines `%asdf-*` in `cl-user`), honoring the
  inliner's push/pop package markers; `CompileFrontend.expand` again only for input that skipped the
  inliner (`Loaded.programChecked`: playground, tests); the interpreter per top-level form
  (`evalSourceForm`, `evalValues`; its libraries load through `eval(form, env)`). A test running the
  implementation's own Lisp through `LispEvaluator.eval` passes each form through
  `PackageResolver.qualifyClInternalDefinitions` first. A raw-form scan, not resolution: `UserMacroExpander` returns a
  macro-free program unresolved. Before: silently the operator (JVM/wasm `%string`), a compiler crash
  (`%remf-tail`: index out of bounds), an invalid module (`--no-gc`, wasm-GC traps), or the
  library's helper replaced on all four (`%string-compare` breaks `string<`). Pin: `ClRedefinitionWarningsTest#aClUserDefinitionOfAnImplementationInternalIsRefusedOnEveryPath`;
  a test that fakes an internal uses `(setf (symbol-function '%nano-time) ...)`.
- **A `CL::`-qualified definition is not refused**: the scan reads the raw name, and `cl::%x`
  names the implementation's symbol on purpose (resolution makes it bare). `--dump-ir` relies on
  it: a spliced library's definition prints `(DEFUN CL::%STRING-COMPARE ...)`
  (`PackageResolver.qualifyClInternalDefinitions`, every `ImplementationNames` name; a bare one in a
  resolved form is the implementation's, and its definition there can only be a library's), or the
  dump read back is refused. Kept on purpose: `::` reaches past the package's exports by design.
  What it reaches, a direct call of an internal operator, is judged by a call shape like a
  native built-in's: `macro/InternalCallShapes` (217 rows, 2026-12-06), read by
  `BuiltinCallArity`, so a wrong count evaluates the arguments and signals the interpreter's
  `program-error` text on all four backends (`%REMF-TAIL expects 2 arguments, got 3`); the
  interpreter's direct call is judged by the same row before its body runs. Measured before
  (2026-12-06, counts 0..6 of each interpreter-native internal): 183 of 217 differed between the
  interpreter and JVM/wasm -- a compile-time refusal in a lowering's own words, an index crash, or
  the surplus dropped silently. A row is the counts the interpreter's implementation takes, NOT
  what its function body alone takes; traps found by tracing every rejected call through the
  suite: an evaluator arm takes one operand more (`%obj-ref`/`%obj-set`'s FAILURE form,
  `%schar-set`'s quoted place head), the compile paths' coercions pass `%string` an operator to
  report under, `subtypep`'s publishing pair handed `%subtypep-valid` its environment (now cut to
  two), and a stub body answering any count (`%string-split`) takes the emitters' count. A body
  that would ANSWER an out-of-row count calls `Environment.requireCallShape` (only on a count
  the fast path does not take: `%obj-is` is hot). Census (`LispEvaluatorTest.everyNativeBuiltinReportsAWrongDirectCountWithItsCallShape`):
  the rows are exactly the `ImplementationNames` and `rontolisp::%` names a fresh interpreter
  binds to a `LispFunction`, minus the wrapper catalog's (`%seq-string`) and the generated
  `%check-keywords-` family; `objc::%` is a package of its own. Pins: that test,
  `everyBuiltinFunctionValueReportsAWrongCountWithItsCallShape`,
  `everyCountABuiltinCallShapeAdmitsReachesItsBody`, `NativeCallArityCompileTest`,
  `BuiltinCallArityCompileTest`. A spliced implementation of one on a compiled backend reports
  as the operator when its lambda list (or a Preview 1 `wasm-import`'s params: `%host-exit`)
  takes the row's counts (`builtinShapedDefuns`). Measured 2026-12-06: the 1,517 ci-spec cases
  one by one and the 245 examples compile byte-identical on wasm and the JVM (the three printing
  `rontolisp:version` differ by its build timestamp only).
- **A form only the compilers know keeps a compile-time refusal** (`%nlx-throw`, `%subseq-core`):
  the interpreter has no function for it, so there is no run-time count to agree with.
  `compiler/InternalOperatorCalls.refusal` turns a lowering's index past the form into
  `%SUBSEQ-CORE expects more arguments, got 1` at the call's position (pin:
  `NativeCallArityCompileTest#aDirectCallOfACompilerOnlyFormCompilesOrIsRefusedAtItsPosition`); a
  surplus is dropped and a non-literal operand some of them need crashes with a cast.
- **A runtime gate names the internal operators that reach its runtime, not only the public
  operator whose expansion emits them**: a direct `cl::` call is the program's only spelling.
  JVM `READER_OPERATORS` (`_readFromString`), the JVM file-length/position gates
  (`%file-octet-length`/`-position`), `LispMacroExpander.INTERN_SITES` (wasm `usesIntern`, a
  subset of `PACKAGE_ERROR_SITES`: the `#'intern` wrapper it injects constructs a
  `package-error`), wasm's block-exit tag (`%nlx-catch`/`%nlx-throw`; without it the ref-type
  fold indexed a missing tag). A JVM rewrap (`while compiling defun/lambda/top-level form`) hands
  the noted position to its replacement (`SourceProvenance.rethrownAs`). Measured 2026-12-06,
  each call compiled ALONE with nil arguments on jvm/wasm/component (217 shaped internals at
  their counts, the 1,190 other implementation names at 0..3, natives and wrappers at their
  counts): 10 names failed with no position, all fixed; in a program of every call another call
  turned the gate on, so `BuiltinCallArityCompileTest` compiles each internal call alone (253
  per target; natives and wrappers, none masked, stay one program: the test went 56 s to 36 s
  as the internals' literal refusals left the retry loop). The 1,426 ci-spec cases one by one and
  the 245 examples: same size on all three targets, bytes differing only by the build timestamp
  and, in up to 9 programs (tiny-routes, bbs-api, shiori), the counter in a generated
  `%dep-notified-` name, which differs between a 20-thread and a one-thread run of the same build
  (compiles in one process share it; a CLI run is one compile).
- **The interpreter notes them too** (`PackageResolver.noteDefinedClInternals`): each entry or
  `load`ed Common Lisp file is read ahead (`LispEvaluator.noteDefinitionsAhead`), and every
  top-level form again as it runs (`admitClInternalDefinition`, which also refuses `cl-user`'s). Noted
  names accumulate across files; `cl-user` is never noted. Without it the definition replaced the
  global, and 174 of the 364 internals are called by spliced Lisp (`string<` -> `%string-compare`,
  `gentemp` -> `%string`). The read ahead uses the standard syntax (runs no reader macro function)
  and the features at the file's start, and stops at the first form it cannot read: a definition past
  that (cxml's `xml-parse.lisp` stops at form 6 on `#"`) is noted when it runs, so only a call read
  ahead of it there stays `cl`'s (cxml has none). Only a file whose text holds a token naming an
  internal is read twice (`PackageResolver.mentionsClInternal`; all 364 start with `%`). Measured
  2026-12-06: 25 of 5,216 Quicklisp files (0.9 of 55 MB), 0 of 245 example files; the read itself
  costs about 40 us/KB hot (`java.lisp`, 286 KB: 12 ms).
- Measured 2026-12-06: no example, test or ci-spec program defines an internal in `cl-user`; the
  proxy-wasm filters and a sample of examples compile byte-identical.
- **The refusal reads a wider set than resolution: `ImplementationNames`** = `CL_INTERNALS` plus 990
  names (2026-12-06): every upper-case `%` `static final String` in main Java (`LispNames`' 302
  beyond the internals; `WasmArityBundler.CHECK`) and every `%` function the bundled Lisp defines
  outside a package of its own (prelude `%bit-check-2`, `eval-macros.lisp`, `http.lisp`). These
  stay out of `CL_INTERNALS`: no lowering emits them before resolution, so a package of the
  program's own already reads them as its own symbol, and widening resolution would put ~1,000
  more names under the read ahead and `definedClInternals`. Plain strings, not reflection
  (native image, Web Image); the census test (below) is the generator: it fails naming each name
  missing or stale. Not covered: `%asdf-test-op-NAME`, what the compiler
  makes out of a named thing ("Names the compiler mints" below) and `%` literals outside a constant.
  Measured before: of the 302 `LispNames` names, a one-call `cl-user` definition diverged on the JVM for 36 (`%check-string` type-errors,
  `%progv-genv` `NoSuchFieldError`, compiler casts) and on wasm for 40; a library helper is
  replaced on all four once the library is spliced (`bit-and` over `%bit-check-2`: interpreter and
  JVM `MAKE-ARRAY` type error, wasm traps). Census: no example, test or ci-spec program and no
  Quicklisp file (5,216) defines one in `cl-user`; examples compile byte-identical.
ci-spec `a-package-defining-an-implementation-internal-name-keeps-its-own-function` (`string<` over
the package's `%string-compare`); `ClRedefinitionWarningsTest#aClUserDefinitionOfAnImplementationInternalIsRefusedOnEveryPath`
(the interpreter's read ahead and form-at-a-time noting; `ImplementationNames` against its census);
`NoGcWasmCompilerTest#aConsumedPackageDeclarationIsDroppedRatherThanRefused` (a package's
`wasm-import '%string`, `--no-gc` and wasm-GC, through the front end).

### Names the compiler mints
**A pass that makes a function or a variable out of a named thing names it through `MintedName`**:
`%OWNER--role<n>`, the `%` after the owner's package and its one or two colons, the role in lower
case -- `|%POINT--new|` (the constructor `make-instance` calls), `GEO:|%AREA--m0|` (a method's body),
`|%%ERROR-RUNTIME--arm3|`, `|%M--row|`, `|%EVAL--ahead3-1|`. No symbol a standard read makes holds the
role, so no program collides with it by accident, and `MintedName.read` gives owner and kind back. The
resolver passes a qualified one through (`isMintedFromCanonical`): it is no symbol of the package's, and
an exported owner's one colon would be refused. A program that writes such a name between bars has it
resolved like any other, through a nickname or as an export. Everything that must tell such a name from the program's
asks it: the registry rows
([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A registry row is a name"),
the baked package table (`ownSpellings`), `RedefinedDefuns`, `NestedDefunNamespace`,
`CompiledAheadSite`, and the uncaught report, which names the owner (`UncaughtReport.functionName`: an
initform fails `in POINT`, a macro `eval` expands `in GEO:M`; a form handed to `eval` in none).
- **A name in the reader's case is the program's to define**, whatever it starts with. With the
  constructor named `%MAKE-<class>`, on all four backends a program's own `(defun %make-point (a b) ..)`
  after the class took its place (`make-instance` failed on the argument count), one ahead of the class
  lost its own (`(%make-point 5 6)` made a default instance), and `(find-symbol "%MAKE-POINT")` found
  it. ci-spec `make-instance-as-a-first-class-function`.
- Kept as they are: a structure's constructor and accessors (names the program is told of), the
  `(setf f)` functions' `%setf-F`, `%asdf-test-op-<system>`, the segments of a name dispatch
  (`<base>-<k>`, call-only) and the `rontolisp::%make-<record>` the Java front end gives its records.

## External vs internal (`:` / `::`)
- `cl`'s symbols are `CL_EXTERNALS`, every one external (= `CL_SYMBOLS` minus `CL_INTERNALS`, plus
  `CL_EXPORTED_ONLY` and the 28 car/cdr compositions `CL_COMPOSITIONS`); `cl-user` exports nothing;
  `rontolisp`/`java` export everything registered.
- `pkg::anything` interns permissively. The JVM mangler maps `:` to `$colon`.
- `CL_SYMBOLS` is the union of the category sets (single source of truth). `CL_CONDITION_TYPES` is
  `Set.copyOf(ClosRegistry.CONDITION_CLASS_NAMES)` -- required: a runtime `(typep c ty)` matches the
  registry's plain class name by spelling.

## The `cl` external list is the STANDARD's list, not the implemented one
CLHS 11.1.2.1 fixes `cl`'s externals at the **978 standard names** whether implemented or not. The
unimplemented ones are `PackageRegistry.CL_EXPORTED_ONLY` (plain strings); a name that gains an
implementation moves into its category. The declaration identifiers (`CL_OPTIMIZE_NAMES`,
`CL_DECLARATION_NAMES`) are out of it because libraries look them up as `cl` symbols
(serapeum's `policy-quality`, parse-declarations' EQL methods on `ftype`).

**Exported is not the same question as owned.** `CL_EXPORTED_ONLY` joins `externals`/`symbols` but
NOT `CL_SYMBOLS`, which `isClSymbol` -- every RESOLUTION decision -- reads. So a bare `function-keywords`
still interns in the current package, `(defun function-keywords ...)` skips the redefinition guard
(`.kb/lisp2-namespaces.md`), `LibraryDefunPruner` does not see it (`.kb/library-defun-pruning.md`),
and `(function-keywords x)` signals `undefined-function`. "Does `cl` ANSWER for this name?" is
`isClMemberName`, asked only by the symbol API: `PackageResolver.memberSpelling`/`memberStatus` and
the compile paths' literal `find-symbol` fold (`expandFindSymbolInPackage`/`clPackageStatus`) --
these must move together or interpreter and compilers disagree. `fboundp`/`macro-function`/
`special-operator-p` answer nil. `cl:function-keywords` resolves (the symbol exists).

**`cl` does not have its implementation's names** (2026-12-30): `isClSymbol` takes the `CL_INTERNALS`,
`isClMemberName` none. No package answers for one (`find-symbol`, the walks, `find-all-symbols`,
`apropos`, SWANK's listings) until the program reads or interns it; then `cl-user` does, its home
(`symbol-package`) as any bare name's, whatever package it was read under. What only an expansion
spells is the same symbol, in no package's table. `definedInImage` and the literal folds leave
`ImplementationNames` out: what the image or a library defines by one is no definition of the program's.
- Before, `cl` listed 382: `:internal` on the interpreter, `:inherited` to a compiled
  `with-package-iterator`, nil to a compiled `find-symbol`.
- Kept: source read under another package `P` spells `cl-user`'s symbol, no member of `P`; on the
  interpreter so do a run-time read and an `intern` (status nil every time), and an expansion printed and
  read back anywhere is the same symbol. A compiled run-time read or `intern` under `P` makes `P::%X`, as
  SBCL does, while an expansion's `%X` prints bare there: read back under `P` it names no helper.
- Raw / `gzip -9`, `--optimize=size`: `(do-symbols (s :common-lisp) ..)` 22,802 / 15,666 -> 20,921 / 13,640
  (the JVM's classes 74,178 / 34,083 -> 69,834 / 31,791), a `find-all-symbols` 50,987 / 36,965 -> 49,097 /
  35,005, `(print (eval (read)))` 337,263 / 179,243 -> 333,762 / 175,973. The same bytes: hello-clack,
  hello-ningle, httpbin's Worker, spring-di.
- Pins: ci-spec `package-walks-list-the-car-cdr-compositions` (978 and `while`),
  `an-enumeration-sees-a-symbol-the-program-only-read`,
  `with-package-iterator-agrees-with-find-symbol-and-refuses-bad-types`; `PackageRegistryTest`.

**A type or class name is owned (`CL_TYPES`), implemented as a type or not**: read as the program's own,
it is no `eq` of what `type-of` and `class-name` answer and names no class to `find-class`
(`(eq (type-of 'x) 'symbol)` was nil in every package but `cl-user`). ci-spec
`type-of-foreign-package-class-name`.

`boole-and` .. `boole-orc2` are the standard spellings (CLHS 12.1.4); `boole` dispatches by `eql`
against the constants by NAME, so the value assignment is free. ci-spec `boole`.

**REPL history variables** (`*` .. `+++`, `LispNames.REPL_VARIABLES`) are `CL_VARIABLES`. Nil
outside a REPL: the interpreter binds them in `Environment.createGlobal`; a compiled read of one never
assigned compiles to nil (`compileSymbolRef`, ahead of the `--dynamic` arm). ci-spec
`repl-history-variables-are-nil-outside-a-repl`.

**`while` is an extra `cl` external** (ANSI `no-extra-symbols-exported-from-common-lisp` fails on
it): rontolisp's own loop primitive lives where built-in operators live; moving it would break bare
`(while ...)` in `cl-user` -- a language change. Accepted. `PackageRegistryTest` pins the external
set against `src/test/resources/cl-standard-symbol-names.txt` in BOTH directions, listing `while`.

**But `cl`'s `while` YIELDS** (`PackageRegistry.isClExtensionName`): a package's own `while`
(`:export` does not redirect it to `cl`) and one inherited from a used package win in
`resolveUnqualified`, `accessibleIn`, `accessibleEntries` (parenscript, iterate, `for` export it;
parenscript, arnesi, fset `defmacro` it).
**A definition claims it too** (`PackageResolver.claimDefinedClExtensionName`): an unqualified
`(defmacro while ...)`/`(defun while ...)` outside `cl`/`cl-user` makes the package own the name from
that form on (fset's and arnesi's unexported macro). A reference read before the definition stays
`cl`'s (SBCL: the package's symbol throughout). The compile path's expander consumes the `defmacro`,
so `UserMacroExpander` leaves `(%own-symbol "WHILE")` (`LispNames.OWN_SYMBOL`) for `resolve` to
consume as the same claim; an emitted expansion re-spells the expander's `cl:while`
(`requalifyShadowedClNames` via `currentPackageRereadsClName`), quoted data included. Pinned by
`PackageResolverTest#exportOfAStandardNameReExportsTheClSymbol`,
`UserMacroExpanderTest#anExpansionKeepsClsWhileAfterThePackageTakesTheName`, ci-spec
`a-package-own-definition-of-while-wins-over-cl`.

## `defpackage`
A literal top-level directive. `PackageResolver.resolveDefpackage` registers a `LispPackage` and
replaces the form with the package KEYWORD (`:NAME`, what `make-package`/`find-package` answer, so
the three are `eq`); it does NOT switch packages. Designators: keywords, bare symbols, strings,
`#:name`, a QUALIFIED symbol (`LispSymbol.memberName`: `(:shadow cl:let)` names `LET`), `nil`/`t`,
CHARACTERS (`#\H`, CLHS glossary). `:documentation`/`:size` ignored.
- `(:intern ...)`: owned, not exported -- except a name a used package exports, which stays
  inherited (CLHS: `:intern` after `:use`, "found or created"), whatever the clause order.
  `pkg::name` of an inherited name IS the inherited symbol (`resolveQualified`). ci-spec
  `find-symbol-of-an-inherited-name`.
- `(:shadow ...)`: checked BEFORE `isClSymbol` in `resolveUnqualified`; `evalCons` dispatches on the
  full resolved name, so a shadowed `pkg::defconstant` reaches the user macro.
- `(:shadowing-import-from ...)`: an IMPORT (shared `collectImportFrom`, merged LAST) whose names also
  join `shadows`. **Imports are the FIRST thing `resolveUnqualified` consults** (CL's always-wins).
  Pinned by `shadowingImportFromWinsOverTheUseList`.
- **Over an EXISTING package it MODIFIES** (CLHS 11.1.2.1): everything unioned, except local
  nicknames. Required: the shim libraries' packages are PRE-SEEDED (`.kb/cffi.md`). A name that is
  another package's nickname is a hard error.
- Hard errors: `:use`/`:import-from`/`:shadowing-import-from` of a nonexistent package; `:nicknames`
  colliding with a different package; unknown clauses. No `:use` = empty use list (SBCL).
- **Clause validation (SBCL-checked)**: `validateDefpackageShape` runs on the form before any lookup
  (SBCL does it at macroexpansion): known options, `:size`/`:documentation` once with one argument,
  `:shadow`/`:shadowing-import-from`/`:import-from`/`:intern` names pairwise disjoint, `:intern`
  vs `:export` too. Failures are `DefpackageException` (a `LispPackageException`) typed
  `PROGRAM_ERROR` or `PACKAGE_ERROR` (slot = the package being defined, as SBCL).
  A dotted clause or option list is a `type-error` of `LIST` carrying the value that ends it
  (`LispPackageException.dottedTail`, every backend; SBCL agrees); a wrong argument count --
  `(defpackage)`, `(in-package)`, `(in-package :cl-user :cl)`, `(in-package . :cl-user)` -- is a
  `program-error`, and so is `(:size . 1)` / `(:size 1 . 2)` (SBCL's program-error there).
  `(:import-from)`/`(:shadowing-import-from)` with no package is a `package-error` of package `nil`
  (SBCL: package `"NIL"`). Pinned by ci-spec `a-package-directive-below-the-top-level-or-handed-to-eval`.
  A compiled `_eval` hands a dotted directive to `%eval-dotted`, which answers for the two by name
  ([eval-runtime.md](eval-runtime.md), "Argument counts"); the row of `defpackage` alone sees a dotted
  argument list.
- **A missing `:import-from` member is refused only for a SEALED source** (`PackageRegistry.sealed`:
  made by `defpackage`/`make-package`, never read into since). Once source minted a name in it
  (`PackageResolver.mint`; skipped under `exactCase` and for printer/helper probes) the check is off,
  because backends' resolvers record no reads and even a recording reader misses derived names and
  pruned forms. Built-in / pre-seeded packages are never sealed. A pruned third-party `defstruct`
  leaves `%struct-definition` so the check stays off for its slot names
  (.kb/library-defun-pruning.md); a name only the macro-time evaluator read arrives via `%read-symbols`
  ("The compile image's packages").
- **At run time failures are conditions**: a nested `defpackage` and `(eval '(defpackage ...))` both go
  through `LispEvaluator.registerRuntimeDefpackage` (the `eval` native must route there, or it takes
  the top-level hard-error path -- ANSI's `signals-error` uses `eval`). The missing-symbol case offers
  a `continue` restart that interns and retries (SBCL). A program's own TOP-LEVEL `defpackage` stays a
  hard error. Compiled: `%defpackage-run` signals the same conditions, restart included
  ("Run-time packages on the compile paths").
- **A NON-top-level `defpackage` is left VERBATIM** by a lone `resolve` (the interpreter) and registers
  when it runs (`rareOperatorExpansion` -> `resolve`), joining the runtime tier (ANSI's
  `set-up-packages`). `resolveProgram` DEFINES a literal one where it reads it
  (`definedBelowTheTopLevel`), next section.

## `define-package` (uiop / mgl-pax variant)
A literal top-level `(uiop:define-package ...)`/`(mgl-pax:define-package ...)` -- qualifier REQUIRED
(`isDefinePackageOperator`; bare `define-package` is a user symbol) -- is consumed like `defpackage`
plus variant clauses (`resolveDefpackage(cons, true)`): `:use-reexport`, `:mix` (imports, earlier
package wins, no use-list entry), `:reexport`, `:mix-reexport`. A mix clause naming the package being
defined is skipped (uiop creates before mixing; generic-cl.sequence mixes itself). `:recycle`,
`:unintern` and redefinition tolerance are errors. `mgl-pax:defsection` additively exports its
`(SYMBOL LOCATIVE)` entries (`consumeDefsectionExports`; trivial-utf-8's only export mechanism).
Pinned by `definePackageIsConsumedLikeDefpackage`, `definePackageUseReexportUsesAndReexports`,
`aBareDefinePackageIsNotTheVariant`, `paxDefsectionExportsItsEntries`.

## Nicknames
Static `BUILTIN_NICKNAMES` seed: `common-lisp`, `common-lisp-user`, `rl`, `la`, `quicklisp`; seeded
names are reserved; user `:nicknames` are instance-only.

**`splitQualified` normalizes a built-in nickname in the package part** (`canonicalBuiltinName`)
because the pre-resolution passes match `qn.pkg()` against canonical literals before the resolver
runs: the library splice scanners, `LoadInliner`'s `ql:quickload`, `HttpHandlerInliner`, the
`wasm-import`/`wit-import`/`wit-export` matchers, `LispMacroExpander.isAsyncSugarHead`. Pinned by
`JvmLispCompilerTest.compileAndRunBuiltinNicknamesTriggerLibrarySplice`.

**The standard packages' names are swapped only at the surface**: canonical stays `CL`/`CL-USER`
(package value `:CL`, every pass matches the literal), but `package-name` answers `"COMMON-LISP"` and
`package-nicknames` `("CL")` (CLHS 11.1.2, SBCL) -- `PackageResolver.standardPackageNicknames` on
the interpreter, prelude defuns elsewhere. `runtimePackageNicknames` keeps the registry view for
SWANK's prompt; a package row keeps `COMMON-LISP` as a designator, so
`uiop:package-definition-form`'s `(:USE "COMMON-LISP")` reads back.

## A symbol keeps its split
**`LispSymbol.qualifiedName()` is `splitQualified` of the name, kept in the symbol object from the
first ask** (`unqualifiedName()`, the member or the name as it is; `memberName()`, the
`symbol-name` spelling): the split is a function of the name, and the compile path's walks ask it
of every symbol they meet, dozens of walks over the same objects. A walk that holds a symbol asks
the symbol; `splitQualified(String)` stays for a name with no object. Measured on the Spring Boot
Worker by the native binary (2026-12-23): `splitQualified` was 9.9 to 11.4 CPU s of a compile
over all threads, the `indexOf(':')` stub 45% of it and the load of the string's fields as much
again. Cost: a symbol is 24 bytes in the native image where it was 16 (24 on HotSpot either way);
that compile holds 3.1 M symbols at most (`jcmd GC.class_histogram` of it on a JVM every 30 s),
so 25 MB. The compile's numbers: [spring-native-lessons.md](spring-native-lessons.md), "What a
phase is made of".

**What a name reads as is noted while the registry stands** (`PackageResolver.readings`,
2026-12-23): name to spelling, for the current package. A program spells each of its names many
times over, and most of them no package provides, which every used package is asked in three
spellings. **Invariant: every write of `PackageRegistry` a reading depends on moves
`changes()`** -- a package defined, renamed or deleted, a nickname or a local one, a member
recorded, unrecorded, unhomed or homed, a package sealed -- and `PackageResolver` drops the notes
where its own state does (`definedClInternals`, `declaredExternals`). A member put into a
package's record directly is `rehome`d too, which tells. Nothing is noted while reads are
recorded, probed, of a datum or of the exact case. `PackageResolverTest` reads a name before and
after a `use-package`, an import, an `unuse-package`, an export and a local nickname's removal.
Measured on the Spring Boot Worker by the native binary, the two started together at load 97 to
111: the backend's resolve 2.7 -> 1.3 s of the main thread's CPU.

## Package-local nicknames
SBCL's extension, on all four backends. `PackageRegistry.localNicknames`: per package, nickname to
target, compared verbatim. Follows SBCL 2.2.9: the refusals (`CL`, `COMMON-LISP`, `KEYWORD`, the
package's own name, a second target) and their texts, a target read as a global name, a `defpackage`
over the package REPLACING them (the one non-merging clause), rename/delete following them. With
several nicknames for one home, the first in nickname order prints (SBCL: unspecified).

**Reading.** `PackageResolver.resolve` starts with `readLocalNicknames`: every qualified token whose
RAW qualifier (before `splitQualified`'s built-in normalization) is a nickname of the current
package becomes a token of the target; nothing downstream asks the table. A datum (`resolveDatum`)
and implementation forms (`probing`) are not tokens. Run-time reads: `readSpelling` /
`%read-home`. Every designator goes through `findPackageName` (current package's table first);
`findGlobalPackageName` for what is already a package name.

**The second read, and why a spelling carries a mark.** The compile path re-reads canonical
expansions in the same package, where `ALEXANDRIA:FOO` from another package's macro would read
through a nickname. So `emittedSpelling` (`requalifyShadowedClNames`) prefixes
`PackageRegistry.GLOBAL_QUALIFIER` (a private-use character no reader produces) to a qualifier that
is a nickname there, and `readLocalNicknames` does the same when a target is itself a nickname --
a read is idempotent. Rejected: two nickname tables per pass, or brackets every pass must step
over. `emittedSpelling` also keeps a `cl-user` symbol `CL-USER::HELPER` in an expansion emitted in
another package. ci-spec `an-expansion-keeps-a-cl-user-symbol-read-in-another-package`.

**The passes ahead of the resolution** see the target's name ("The names the passes match" below).

**Run time on the compile paths.** Forms are all read before any runs, so `resolveProgram` leaves an
entry where a literal directive stood and `LispMacroExpander.injectLocalNicknames` adds the
`%local-nicknames%` state the program builds as it runs, read under `*package*` by every
designator-taking definition, the printer and every run-time read via `%read-home`
(`.kb/read-load-streams.md`, "A symbol token reads in the current package"). A program asking nothing
drops the entries. A designator
literal some package has as a nickname (`collectLocalNicknameNames`) does not fold (`find-package`
stays a call; `intern`/`find-symbol`/`package-use-list`/`package-used-by-list` branch on
`%local-nickname-find`, `localNicknameDesignatorSite`). A computed add un-folds every literal
designator, so ci-spec has none (`compileAndRunUiopRemovePackageLocalNickname` and its wasm twin pin
it). The interpreter folds no `find-package`. `--no-gc` drops the entries.

**Residual.** A package value IS its name's keyword, so a package object named like a nickname of the
current package reads as the nickname (`(:local-nicknames (:t1 :t2) (:t2 :t1))`:
`(package-name (find-package "T1"))` is `"T1"`, SBCL `"T2"`). Re-evaluate with package objects
(`.kb/symbol-runtime-api.md`). A literal NESTED add is the computed one on the compile paths. A
nickname in `cl-user` makes it non-pristine for good (`clUserNicknamed`, the printer's slow path), so
the corpus keeps its nicknames elsewhere.

Pinned by ci-spec `uiop-add-package-local-nickname`, `package-local-nicknames-read-in-the-package-that-has-them`,
`a-library-spliced-by-name-however-a-package-reaches-it`, `uiop-package-surgery`,
`PackageResolverTest#{aLocalNicknameReadsInThePackageThatHasIt,aReadThroughLocalNicknamesReadsTheSameAgainAndAResolvedSymbolIsSpelledToReadAsItself,aPackageCannotHaveEveryLocalNickname,aLiteralLocalNicknameDirectiveIsConsumedAndNamesThePackageThatHasIt,aCompiledProgramLeavesEntriesForItsNicknamesAndFoldsNoDesignatorThatMayBeOne}`,
`UserMacroExpanderTest#anExpansionKeepsItsSymbolsInAPackageThatReadsThemAsOthers`. cluffer loads and
edits a buffer on all four backends.

## The names the passes match
The passes of `CompileFrontend.expand` and of `LoadInliner` run before the backend resolves the packages
and tell the implementation's names by their spelling: `RONTOLISP:JSON-PARSE`, `LINALG:MUL`, a bare
`BOUNDP`. `eval/ImplementationNameRead` gives them that spelling, as the reader the program is written for
does, so no pass asks about packages. `PackageResolver.readImplementationNames` respells two kinds of token:
- one that names a symbol of a library's package, however the current package gets at it (`:use`,
  `use-package`, an import, a re-export, a local nickname);
- a bare standard name the package reads as another symbol: `P::BOUNDP` under `(:shadow #:boundp)`.

Every other token stays as written for the resolution. Nothing is minted, and a second read reads the
same, so it runs three times: where `LoadInliner` reads a form (its own passes match `load-system`,
`make-pathname`), first in `expand` (the programs of the other front ends) and once the macros are expanded
(a package a macro makes). A program with no package directive comes back the same list.
- **Each walk keeps its own copies** of the quoted data and `load-time-value` forms a program shares
  (`PackageResolver.Copies`): the macro pass reads a form this way on the resolver that then resolves it
  (`asReadIn`), and one map handed `(load-time-value (find-class 'root-specializer))` on unresolved.
  ci-spec `a-library-spliced-by-name-however-a-package-reaches-it`.
- **A pass that rewrites what it matches compares the whole name**, `cl:`-qualified or bare:
  `LispSymbol.unqualifiedName()` takes `P::BOUNDP` for `boundp`.
- It follows the literal directives in order (`followReadPackageDirective`). A used package it has no
  definition of (a macro's, a WIT interface's) reads as `cl` there, and an import from one is skipped.
- **What a call ahead of a form does to the packages it learns from the macro pass**: a macro may
  expand to `(in-package :cl-user)` in a package without `cl`, where the `defmacro` behind it was read
  as `P::DEFMACRO`. `readAhead` keeps the form as the source spells it, and the macro-time pass takes
  that one at the form's turn when a name in it reads otherwise in its own resolver (`asReadIn`). The
  passes ahead of the macros still see the first reading: a `load` or `require` behind such a call is
  none to `LoadInliner` and stays a run-time call.
- What relies on it: the splices of json, url, linalg, vec, torch, tokenizer, safetensors, gguf, geom, metal,
  scene, appkit, objc, ffi, usocket, the async / fetch / socket / TLS bridges of the component target, and
  `load-system` / `quickload` in a package that uses `asdf` / `ql`.
- **Not covered**: a name only the run time spells (`(funcall (read-from-string "json-parse") ...)` in a
  program that names the library nowhere) and a package only the run time makes.

Pinned by ci-spec `a-library-spliced-by-name-however-a-package-reaches-it`,
`PackageResolverTest#theCompilePathsReadKnowsTheLiteralPackagesAheadOfAToken`,
`JvmLispCompilerTest#compileAndRunBuiltinNicknamesTriggerLibrarySplice` (`use-package` in `cl-user`, a
definition of the program's own under a library's name),
`LoadInlinerTest#inlineDefsystemIsConsumedAndRegisteredForALaterLoadSystem`,
`UserMacroExpanderTest#aPackageDirectiveAMacroExpandsToGovernsTheFormsAfterIt`, ci-spec
`export-and-unexport`.

## `in-package` that is not a top-level form
Switches when it runs, on every backend. Interpreter: `rareOperatorExpansion` -> `resolve`
(catchable `package-error`). Compile paths: `resolveCons` leaves `(setq *package* (or (find-package
"P") (%package-error ...)))` and changes nothing that reads, as compile-file does. A package
directive a macro expands to directly is top level, member by member
(`UserMacroExpander.prognMembersWithPackageDirective`). ci-spec `a-package-directive-a-macro-expands-to`.

## Resolution order and imports
- `resolveUnqualified` order: `current.imports()`, shadows, the `cl` table, `current.owns()`, use
  list. In a package without `cl`, a `cl`-table name tries the use list before being the package's
  own -- except `CL_INTERNALS` (`isClInternal`), one bare symbol in every package because expansions
  inject them anywhere.
- **Use-list visibility checks `exports`, not `owns`.** Conflicts: first-wins in `:use` order (CL
  signals). `resolveQualified` redirects through `imports` after the externality check. `#:g1` passes
  through unresolved.
- **Only the eight `lambda-list-keywords` are `cl`'s** (also bare in a no-`cl` package; `:shadow`
  wins). Any other `&name` is an ordinary symbol (`'&pt` and `(intern "&PT")` are one symbol):
  `LispSymbol.isLambdaListKeyword` decides, not a `&` prefix. ci-spec
  `an-ampersand-name-is-an-ordinary-symbol-of-the-current-package`.
- **An `:export` of an INHERITED name re-exports the used package's symbol**: recorded as an
  `imports` entry (`cl` first when used, then the use list), standard names included (skipping them
  made `pkg:car` an undefined `PKG:CAR`). Exception: a name an EXISTING package already owns stays its
  own (pre-seeded packages owning `sin`, `read`, `close`). `while` stays the package's own (above). A
  hand-written `(:use cl) (:export "READ")` binding its own `READ` must `:shadow` it, as in CL.
  Pinned by `ReExportedStandardNameFixture` (four suites), ci-spec `export-of-an-inherited-standard-name`,
  `PackageResolverTest#{exportOfAStandardNameReExportsTheClSymbol,aDefpackageOverAPackageThatOwnsAStandardNameKeepsItsOwnSymbol,aStandardNameInAPackageWithoutClResolvesThroughItsUseList}`.
- **The recorded entry points at the TRUE home** (`trueHome`): follows the source's own import (one
  hop suffices by induction) and the source's USE list (CL imports any accessible symbol). Same for
  `:import-from`. `PackageResolverTest#{reExportOfARedirectedMemberRecordsItsTrueHome,importFromARedirectedMemberRecordsItsTrueHome}`.

## Quoted data resolves against the current package
`resolveCons` sends every `(quote DATUM)` through `resolveQuotedData` (CL's reader interning in
`*package*`): backquote templates, quoted symbols, quoted data tables naming functions. A literal in
code position (`#S(...)`, `#(...)`, `#nA(...)`) is data too. One walk, `LispTrees.rewriteDatumSymbols`
(also `readThrough`): `#n=` sharing and circularity survive; an unchanged datum comes back as the
same object; only nodes with a path to a changed symbol are copied, and `PackageResolver` keeps the
copies per form/program (`holdDatumCopies`) so a label is one object across two quotes. Pinned by
ci-spec `a-literal-holds-symbols-of-the-current-package`,
`LispTreesTest#rewriteDatumSymbolsKeepsTheShapeOfTheDatum`.

Trap: the walk cannot tell a `#.` value from source (spliced before resolution), so a bare spelling in
it reads as the current package's (`'#.(vector 'cl-user::foo)` under `P` holds `P::FOO`). An array
`#.` built with fill pointer/displacement/`:adjustable` is left alone. A real intern table removes
the question.

**A `case`/`ecase`/`ccase` key is such a datum** (`resolveCaseKeys`) and `eql` is the whole test
(`LispMacroExpander.makeCaseEq`; SBCL agrees): under `P` a key `foo` is not `cl-user::foo`; where `P` uses
no `cl`, its `car` is not `cl:car` and its `otherwise` no default clause. A lowering or Java that hands
Lisp of a package a symbol to dispatch on spells it as the keys read. None does (2026-12-28): one `case`
of the bundled Lisp has symbol keys, all `cl`'s (`closer-mop::%built-in-prototype`), and the front ends
build theirs over integers and Scheme's mangled names. Pinned by ci-spec `case`,
`a-standard-name-read-in-a-package-using-no-cl-is-its-own`, `sxql-enablement-language-group` (a key list
as a macro runs), `LibraryDefunPrunerTest#aCaseArmNoCallerConstantCanReachIsFoldedAndItsTreeWithIt`.

A `cl` symbol quoted in a package without `cl` is the package's own; a quoted `*package*` is the
SYMBOL. ONE exemption (`inHostFacingData`): a `wasm-import`/`wasm-export` directive's options, while
its quoted NAME is resolved like a defun name (`resolveWasmDirective`, `.kb/wasm-import.md`).

## Directives consumed at read/compile time
Their effect is consulted by `resolveUnqualified` during the walk, so a runtime-only effect would be
invisible to the forms it affects -- entirely on the compiled backends. Each is consumed by
`PackageResolver.resolve` and known to `UserMacroExpander.isPackageDirective`. LITERAL designators only;
a computed call falls through to an interpreter-only runtime function using the SAME resolver.

| directive | resolver entry | notes |
|---|---|---|
| `use-package` | `usePackage` | replaced by `T`; only externals inherited; a package that uses itself records it and inherits nothing |
| `unuse-package` | `unusePackage` | replaced by `T`; unusing what is not used is a no-op; implied uses go with their implier |
| `export` / `unexport` | `exportSymbols` | export records the same re-export redirect as `:export` |
| `import` / `shadowing-import` | `importInto` | `imports` redirect to `trueHome`; argument keeps its QUALIFIER; UNQUALIFIED is a no-op as in CL. sento's `(eval-when (:compile-toplevel) (shadowing-import ...))` needs the backends' resolver to see it |
| `shadow` | `shadowSymbols` | any string designator, a character, `t` and `nil` among them; its symbols are read first, into the current package |
| `unintern` | `uninternSymbol` | replaced by `T`, or `NIL` where the symbol was not present; the home a compiled `symbol-package` reads off the spelling stays |
| `uiop:add-package-local-nickname` | `addLocalNickname` | replaced by the package, or an entry in a compiled program |
| `uiop:remove-package-local-nickname` | `removeLocalNickname` | replaced by `T`/`NIL`, or an entry |

All but uiop's are CL FUNCTIONS, and one question tells their directives from calls, in the resolver, the
macro pass and the read ahead (`ImplementationNameRead`):
- **No argument is computed** (`PackageResolver.isLiteralPackageCall`). A computed call is a call like any
  other: the macro pass expands its arguments (kept verbatim as a directive, `(export (names a b))` over a
  macro `names` called an undefined function on the compile paths).
- **The operator is `cl`'s where it is read** (`callsOwnFunction`). A package that shadows or inherits another
  `export`, or uses no `cl`, calls that function, or expands that macro; matched by member name it lost the call.
  In a datum (`resolveDatum`) a bare operator is `cl`'s, and so is an expansion's.
- **An expansion's directive has one spelling for both resolvers, made before it runs**
  (`requalifyShadowedClNames`, `UserMacroExpander.Session.acceptDirective`, `processExpandedEvalWhen`). Read as it
  stands, its bare `IMPORT` is the package's own where no `cl` is used (cl-reexport under `(:use)`); spelled after
  it ran, so is the `USE-PACKAGE` of `(use-package :cl)`. What code did to the packages is emitted ahead of it, or
  the marker holds what the directive does too. `ClReexportE2eTest`,
  `UserMacroExpanderTest#aPackageDirectiveAMacroExpandsToGovernsTheFormsAfterIt`.

A directive in a `progn` or `eval-when` of the source governs the members after it on the compile paths; SBCL and
the interpreter read the form whole. ci-spec `use-package`, `unuse-package`, `export-and-unexport`,
`a-literal-shadowing-import-changes-how-the-next-forms-read` (`shadow`, `unintern`, and a package's own `shadow`
and `import`), `PackageResolverTest#aPackagesOwnFunctionOfAPackageOperatorsNameIsNoDirective`.

**On the COMPILED backends a computed `export`/`unexport`/`import`/`use-package`/`unuse-package` changes
no read/compile-time package.** `LispMacroExpander.expandRuntimeExport` evaluates the arguments, looks up
the packages they name and answers `t` ("Runtime tier").

**A directive naming a package that does not exist is left to its function** (`PackageResolver.leftToTheFunction`)
where the program holds it as DATA (`eval`), and at the top level of a compiled program that can make packages
at run time: it runs where it stands and signals there if the package is still missing. In any other program it
stops the compile. The macro-time resolver gets one form at a time, so `readingAhead` hands it the program;
without it a `defmacro` anywhere brought the compile error back. A symbol read in such a package, `in-package`
and a `:use` of it stay compile errors: a compiled symbol IS its spelling. Pinned by
`PackageResolverTest#resolveProgramTracksRuntimePackageMutation` and `LonePackageOperationFixture`.

**A directive changes ACCESSIBILITY, never IDENTITY; the SPELLING is the DECLARED external set.** A
symbol IS its spelling, so deciding the colon from the live set made `export` re-key symbols under
existing definitions (`The function SPIKE:MY-FN is undefined`). `PackageResolver.declaredExternals`
captures a package's external set the first time `export`/`unexport` touches it; `spellsExternal`
(behind `canonical`, `spellsAsExternal`) reads that, `isExternal` (single-colon check, use-list
visibility) reads the live set. Consequence: a LATE-exported symbol prints `PKG::NAME`
(`.kb/pretty-printer.md`). ci-spec `export-after-the-definitions`.

**A COMPUTED `export` never reaches the resolver**: only a literal one folds (`tryConsumeExport`). The
runtime designator route works (`.kb/symbol-runtime-api.md`). Not widened: the widening would accept
any `pkg:x` and swallow typos. One the compile image RUNS reaches the compilers as the image's package
state ("The compile image's packages"). A library computing exports from literal arguments gets them
via a compiler macro (`.kb/asdf.md`, `eval/ClReexportForms`). `'()` names no symbol
(`PackageResolverTest#importOfAnUnqualifiedSymbolIsANoOp`).

**A `progn` a macro expands into is top level member by member** (CLHS 3.2.3.1) when it holds a
package directive (`UserMacroExpander.Session.accept`): cl-annot's `@export`. Any other expanded
`progn` stays whole. ci-spec `export-and-unexport`.

## Registry queries
`list-all-packages`, `package-use-list`, `package-used-by-list` share
`PackageResolver.runtimePackageUseTable()`: the interpreter reads the live registry; the compile
paths bake it into `Ctx.packageUseTable` and lower in `LispMacroExpander.expandPackageQuery` (constant
for a literal designator, else an `assoc` keyed by the `find-package` name). Answers are keyword lists.
`package-shadowing-symbols`: name order; a native (`PackageResolver.shadowingSymbols`) or a prelude
defun over the baked row / runtime entry. When the program can create packages the lowerings union
`%runtime-packages%` in; a literal `package-used-by-list` then stays a call.

**Divergence**: the baked table is frozen at compile time, like `find-package`. A COMPUTED
`(find-package x)` becomes an `assoc` over `runtimePackageTable()` / `PackageRegistry.designatorTable()`
(names plus nicknames, each also uppercase), read AFTER `resolveProgram`. ci-spec `package-registry-queries`.

**One `%find-package` defun per program** (`LispMacroExpander.injectFindPackageHelper`, after
`injectBakedPackageTable`) when a lookup survives resolution; every site calls it
(`expandRuntimeFindPackage`). Inline, each site built its own quoted table (a quote datum is memoized
per identity). A program with `%baked-access%` rows has the designators as the row under nil
(`designatorRow`), and the defun reads that: the literal alist of ~130 pairs was 1,182 B of
hello-clack and an `assoc` of `string=` per lookup. The alist stays where no row travels: a program whose
one lookup is a `find-package` (7,107 B on Preview 1) would pay the hash tables for it. Pinned by
`aComputedFindPackageSiteDoesNotCarryItsOwnCopyOfThePackageTable` in `JvmLispCompilerTest` and
`WasmLispCompilerTest`.

**There is no package introspection, deliberately.** The `rontolisp:list-functions`/`list-macros`/
`list-special-forms` listings were never complete and every name added to a category broke four
pinned expectations plus the docs. Classification is visible only via `#'name`,
`special-operator-p`, `macro-function` and the reference docs. **Do not bring the listings back.**

## Pre-seeded shim packages with redirects
- **`closer-common-lisp` (`c2cl`) is a FLAT RE-EXPORT package**: `cl` externals overlaid with
  `CLOSER_MOP_EXTERNALS`, every member an `imports` redirect to its home, nothing owned. **Using it
  implies using `cl`** (`PackageResolver.withImpliedUses`: cl visibility is judged by a DIRECT use).
  **The use-list loops redirect through a used package's `imports`** (`usedExport`), else any
  re-exported member inherited through `:use` takes the re-exporter's spelling. Pinned by
  `PackageResolverTest#{closerCommonLispQualifiedMembersResolveToTheirHomePackages,usingCloserCommonLispMakesClAndCloserMopVisible,useListReExportResolvesToTheHomePackage}`.
- **`closer-mop` re-exports `cl` names** (`CLOSER_MOP_CL_REEXPORTS`, upstream's list) as redirects to
  `cl`.
- **babel** records its babel-encodings members as redirects: `babel:X` and `babel-encodings:X` are
  one symbol (`PackageResolverTest#babelSpellingsOfTheBabelEncodingsMembersResolveToTheirHome`).
- A compiled run-time read follows the redirects of the packages the program names (`.kb/read-load-streams.md`,
  "A symbol token reads in the current package").

## The Gray stream names in cl-user
SBCL's `cl-user` uses `sb-gray`, so `(defclass s (fundamental-character-output-stream) ())` names the protocol's
class. Here `SB-GRAY` is `PackageRegistry.GRAY_NAMES`, 31 redirects to `rontolisp`'s symbols (SBCL 2.2.9 exports
`stream-line-length` too), and **`cl-user` uses it in a program that spells one of the names in `cl-user`, and in
no other** (`PackageResolver.useGrayNames`): a token of a form, quoted or not, `cl-user::NAME` from any package, or
a string that is the name (`find-symbol`'s). A `defpackage`'s names are strings and ask for nothing.

- **The mechanism is the program's own `use-package`**: `(use-package '("SB-GRAY") "CL-USER")` goes in front of the
  program's forms (`ImplementationNameRead.readAhead`), so the resolvers, the printer's table, `find-symbol`,
  `package-use-list` and the readers follow it as they follow a written one. The interpreter asks of the forms it
  reads ahead (`mentionsGrayName` gates the read) and of each form as it runs, so a REPL's `cl-user` uses the
  package from the first form that spells a name.
- **A definition of the program's own wins**: `defun`, `async-defun`, `defmacro`, `defclass`, `defstruct`,
  `define-condition`, `deftype` or `wasm-import` of a name, at any depth of a form, shadows it, and where no other
  name is spelled nothing is used and the bytes stay. SBCL refuses each (a package lock). `defmethod`,
  `defgeneric` and a `:reader` are the protocol's generic, as there. Not seen: a definition only a macro's
  expansion makes (it defines the `rontolisp` symbol; same output).
- **`SB-GRAY` stays last in the use list** (`usePackage`): a package the program uses that exports the same name
  wins (`trivial-gray-streams`; SBCL's is one symbol there, and a NAME-CONFLICT for another's). It folds no case
  (`foldsCase`): `|stream-listen|` is `cl-user`'s.
- **The package exists from the first lookup of its name on** (`PackageRegistry.canonicalName`): a seeded package
  is bytes of every compiled program that looks one up by a computed name.
- **Rejected: `cl-user` always uses it** (2026-12-29, P1 or Worker, raw / `gzip -9`, `--optimize=size`):
  hello-clack 148,253 / 81,889 -> 148,916 / 82,429, `(print (read-from-string "foo"))` 27,687 / 13,910 ->
  32,646 / 15,480, a computed `find-symbol` 18,452 / 11,541 -> 19,286 / 12,192.
- **What the use costs a program over the `rontolisp:` spelling** (2026-12-29, P1, raw / `gzip -9`): 15,269 /
  7,745 -> 15,525 / 7,881 for one that prints (the bare printer), 49,734 / 22,896 -> 51,824 / 24,050 for one that
  reads at run time.
- **A run-time read there** (`injectReadHome`): `%read-home` looks a token up among the names `cl-user` has
  (`grayNamesOfClUser`), a quoted list; `intern` in `cl-user` cost 5,954 B more, the names packed in one string 129.
- Limits: a name the program only builds or reads at run time, in a program that spells none, is `cl-user`'s own on
  all four; `(find-package (f))` of `sb-gray` in a program that does not name it is nil on the compile paths.

Pinned by `PackageResolverTest#aGrayStreamNameIsTheProtocolsInAClUserThatDefinesNoneOfItsOwn`,
`LispEvaluatorTest#grayCharacterOutputStreamTakesTheWholeOutputProtocol` and ci-spec
`eval-of-a-stream-operator-reaches-a-gray-stream` (SBCL-checked).

## The prelude splice selects by SYMBOL, not by member name
`LispPreludeLibrary.process` selects on a `new PackageResolver().resolveProgram(program)` copy;
member-name matching took alexandria's own `alist-hash-table` for a program definition of
`rl:alist-hash-table`. Deliberate asymmetries: entry-to-entry fixpoint edges stay member-matched
(prelude sources are resolver fixed points); a program throwing `LispPackageException` falls back to
member matching. Same shape as `LibraryDefunPruner` (`.kb/library-defun-pruning.md`). Pinned by
`LispPreludeLibraryTest`. The interpreter's lazy load (`LispPreludeLibrary.isPreludeFunction`)
matches the same way (`definedName`): member-matched, a shadowing `pkg::macroexpand-1` loaded the
prelude's signalling stand-in over the interpreter's. ci-spec `a-package-of-its-own-compile-keeps-cls`.

## UserMacroExpander resolves through its own evaluator's resolver
`UserMacroExpander.expand` resolves every top-level form via `macroEval.resolvePackages` before
matching, so a `defmacro` under `(in-package P)` registers its canonical name.
`in-package`/`defpackage` update the macro evaluator's state but are kept VERBATIM for the compilers.
**A form the walk did not change keeps its ORIGINAL spelling** (compared by `print()`): a canonical
form is not always re-resolvable (a `cl:` symbol canonicalizes bare, which a no-`cl` package reads as
its own). Expansions emitted there are re-spelled `cl:` (`requalifyShadowedClNames`).

## `load`/`load-system` scope `*package*`
`PackageResolver` has a package stack (`pushPackage`/`popPackage`). Interpreter: `LispEvaluator.loadFile`
pushes/pops in `finally`. Compile path: `LoadInliner.spliceFile` brackets a spliced file with
`(%push-package)`/`(%pop-package)` (`LispNames.PUSH_PACKAGE`/`POP_PACKAGE`) ONLY when it has a
top-level `in-package` (`selectsAPackage`), so plain files splice byte-identically. Files are read a
form at a time ([readtables.md](readtables.md)), so the push goes in front of the FIRST `in-package`
(`PackageBracket`); a leaf shim's forms keep the old placement. Tests: `LispEvaluatorAsdfTest`,
`LoadInlinerTest`.

## `*package*` is a DYNAMIC variable -- two faces, kept in step
CL reads `*package*` when a form RUNS; folding a value-position `*package*` is wrong inside any defun
that outlives its file.
- **Value**: the package KEYWORD (`:CL-USER`), so `eq` with `find-package`, `package-name`, `eq`
  hashing, `(typep * 'package)` and printing work. `#.*package*` splices the keyword.
- **Resolver**: a value-position `*package*` resolves through the generic cl-symbol path; `(in-package
  P)` leaves `(setq *package* :P)` (`packageAssignment`), `%pop-package` the same for the saved one.
  Top-level forms run in resolution order, so the states agree at every top-level point.
- **Interpreter**: the variable IS the resolver's current package -- ONE cell, so `intern`, `read`,
  lazy macro expansion and the program's value cannot disagree. A top-level `(setq *package* ...)` makes the interpreter resolve the
  NEXT form there (compile paths resolve the file up front -- documented divergence). A binding of
  it, by whatever binds a special, is a push on the package stack
  (`.kb/dynamic-special-variables.md`, "The two hand-rolled precedents"); one without a value
  (`(progv '(*package*) nil ...)`, which SBCL's package lock refuses) moves nothing, so `boundp`
  stays T there where a compiled program answers NIL. Pinned by
  `LispEvaluatorTest#packageVarIsReadWhenTheFormRunsNotWhenItIsResolved` and ci-spec
  `a-bare-symbol-prints-qualified-where-the-package-reads-another`.
- **Compile paths**: `LispMacroExpander.injectMvSpillGlobal` prepends `(defvar *package* :cl-user)`
  only when the program READS it (anything but the top-level `setq` shape, or `with-standard-io-syntax`)
  (`.kb/dynamic-special-variables.md`). A program that only switches drops its assignments and stays
  byte-identical -- unless its PRINTER observes it (`.kb/pretty-printer.md`).
- **`with-standard-io-syntax`** binds `*package*` to `:cl-user` (`.kb/pretty-printer.md`,
  "`with-standard-io-syntax`").

**`KEYWORD` is no registry entry, and every operator has an answer for it** (`operandPackage`): its
canonical name is `keyword`, and `PackageRegistry.find` answers null. As SBCL 2.2.9: `export`/`unexport` of a
keyword, `import`, `shadow`, `shadowing-import` and `unuse-package` answer `T` and change nothing, `unintern`
answers whether the symbol is a keyword, `export` of any other symbol is a `package-error`; under
`(in-package :keyword)` a bare symbol reads as a keyword. `use-package` into it is a `package-error` for any
package (CLHS: it cannot be supplied); SBCL names the first conflict and takes an empty package.

**A user macro called inside a FUNCTION BODY expands with the package that body was READ in**
(`LispLambda.readPackage`, `Environment.lexicalPackage` inherited down the scope chain, swapped in
`expandMacroCall`), as CL expands while compiling that file. A macro body's own text is its defining
package's (`UserMacro.definitionPackage`). Outside every body (and for `eval` from a function,
`macroexpand`) the current package. Both halves are load-bearing (let-plus's `&structure` in
cl-colors; fast-http vs trivia's top-level `lispn:define-namespace`). Walks run at code-run time take
the same package (`expandAllAtSite`: `macrolet`, `flet`, `symbol-macrolet`, `with-slots`).
**The swap only reaches what is homed DURING the expansion**: `intern` and every interpreter runtime
read (`read-from-string`, `read`, a readtable view) via `LispReader.symbolHome`
(`Environment.setReadSymbolHome` -> `PackageResolver.readSpelling`). Reader-synthesized symbols
(`ReaderSymbols`, [defmacro-backquote.md](defmacro-backquote.md)) and `#.` values are not homed; a
token with an unknown package qualifier keeps its spelling. Compiled: `.kb/read-load-streams.md`, "A
symbol token reads in the current package". Pinned by
`LispEvaluatorTest#evalMacroCallInAFunctionBodyExpandsInThePackageTheBodyWasReadIn`, ci-spec
`expansion-time-read-homes-in-the-macro-package`,
`LispEvaluatorTest#loadEvaluatesFileAndReusesDefinitions`, `TriviaE2eTest`, `SxqlE2eTest`.

## The REPL prompt IS the current package
`ReplBuffer.prompt` asks `LispEvaluator.currentPackageName()` before every line, for both REPL
drivers; the continuation line is blanked to the same width. Pinned by
`RontoLispCliTest#{replEchoesEveryValueOnItsOwnLine,replPromptNamesTheCurrentPackage}`; every
`doc/*/**` transcript shows the prompt except `compiling/self-hosted-repl.md`.

## Assorted standard names
- `invoke-debugger` calls `*debugger-hook*` under a nil binding; an uncaught error does not, so a
  hook cannot observe one.
- `do-symbols` / `do-external-symbols` (interpreter: views of `accessibleEntries`; compiled:
  `%do-symbols-list`) spell **every symbol as code spells it**, so an enumerated symbol is `eq` to
  `find-symbol`'s answer and a doubly accessible name is listed once. `t`/`nil` come back as the singletons wherever a symbol is
  answered by name (`LispEvaluator.symbolOfSpelling`; compiled: `.kb/symbol-runtime-api.md`, "The
  spelling-identity model").
- **A `cl:`-qualified read-time constant**: `LispReader.readSymbol` substitutes `nil`/`t`/`pi`/... before
  resolution, so `unqualifyClConstant` strips a `cl:`/`cl::` qualifier for exactly that set
  (`CL_READ_TIME_CONSTANTS`). ci-spec `missing-cl-names`.

## Runtime tier
- A runtime package is created EMPTY (use list, nicknames upcased) and grows a member table. Only
  runtime-tier packages rename; read/compile-time ones signal `package-error` (baked spellings would
  orphan), and so does deleting a built-in. A compiled program deletes a package it defines by hiding
  it ("Run-time packages on the compile paths"). **The tier a `defpackage` product lands in is decided by WHO resolved it**:
  `resolveProgram` (compile path, spellings baked) mints read/compile-time packages, a lone `resolve`
  (interpreter, live registry) mints runtime ones. A modifying `defpackage` keeps the tier; a package
  the compile image made by code is read/compile-time ("The compile image's packages"). Failures are
  catchable, the offending designator in the `package` slot (`package-error-package`).
- Interpreter: natives over the live registry (a lone `resolve()` never folds an unknown name; only
  `resolveProgram` folds, and only when the program cannot mutate). Compiled: prelude defuns over the
  injected `%baked-packages%` plus the mutable `%runtime-packages%`. Same signals and reason strings.
- **A row's symbol columns** (accessible, externals, imports, shadows) are ONE string each, front-coded by
  `macro/PackedSpellings` and decoded by `%split-packed`: data-segment bytes, not top-level body bytes
  (`.kb/wasm-function-body-size.md`). `injectBakedPackageTable` writes nil for a column no function of the
  program reads: a new reader joins its condition.
  - **The accessible and the external symbols stand in the rows they are read of** (`BakedPackageColumns`):
    every row for `%runtime-export-op` and `%runtime-external-find`, and for a walk the one its literal
    designator names. A walk reads every row where the run decides the package: a computed or omitted
    designator (so in `%package-symbols-where` and `%package-iterator-entries`), a nickname some package has
    for itself, a program that can make or rename packages, a JVM host or fragment. A table that only walks
    of named packages read has no other row (-540 B raw). The scan sees the operators unexpanded: **an
    operator that lowers to a walk joins `notePackageWalks`**, and a definition that walks any
    package is spliced by its callers alone. Pinned by
    `LispMacroExpanderTest#theBakedPackageTableCarriesTheColumnsItsReadersRead` and a
    `PackageWalkDesignatorFixture` program (four backends).
  - Raw / `gzip -9`, 2026-12-25: one `do-external-symbols` of a package the program names, P1 57,634 / 37,123
    -> 25,148 / 10,678, at the size level 45,817 / 33,409 -> 22,507 / 9,933; hello-ningle (cl-ppcre loops
    over its own externals as it loads) 1,009,477 / 423,463 -> 977,510 / 400,420, its table 782,651 -> 569
    characters, the lookups' rows counted in ("A package known whole").
  - Not made: the accessible column without the inherited names, the walk adding the externals of what the
    package uses. 4,335 names of 7,271 stay, but the data pack stores a repeated name once: -66 and -104 B
    raw at the size level, -223 and -291 at the default one, for an `apropos-list` and a computed
    `do-symbols`, before the code that merges.
  - The marks start at `0`. At a space, a `#` came before a name starting with `C`, and a program that
    reads took it for a `#C` literal: the complex runtime, +2.2 KB.
  - An import is one spelling at its home. As quoted `(member . home)` pairs the 72 rows' cost a walking
    program 52 KB raw: a constant is code, a global and data. `%do-symbols-list`'s error text cost it 85 KB
    more while it was a computed control string, which brings the `format` renderer.
  - Before (every column written, decimal length prefixes) and after, 2026-12-24, P1 raw / `gzip -9`: one
    `make-package` 257,216 / 102,617 -> 181,023 / 70,801 (JVM classes 733,332 -> 493,140), one
    `do-external-symbols` 203,286 / 86,626 -> 56,708 / 37,439 (750,440 -> 465,228); the Workers hello-clack
    581,426 / 251,692 -> 534,098 / 230,664, hello-tiny-routes 605,957 / 263,335 -> 555,579 / 240,909,
    hello-ningle 1,138,374 / 467,314 -> 1,079,910 / 439,834.
- **No scan of the tables calls a function through a variable** (a `find-if` or a `remove-if` does): the
  dispatch gate takes that for a call a symbol may arrive at, and the table spells every function of `cl`
  (`.kb/optimize-dead-code-elimination.md`, "A package walk's spellings count as spelled"). The one
  `make-package` 181,023 / 70,801 -> 55,679 / 31,771, with a literal `find-symbol` and `intern` 181,876 /
  70,930 -> 65,613 / 35,470. Pinned by
  `WasmLispCompilerTest#aComputedFindPackageSiteDoesNotCarryItsOwnCopyOfThePackageTable`.
- **A lookup asks a table, a walk unpacks the column.** `%baked-symbols` decodes a column on its first
  lookup into an `equal` table of `(name symbol)` cells, kept under the row's cons:
  `%runtime-external-find` (what `find-symbol`, `intern`, a read and the printer ask of a package a
  runtime one uses), `%baked-import-redirect`, `%baked-export-check`, and `%standard-name-p` where the
  externals travel. The answer is the cell, never the symbol: `cl` exports `NIL`. `%do-symbols-list` needs
  the order. Pinned by `LonePackageOperationFixture` and, by source shape, the walks' test below.
  - CPU s, 2026-12-24, alternating, start-up included, before -> after, P1 / component / JVM: 2,500
    `find-symbol` of five names 7.8 / 7.0 / 9.0 -> 0.05 / 0.06 / 0.8, `intern` 5.5 / 5.6 / 7.5 ->
    0.05 / 0.05 / 0.8, a read of five names 500 times 10.0 / 11.8 / 9.6 -> 0.06 / 0.06 / 0.9, 2,500
    `export` 5.2 / 5.2 / 5.9 -> 0.05 / 0.06 / 0.9; 200 `do-external-symbols` of `cl` 0.74 / 0.62 / 4.0
    -> 0.61 / 0.65 / 4.0.
- **One gate predicate**: `runtimePackagesMutable()` (a `make-`/`delete-`/`rename-package` reference
  outside quoted data AND outside a `defpackage` -- an exported `make-package` is just a name), the
  `Ctx` flag follows it, and lowerings consult the runtime table only then; other programs stay
  byte-identical. The support entries (`%runtime-packages%`, `%do-symbols-list`, `%split-packed`,
  `%package-symbols-where`, `%package-spelling-normalize`, `%baked-import-redirect`,
  `%baked-package-find`, `%runtime-package-find`) are selected by surface reference
  (`referencedBySurfaceForm`) and rooted in `LibraryDefunPruner` the same way. That includes
  `string<` (the sorting lowerings and the `#'list-all-packages` wrapper), selected by a mutation
  reference.
- **`%baked-packages%` is injected when a form READS it** (`needsBakedPackageTable`, on the spliced,
  pruned program), never by an operator-name list (which missed `shadow`/`shadowing-import`/
  `unintern`, reaching it through `find-package` -> `%baked-package-find`). An unknown
  designator is `package-error` `OP: no such package: X` on every backend. Pinned by
  `LonePackageOperationFixture` (interpreter / JVM / WASM) and ci-spec `lone-*` cases.
- **They signal it through `%no-such-package`** (`find-symbol` and `intern` inline, `No such package: X`),
  whose `package` slot holds the designator as given, as SBCL's does: a string for a name `defpackage`,
  `in-package` or a local nickname spells, a keyword for the package an error is about that exists.
  SBCL 2.2.9 folds a LITERAL keyword of `find-symbol`/`intern` to a string; ours is as given there too.
  - A keyword of the upcased name cost a module `string-upcase`'s tables, 4.6 KB raw: a computed
    `find-symbol` behind a handler, P1 raw / `gzip -9`, 39,932 / 19,936 -> 35,825 / 18,135, an evaluated
    `defpackage` 400,451 / 126,209 -> 387,506 / 123,621 (2026-12-25). The text is two nested
    `%string-concat` over `%string`: `concatenate` cost 3.5 KB, and `%princ-piece` 2.3 KB in a module that
    prints strings alone, whose printer then takes any value. `%string-concat` takes two arguments; three
    compile to a call-time `program-error`, which measures small.
  - P1 raw, 2026-12-25, against a plain `error`: no handler -233 to +36 B; behind a handler a walk
    -336 to -97, `package-name` or a computed query +410, a folded query +125 (the class).
  - The queries lower after the scans, and their always-injected wrappers spell them, so neither name may
    be one of `PACKAGE_ERROR_SITES`: the class went into every program with a handler (+76 B). The
    lowering calls `%no-such-package` where a query's surface spelling spliced it, else a plain `error`
    (a query reached only through a computed name).
  - `%package-error` / `%file-error` hand their text to `%error` unbound where no handler can see the
    condition: outside EH mode `%error` traps without evaluating it.
- **`export`, `unexport`, `import`, `use-package` and `unuse-package` look up every package they name
  before they change anything** (`%require-packages`), in SBCL's order: the packages to use before the one
  that is to use them, `unuse-package`'s after it. `make-package` looks `:use` up between the conflicts of
  the name and of the nicknames.
  - **A taken name or nickname and an `import`'s conflict are correctable** (CLHS): `cerror` in the prelude,
    `LispEvaluator.signalContinuablePackageError` on the interpreter (`PackageNameTakenException`,
    `PackageResolver.importConflict`). Continuing answers the package there is, leaves the nickname out, leaves
    the symbol out. SBCL empties the package of the name instead, and for `import` has restarts of its own names.
    A program that names no restart function compiles the same bytes as with `error`. Pins: ci-spec
    `runtime-package-api`, `runtime-package-export-unexport-unintern-checks`.
  - **The symbols are checked before the package** (`%require-symbols`: a symbol, a string or a list of them, a
    dotted end the `LIST` type-error of the `dolist`; `shadow` and `unintern` in their defuns). A literal
    operand needs no check (`checksSymbols`); outside EH mode none is made, as by `%check-symbol`. SBCL looks
    the package up before the elements of a list, answers a `package-error` of package `NIL` for one that is no
    symbol, and takes no string.
  - A program of one computed `export`, P1 raw / `gzip -9`, 2026-12-25: without a handler the same bytes,
    behind one that prints the condition 3,388 / 1,810 -> 16,516 / 7,003 (the first condition it can print
    brings the printer), into a computed package 19,179 / 9,328 -> 19,326 / 9,375.
  - A program that can mutate packages always checks, in the helpers below. Any other leaves the check
    out where the package is not named, is `*package*`, or is a literal of its table (`packagesToLookUp`).
    The prelude's selection asks the same before a table exists, over `cl` and `cl-user` alone
    (`looksPackagesUp`), so a program whose calls name those keeps its bytes. One that only quotes an
    operator's name keeps its size; its strings move.
  - `%REQUIRE-PACKAGES` is an `ImplementationNames` entry, not a `cl` internal: only the expression
    compilers emit it.
  - P1 raw / `gzip -9`, 2026-12-25: a program of one computed `export` 1,530 / 930 -> 7,826 / 3,365, behind
    a handler 2,347 / 1,329 -> 11,549 / 5,976 (it answered `t` for any name). The Workers at the size level, on
    the merged tree: hello-clack 490,716 / 220,775 -> 490,693 / 220,902, hello-tiny-routes 510,241 /
    230,314 -> 510,170 / 230,248.
  - `use-package` with a target that may be missing or `KEYWORD` calls `%use-package`, which checks both; a
    program of one computed target 7,188 / 3,075 -> 7,220 / 3,090 (P1, 2026-12-25).
- **The operators of a program that can make packages are three helpers, by what each reads of the table**:
  `%runtime-package-op` (`import`, `shadow`, `shadowing-import`, `use-package`, `unuse-package`: no symbol
  column), `unintern` (the externals: its conflict check) and `%runtime-export-op` (the accessible symbols of
  every package: `%baked-export-check`). `%defpackage-run` exports through `%runtime-export`.
  `bakedPackageColumns` asks which of them the program defines.
  - Their texts spell a symbol through the raw `%prin1-to-string`, canonically whatever `*package*` reads, as
    the interpreter's do. The surface `prin1-to-string` beside a `*package*` default brought `%print-cased`,
    5 KB, into a program that prints nothing.
  - P1 raw / `gzip -9`, 2026-12-25: `(shadow "X" "NOPE")` alone 63,920 / 36,353 -> 7,411 / 4,085; one
    `make-package` with a `shadow` 83,001 / 42,078 -> 62,698 / 33,724, with an `import` or a `use-package` the
    same, with a computed `export` 84,239 / 42,394 -> 75,686 / 40,267; an evaluated `defpackage` 399,326 /
    120,262 -> 391,721 / 116,574. A program without these operators and the Lisp Workers keep their bytes.
- **A program that makes no package gets `shadow`, `shadowing-import` and `unintern` that check their operands
  and answer** (`LispPreludeLibrary.FROZEN_PACKAGE_SOURCES`, by `mutatesPackages`): every package is one of the
  source, and `unintern` is true of a keyword in `KEYWORD` alone. P1 raw / `gzip -9`, 2026-12-25:
  `(unintern 'car "NOPE")` 28,515 / 22,824 -> 5,752 / 2,815 (the class 476,845 -> 22,596), `(shadow "X" "NOPE")`
  6,066 / 3,907 -> 5,787 / 2,823.
- **The interpreter's natives signal through one seam**: `LispEvaluator.apply` turns a `LispPackageException`
  or a `RuntimePackageException` a built-in throws into a `package-error` (`packageError`), a `type-error`
  where it holds the value that names nothing (`noDesignator`: `(eval '(in-package 42))`). A native that
  reaches the resolver catches neither; one that escapes ends the program past every handler.
- **A use list or an import may name a package that is gone** (deleted, renamed) or `KEYWORD`: the resolver's
  walks ask `PackageRegistry.find`, not `get`, which throws. The colon of a gone package's symbol is what it
  exported last (`externalsOf`).
- The enumeration universe (`do-symbols` lowering, `find-all-symbols`, `apropos-list`,
  `do-all-symbols`, `with-package-iterator` via `%package-iterator-entries`) is one walk:
  `%package-symbols-where` over `%do-symbols-list` rows. Keywords are never listed (no keyword table).
  A runtime entry enumerates its members plus its uses' externals. The walk interns names the program
  never spells, so the funcall-dispatch gate reads the table's spellings whenever the program defines
  `%split-packed` (`RuntimeNameProducers.packageWalkSpellings`,
  `.kb/optimize-dead-code-elimination.md`). **Both dedups are `equal` hash tables, never a scan**
  (scans made a walk quadratic in the corpus): pinned by source shape,
  `LispPreludeLibraryTest#thePackageWalksDeduplicateThroughATableRatherThanAScan`. What a walk costs
  now: splitting/interning rows (linear) and a table lookup per distinct row in `%baked-import-redirect`.
- Residual divergences (documented on the reference pages): compiled `find-symbol`/`intern` BUILD a
  spelling for a name the registry cannot place in `cl-user`, in a pre-seeded package (`PKG:NAME`,
  an internal symbol's its own: `.kb/symbol-runtime-api.md`, "A symbol has one name") and in a
  package not known whole ("A package known whole"); `symbol-package` compiled reads
  the home off the spelling (`%symbol-home` plus the standard-name table), so an uninterned symbol
  keeps its old home (not after an `unintern` from a runtime package: "Run-time packages on the compile paths");
  `--no-gc` refuses the tier.

### Run-time packages on the compile paths

**Decision: a literal `defpackage` below the top level is defined when the program compiles; where it
stands it answers the package.** `PackageResolver.definedBelowTheTopLevel` runs `resolveDefpackage` at
the point of the walk (a top-level one's tier, its spellings baked), so the forms after it spell its
symbols -- what SBCL's source `load` and the interpreter see, the forms read after the enclosing form
ran. ANSI's `set-up-packages` and `report-and-ignore-errors` wrappers are this shape. The macro-time
evaluator's resolver does the same while it reads (`definingNestedPackages`), or a later spelling
fails in the macro pass first; it counts as directive resolution, so no `%image-packages` marker.
Divergence: `find-package` answers the package before the enclosing form ran (as for an image
package). Rejected: a runtime-tier package (its spellings are unknown when the program compiles; the
`dsn::x` tests and every literal clause name need them).

**A compiled program deletes a package it defines by hiding it.** `delete-package` moves the
`%baked-packages%` row to `%deleted-packages%` when the name is in `%program-packages%` (injected
beside the table, `PackageResolver.programPackageNames`: not `isBuiltinPackageName`); a built-in
still signals. Every row reader (`%baked-package-find`, the walks) stops seeing it untouched. What
answers from compile-time constants asks `%package-deleted-p` (injected with the `%find-package`
helper, which a deleting program always carries): the baked half of `find-package`,
`list-all-packages`, `package-used-by-list`; and `resolveProgram` folds no literal `find-package` of a
program package (`programDeletesPackages`). In such a program a nested `defpackage` becomes
`(%defpackage-run '("NAME" (:OPTION "DESIGNATOR"...)...))`, which moves a deleted row back: the
program's own definition returns (symbols are spellings, so one read before the deletion is the
package's again; CL mints new ones). Gate: `delete-package` referenced (`LispMacroExpander.deletesPackages`
reads the spliced defun); a program without it is byte-identical, make-package/rename-package users
included (measured 2026-12-03: examples/console, a make-package + do-symbols program, a run-time `load`
and read+eval program, P1 and component).

**`eval` of `defpackage` / `in-package`**: rows in `eval-macros.lisp` call `%defpackage-run` /
`%in-package-run`. A program carries them where its data spells the directive or it evaluates a form it
reads, so a run-time `load`ed file's directives run (`.kb/eval-runtime.md`, "Package directives", for
the price). Such a program opens no `leavesClUser` gate (`.kb/symbol-runtime-api.md`): its one-argument
`intern` homes in `cl-user` under a package a form it read made current. Its printer follows the package
(`.kb/pretty-printer.md`, "An evaluated `in-package`").
`%defpackage-run` parses and validates as `validateDefpackageShape` (program-error), then: a hidden
row comes back; a live read/compile-time package is answered as is; anything else becomes (or grows)
a runtime package via `make-package`, `%runtime-member-op` and `%runtime-export`, CLHS order (shadow, shadowing-import,
use, import, intern, export). A missing `:import-from` member offers `continue` (interns it), as on the
interpreter. `%DEFPACKAGE-RUN` counts as a mutation for both gates (`referencesRuntimePackageMutation`,
quoted too, since the row quotes it; `LispPreludeLibrary.mutatesPackages`).

**`symbol-package` after `unintern`** (runtime package): `LispMacroExpander.injectUninternedSymbolPackage`
wraps the spliced `symbol-package` in a program carrying `unintern` and `%runtime-package-find`: a home
that is a runtime entry no longer holding the symbol answers nil, as the interpreter's tombstone.

Cost (wasm P1, 2026-12-03): make-package + delete-package +985 B (the deletion-aware lookups);
`(eval '(defpackage ...))` +17 KB (`%defpackage-run` and the runtime ops it pulls).

Measured 2026-12-03, ANSI `packages`, suite `ca06bd9`, both compile paths alike: 298 -> 429 / 499
passing (the interpreter 443), the tests the interpreter passes and they do not 145 -> 14, none lost. Pinned by ci-spec `a-package-directive-below-the-top-level-or-handed-to-eval` (agrees with
SBCL), `PackageResolverTest#defpackageNestedIsLeftVerbatimForTheRuntimeTier`.

### Compiled lookups answer through the registry

A 2-argument `find-symbol`/`intern` into a read/compile-time package must answer the symbol the
registry reaches (inherited, imported, re-exported), not a build homed in the asking package:
- **Literal name and package**: folded to `PackageResolver.bakedAccessible` whenever it differs from
  the build, status too (`expandFindSymbolStatus`).
- **Computed name or designator**: `LispMacroExpander.injectBakedAccess` prepends `%baked-access%`
  rows (`PackageResolver.bakedAccessRows`) with `%baked-access`, which answers `(SYMBOL . STATUS)`. A row
  is `(K TEXT OPEN . USES)`, a default left off its end: K the keyword `find-package` answers (every
  reader has asked it, so no nickname travels), TEXT the present entries differing from the build and, in
  the row of a used package that is not known whole, its exports at their true home, USES the packages
  whose external symbols answer a name TEXT lacks. **USES left off means `cl` alone; a package that does
  not use `cl` names itself there**, which finds nothing new. OPEN: "A package known whole".
  `%baked-table` decodes TEXT into an `equal` hash table on the first lookup and puts it in its place.
  A literal-designator site ships its package's row; a computed designator (or `uiop:symbol-call`) ships
  every PROGRAM package's and `cl-user`'s, NOT a pre-seeded shim's (uiop alone re-exports hundreds) --
  computed lookups in shims keep the shim spelling, but for the re-exports the program holds of a shim it
  names where it reads (`BakedSymbolAccess.readsReExportsOf`). The package-walk normalizer is exempt.
- **TEXT is `PackedAccess`**: a mark, one control character, before each item and nothing else, so a name
  costs one character beside its own. A mark is the length shared with the name before it, or the head
  of a group -- status and spelling prefix written once, or one symbol for all the names after it (a
  nickname). A name holding a control character is not packed, and its package not known whole. The
  decoder is the one user of the string runtime in a small program: `%string-code` / `%substring` /
  `%string-concat` and counters declared in a range (exact i64 locals at the default level) make it
  274 B there, where `subseq` / `concatenate` / `char` cost 649 B and 4.6 K of runtime (2026-12-25).
  **Not `%split-packed`**: `RuntimeNameProducers.packageWalkSpellings` keeps every packed name's
  function in a program that defines it.
- **A computed designator is one defun, `%symbol-cell`**, the value half its `car` and the status half its
  `cdr`; `%symbol-in-package` is the one of a program without rows. Where both are read the cell is bound
  once (`SymbolCellLookups`): the multiple-value lowerings take no compile context, so the designator is
  marked for them ahead of `injectMvSpillGlobal`, `(%cell-package P [FIND])`. The mark is `P` wherever it is
  compiled, and the operator keeps its name: another in its place would hide a symbol builder from the
  passes that look for `intern` (`RuntimeNameProducers`, `RuntimeFunctionNames`). Two lookups stay in a
  program that can make packages when it runs (a member table is asked first), in one without rows and on
  the interpreter. A function's tail publishes both values: one whose status nobody reads binds the symbol
  (`%symbol-in-package`, `%read-home`, `asdf.lisp`'s `%asdf-operation-named`). The tail of a marked call
  binds the status ahead of the symbol (`settleTail`): read inside the published list, it stays behind
  where no caller asks for the values, 5 B more than two lookups.
- **The build is the internal symbol in a package the program defines**: `permissiveAnswer` is
  `PKG::NAME :internal` unless `PackageRegistry.isBuiltinPackageName` (shims keep `PKG:NAME
  :external`), so a run-time `(intern "DATA" :p)` is `eq` to `p::data`. Literal names fold exactly
  (`BakedSymbolAccess.programPackage`); a computed name in a literal package builds `PKG::` when the
  row travels or the package answers nothing (`internalBuild`); a computed designator asks
  `(%program-package-p K)` and builds under `K`'s own name (nicknames land on the same symbol).
  That defun reads the status of `K` in the designators' row.
  `PackageRegistryTest#everySeededPackageIsABuiltinPackageName` keeps the builtin list complete.
  Cost: a computed lookup carries every program package's exports (hello-clack +17 KB, table 4.4 ->
  20.7 KB). Restricting to exports the program spells was rejected: an unreferenced export would print
  `P::X`. Pinned by ci-spec `intern-of-an-internal-name-is-the-read-symbol`,
  `LispMacroExpanderTest#aComputedDesignatorCarriesTheDesignatorsAndTheRowOfEveryPackageItMayName`.
- Standard names travel as their own layer -- next section.

A program with no served row is byte-identical. A computed lookup into a package WITHOUT a row, in a
program with rows, pays an extra probe. Pinned by `InheritedFindSymbolFixture` (four suites), ci-spec
`find-symbol-of-an-inherited-name`,
`LispMacroExpanderTest#{injectBakedAccessLeavesAProgramNoRowServesUnchanged,injectBakedAccessServesAComputedLookupInAPackageThatUsesAnother,thePackageWalkNormalizerAloneCarriesNoRows}`.

### A package known whole

**A compiled `find-symbol` answers nil for a name `cl`, `cl-user` or a package of the program's own does
not have, and an `intern` adds the name to what it has.** Consumer: sxql's `find-make-op` falls back to
a function operator only on nil (every `(:count ...)`, `mito:count-dao`).

- **Known whole = the macro-time reader read everything in it.** A program that asks carries the
  WHOLE marker `(%read-symbols t ROW...)` (`PackageResolver.wholeReadSymbolsMarker`). The compilers'
  resolver reads it before it resolves; a name it then mints in a package that the marker does not
  list makes the package NOT known (`unlistedReads`, `knowsEveryMember`): source the reader did not
  record read into it. A name the implementation wrote into the form does not count
  (`isWrittenByAPass`: a `%` name, or `__` and a lower-case letter, how every expansion spells its
  temporaries), nor one the `defpackage` declares. A `format` rewritten for Gray streams ahead of the
  resolver (`__format_arg0`, ANSI `find-symbol.1`), a `destructuring-bind` a code walker expanded
  (`__ll_cell_A`) and `CurrentPackageIntern` (trivia.level2.impl) each ended a package's being known. The
  temporaries of a Clojure file a program loads into the package are read with it, so they are listed: the
  interpreter's answer too. Never known: any package of a JVM host or fragment
  (`BakedSymbolAccess.linked`: each class read a part, and they share one `%symbol-cell`).
  Not told so: a seeded package, `cl-user` among them, into which the implementation's own source reads
  (the bullets below). `-Drontolisp.debug.unlisted-reads=true` prints the first unlisted name of each
  package.
- **Its row holds everything it has** (`AccessRow.whole`; a row that does not has OPEN `T` where some
  row does), and `%baked-access` answers a miss in it with the row's TABLE: every reader tells a hit by
  `consp` (`BakedSymbolAccess.answersTables`), a `find-symbol` answers nil, value and status, and an
  `intern` adds the symbol it builds (`%baked-note`), so the next lookup finds it and its own status
  is nil. `%symbol-cell` takes a third argument, true for a `find-symbol`.
- **Only the row of a package some site asks is whole** (`AccessSites.asks`): a `find-symbol` the compile
  does not answer or an `intern` whose status is read, naming the package. With a computed designator, or as
  `#'find-symbol`, it asks them all (`asksAny`). An `intern` whose status nobody reads asks none. The other
  packages keep the rows of a program that asks nothing, and such a program its bytes.
- **`cl-user` is whole where a site asks it for a name the compile cannot answer**: a computed name with no
  package, `cl-user` or a computed one, and a literal name it lacks in a program that interns or reads as it
  runs. The row is what the program's source read there and its `defun`s; a `%` name counts where the source
  spelled it. A literal name folds in any other program.
  - **A one-argument `intern` is the program's or the implementation's.** The program's becomes
    `%cl-user-intern`, which adds the name. The implementation's Lisp interns canonical spellings, the
    row's loader among them, and keeps the primitive, spelled over `(%home-spelling text)`:
    `CurrentPackageIntern.tellingInternsApart` over the `ImplementationNames` defuns,
    `LispMacroExpander.internOfSpelling` in a lowering. A dump spells the program's calls so too
    (`.kb/ir-dump.md`) and the pass takes that off, or a recompiled dump missed what it interned.
  - **An evaluated one-argument `intern` / `find-symbol` reads `*package*` too.** `CurrentPackageIntern`
    rewrites the program's own calls and `#'` designators where it leaves `cl-user`; the injected
    `BuiltinFunctionWrappers` wrappers an evaluated form calls as function values are spelled the same
    way under that answer (`leavesClUser` from `CompileFrontend.Result` to the backend builders; a
    direct builder asks `CurrentPackageIntern.leavesClUser(program)`). ANSI `reader`, 2027-01-02:
    interpreter 667, JVM and wasm 588 -> 662, none lost.
  - **A source the implementation has in a system's place records nothing in `cl-user`**
    (`PackageResolver.readingSubstitute`: the reader of the compile path, between a system's bracket and a
    file's, and the interpreter). It spells its packages and leaves its lexicals bare, where the source it
    stands for reads nothing. Recorded, they were nearly all of the 214 names of hello-clack's row, and the
    row cost it 1,022 B raw against 283 (2026-12-25).
- **`cl` is a whole row of the standard names** (next section), empty under a computed designator in a
  program whose sites cannot ask for one.
- **A seeded package answers nil for a literal name it lacks** (`seededLacks`, folded), and for a computed
  one under a computed designator where the program carries `COLUMNS` (below): `%baked-table` makes the row
  of a package without one, which uses `cl` if the program defines the package and itself otherwise. So the
  rows written are those of a package that is not known whole, of `KEYWORD`, whose every name is a symbol,
  and of a seeded package that uses `cl` (`asdf`: `(:ASDF "")`). Asked of every symbol
  `with-package-iterator` lists, `find-symbol` answers what the walk says in `cl`, `cl-user`, `asdf`, `uiop`,
  `rontolisp`, `closer-common-lisp` and a package of the program's, on the four backends (2026-12-27; `cl`
  2026-12-30).
- **Two sources** (`PackageResolver.WholeRows`). `ROWS`: every present name in the row's PRESENT
  string. `COLUMNS`, where `%baked-packages%` already carries the accessible symbols of every package
  (`carriesSymbolColumns`): `%baked-access-column` reads the package's row there into the table --
  each spelling holding a colon or named by the external column, external there, internal where the
  spelling starts with the package's name, else inherited -- and the `%baked-access%` row keeps
  only what that answers otherwise (an import, a bare spelling), no uses. **`columnAnswers` says in
  Java what `%baked-access-column` does in Lisp: change both.**
- **A symbol no reader read** joins the row (`ownSpellings`): the name of every top-level `defun`
  after `expandTopLevelDefinitions` (a `defstruct`'s constructor, copier, predicate and accessors;
  not a `%setf-` writer, not a method body) and a literal name a site interns. The interpreter's twin
  is `definedInImage`.
- **A literal name the registry does not answer** reads the row when the program runs (an `intern`
  may have added it); one it answers still folds.
- **Run-time interns reach the table through the lowering alone.** Measured on the four backends and
  SBCL (2026-12-25): `eval` of an `intern`, a read of `p::x` and one under a bound `*package*`
  (`%read-home`, always there where a program that defines a package reads), `#'intern`,
  `apply 'intern`, `gentemp`, a `(setf symbol-function)` under an interned name.
- **A creation form a `make-load-form` method answers is spelled for the package its literal sits in**
  (`LoadFormSubstituter` via `requalifyShadowedClNames`, `.kb/make-load-form.md`), so it mints no name
  there and a package holding one stays known whole (`StandardNameLookupFixture`).
- **Limits**: a computed name in a seeded package without `COLUMNS` keeps the build. A whole row is 432
  names for `uiop`, 460 for `asdf` and 150 for `rontolisp` (2026-12-25), and the ASDF runtime's own
  `(find-symbol name :asdf)` would put `asdf`'s in every program that keeps `asdf:operate`. A literal
  `find-symbol` there does not see a name a computed `intern` made. The status of a one-argument `intern` is read where a multiple-value form
  holds the call, else `:internal`. The enumerations do not list a run-time intern; a one-argument
  `(intern "P::X")` adds nothing to `P`'s table; a use or an import made when the program runs changes
  nothing.
- **Sizes** (2026-12-25, raw / `gzip -9`). `COLUMNS`, `--no-wasi --optimize=size`, on the merged
  tree: hello-clack 510,625 / 228,053 -> 508,070 / 225,198, hello-tiny-routes 531,259 / 238,766
  -> 527,462 / 234,373, hello-ningle 1,047,209 / 437,808 -> 1,041,815 / 432,766 (the rows of
  the program's packages are gone). The three read `ROWS` where no walk of theirs takes any package,
  and are smaller for it ("Runtime tier"). `ROWS`: a program of two sxql statements, Preview 1
  1,450,995 / 342,927 -> 1,462,733 / 352,341, the component 1,455,979 / 345,182 -> 1,467,724 /
  354,451, the JVM classes 3,466,632 -> 3,501,361 B (`%baked-access%` 24.9 -> 55 KB of text).
  The same bytes with and without it: hello-java, spring-di at the size level, a `cl-user`
  program of `find-symbol`s.
- **The rows front-coded** (2026-12-25, raw / `gzip -9`, `--no-wasi --optimize=size`), against a length
  character, the name, an index into a list of qualifiers and the status per entry: hello-clack 461,844 /
  199,250 -> 459,346 / 197,152, hello-tiny-routes 480,460 / 207,642 -> 477,268 / 205,081, httpbin-clack
  468,396 / 202,433 -> 465,873 / 200,106, hello-ningle 974,818 / 400,570 -> 967,391 / 394,280. Of 41 ci-spec
  cases that look a name up in a package of theirs, 19 are the same bytes and 22 smaller, by 94 B and more
  at the size level. A length counted from the space wrote `#CAR` for a name of three characters, which a
  program that reads took for a `#C` literal: two cases lost the complex runtime with it (-10,964 and
  -4,275 B). (`PackedSpellings`, the `%baked-packages%` columns still.)
- **All of it on one tree** (2026-12-25, `874c34401` against itself with the name lists as symbols, every
  column written and the rows not front-coded; same flags): hello-clack 488,276 / 219,961 -> 459,285 /
  197,140, hello-tiny-routes 507,832 / 228,938 -> 477,191 / 205,038, httpbin-clack 495,011 / 222,798 ->
  465,812 / 200,145, hello-ningle 1,007,755 / 423,022 -> 965,990 / 393,537. The same bytes: hello-java, the
  servlet Worker, spring-di at the size level.
- **`cl-user`, `cl` and the seeded packages answering nil** (2026-12-25, raw / `gzip -9`). The Workers at the
  size level: hello-clack 382,575 / 187,790 -> 381,930 / 187,577, hello-tiny-routes 398,361 / 195,458 ->
  397,672 / 195,290, hello-ningle 781,590 / 371,760 -> 780,685 / 371,275: the row of `cl-user` costs them
  less than the nicknames in the rows, `%cl-users%` and `%program-package-p`, a second status defun and an
  index of the decoded rows did. Of the 273 ci-spec cases that name a symbol or a package operator (P1) 193
  are the same bytes, 75 smaller (42,232 B in all) and 4 larger, each with such a lookup: +14,131 / +7,942
  a one-argument `find-symbol` that brings the names and the hash tables in, +2,420, +1,545, +174. Programs
  of one lookup: `cl-user`, a literal name it lacks 3,613 / 1,924 -> 896 / 647; a computed one 23,429 /
  12,681 -> 25,183 / 13,328; `"CL"`, a computed one 7,411 / 3,774 -> 23,428 / 12,670. The same bytes:
  hello-java, `Server.java`, a Clojure program, the size report's three.
- **The designators, `cl`'s names and the statuses in one table** (2026-12-25, raw / `gzip -9`, on one
  tree). The Workers at the size level: hello-clack 370,912 / 185,126 -> 368,231 / 183,241,
  hello-tiny-routes 386,423 / 192,758 -> 383,131 / 190,790, hello-ningle 756,943 / 365,846 ->
  751,021 / 361,428; httpbin the same bytes. P1: `mv-producer-function-return` 32,895 / 17,477 -> 28,731 / 15,733,
  `multiple-value-builtins-function-object` 149,759 / 62,952 -> 145,868 / 60,986,
  `uiop-package-lookup-half` 44,161 / 22,751 -> 36,948 / 19,441. Of 272 ci-spec programs with a package or
  a symbol lookup in them 38 are smaller, none larger, -114,533 / -45,403 in all.
- **Both values from one cell** (2026-12-27, medians of six): 200,000 `multiple-value-bind`s of a
  `find-symbol` with a keyword designator, user CPU, P1 0.16 -> 0.11 s, the JVM 0.61 -> 0.57 s with its
  start. The Workers at the size level, raw / `gzip -9`, with the two tails above bound: hello-clack
  346,546 / 174,642 -> 346,480 / 174,610, hello-tiny-routes 360,838 / 181,808 -> 360,677 / 181,636,
  hello-ningle 726,018 / 348,360 -> 725,948 / 348,346. The same bytes: httpbin, hello-java, `Server.java`,
  spring-di at the size level, the size report's.
- ANSI `packages`, the JVM and wasm: 463 of 499 pass (2026-12-27). Of `find-symbol`'s own, `find-symbol.4`
  fails: `keyword` answers a keyword for any name.
- **Only the asked rows whole, and fewer sites asking** (2026-12-27, `--no-wasi --optimize=size`, raw /
  `gzip -9 -n`). Three `find-symbol`s with a computed designator made every row whole in each Clack Worker,
  and none was needed: lack's `locate-symbol`, whose one call passes `'#:ql` (`ConstantCaseArmPruner`),
  uiop's `find-symbol*`, spliced with a `symbol-call` nobody calls (`.kb/uiop.md`), and
  `%asdf-operation-named`, kept by the text of an error message (`.kb/library-defun-pruning.md`).
  hello-clack 229,337 / 124,358 -> 213,637 / 115,647, hello-tiny-routes 240,668 / 130,240 -> 235,266 /
  125,535, hello-ningle 707,075 / 346,381 -> 672,803 / 326,540, httpbin-clack 235,536 / 127,022 -> 219,776 /
  118,463, httpbin-tiny-routes 250,742 / 134,973 -> 245,260 / 130,041, httpbin-ningle 709,452 / 347,500 ->
  675,429 / 327,424. The same bytes: httpbin, spring-di at the size level. Known whole beside a site that
  asks any package, `MAP-SET` alone had cost hello-ningle 46 / 221.
- Pinned by ci-spec `intern-of-an-internal-name-is-the-read-symbol`,
  `find-symbol-of-a-computed-standard-name` and `find-symbol-in-one-package-beside-an-intern-in-any` (SBCL
  agrees), `StandardNameLookupFixture`,
  `LispMacroExpanderTest#aPackageKnownWholeHasARowOfEverythingItHas`,
  `UserMacroExpanderTest#aProgramAskingWhatAPackageHoldsCarriesWhatItRead`, `MitoE2eTest`'s DAO
  round trip (`count-dao`).

### The standard names at run time

A standard name reached through `cl` under a computed name or designator must answer `cl`'s symbol
(consumer: `(funcall (intern (string-upcase op) :my-pkg) ...)` dispatch). One table serves
`symbol-package`, the lookups and their status:
- **The lookups read `cl`'s row** of `%baked-access%`, its names external, an inherited symbol of a
  package that uses it. The row's names come from `%baked-packages%` where that carries `cl`'s externals
  (`standardColumn`).
- **`%standard-name-p`** is that row where it travels (`STANDARD_NAME_ACCESS_SOURCE`), else a table of its
  own (`LispMacroExpander.standardNameDefinition`, prelude entry of `symbol-package`): the text of `cl`'s
  row, `PackageRegistry.standardNames` (`CL_EXTERNALS`, `while` included), and an end mark, in a global. The first
  call decodes it into an `equal` hash table that takes its place there; a literal in the body was a fresh
  string per call on WASM (`.kb/string-index-cost.md`). The decoder is the rows' loop with `t` for each
  name (`PackedAccess.nameDecoder`): the rows' own calls `intern`, which opens the gates of a run-time name
  in a program that only asks `symbol-package`. It reads by `char`, which a program mostly has: by the
  rows' `%string-code` it is a function more, +96 to +222 raw at the size level where `subseq` and
  `concatenate` are there too. Against a decoder over those two, raw / `gzip -9` (2026-12-27):
  `(print (symbol-package (read-from-string "car")))` P1 48,179 / 24,119 -> 43,210 / 21,992, the size level
  44,245 / 22,941 -> 40,824 / 21,189; a program of one `defun` asking it 25,746 / 13,634 -> 19,317 /
  11,122. Where the baked package table carries
  `cl`'s externals (`carriesClExternals`) the defun reads that row (`standardNameForms`): 4.1 K raw, 3.3 K
  `gzip -9` less than both.
- **A front-coded walk instead of a table was rejected**: allocation-free but reads many characters
  per lookup and was no smaller; only a toy without hash-table runtime would gain.
- **Gate**: `injectBakedAccess`'s site scan (`AccessSites`) enables standard mode for a site whose name
  can be standard (computed, or a constant spelling -- `(string '#:run)` cannot) and whose package can
  use `cl` (a literal one that does, a computed designator, the operators as function objects,
  `uiop:symbol-call`, a one-argument `find-symbol`, a one-argument `intern` whose status is read) or is
  `cl` under a `find-symbol`. Otherwise byte-identical.
- **Layered after the rows**: `bakedAccessRows(true)` keeps `cl` out of use lists but lists every name
  answering differently without it (shadowing members, imports into no-`cl` packages, re-exports).
  Order: row, then `cl`'s if the package uses it, then the build, or nil in a package known whole. A
  package using only `cl` has the row `(K "")`. An `intern` naming `cl-user` whose status nothing reads
  asks for none: the build spells a standard name as `cl` does.
- **`symbol-package`** is `%symbol-home` (spelling qualifier, `:cl-user` for bare) refined by the
  table; the package walks call `%symbol-home` only.
- **The 28 compositions are `cl` members** (`CL_COMPOSITIONS`, generated, not in `CL_SYMBOLS`;
  resolution recognizes them by `LispNames.isCarCdrComposition`): `cl` lists 979 externals (978 +
  `while`) on every backend, checked against SBCL (`CarCdrUniverseFixture`). Packed into every
  cl-using package's `accessible` row and `cl`'s `externals` row; generating them per walk was
  rejected (every universe reader would need it plus a "reaches `cl`" test, and the registry would
  keep two answers).

Cost: a toy without hash tables pays their runtime with its first computed lookup or
`symbol-package` of a read symbol. Pinned by `StandardNameLookupFixture` (four suites), ci-spec
`find-symbol-of-a-computed-standard-name`,
`LispMacroExpanderTest#{theStandardNameTableAnswersExactlyTheNamesClExports,injectBakedAccessCarriesTheStandardNamesForAComputedNameInAPackageThatUsesCl,aComputedDesignatorCarriesTheDesignatorsAndTheRowOfEveryPackageItMayName,aOneArgumentLookupWhoseStatusIsReadCarriesTheStandardNames,injectBakedAccessLeavesAProgramNoRowServesUnchanged}`.

### What a program read

A name a compiled program only read (quoted symbol, variable, macro-body name) answers every
enumeration (`find-all-symbols`, `do-symbols`, `do-all-symbols`, `apropos-list`,
`with-package-iterator`, loop's `being the symbols`, a literal `(find-symbol "NAME")`), as on the
interpreter and SBCL. `find-symbol` with a package argument answers it too, and nil for a name the
package lacks, where the package is known whole ("A package known whole").

**Who knows the names: the macro-time evaluator's reader, not the compilers' resolver.** It records
reads ("The member table"), reads `defmacro` bodies the backends never see, and reads spliced libraries
as implementation source (unrecorded). `UserMacroExpander.expand` appends
`(%read-symbols (PACKAGE MEMBER...)...)` (`PackageResolver.readSymbolsMarker`); the compilers'
resolver records those members, so `accessibleEntriesOf`, the baked rows and the literal fold need no
change. Rejected: the compilers' resolver recording its own reads (takes in the prelude, misses macro
bodies); a separate resolver over the raw program (stopped by macro-defined packages).
A name only code interned at macro time -- an expander's own `intern` -- is listed where the expanded
program holds a symbol of it (`PackageResolver.wholeReadSymbolsMarker`), or the program starts with what
its expanders made: fare-quasiquote's `find-symbol` of a name its `defmacro` interned answered a symbol
SBCL's fasl has not.

**Only in a program that can ask** (`LispPreludeLibrary.asksWhatWasRead`): it spells `do-symbols`,
`do-all-symbols`, `find-all-symbols`, `apropos`, `apropos-list`, `with-package-iterator`,
`package-definition-form`, a loop `being` clause, `find-symbol` or uiop's `find-symbol*`, or reads the
status of an `intern` with a package; such a program runs the macro pass even without macros. `do-external-symbols` does not count (a read name is no external).
A walk the scan cannot see answers as before. Cost: hello-clack + one `find-all-symbols` +1.7-1.9 %;
a toy pays 13.7 KB for its first name (`cl-user`'s row stops sharing a data-pool string).

**Divergence**: the compiled table holds the whole program from the start, so `(find-all-symbols "X")`
before the first `'x` answers `(X)` where the interpreter and SBCL's source `load` answer `NIL` (SBCL's
`compile-file` + fasl answers `(X)`).

Trap: a universe's packed length counts CHARACTERS (the decoder's `subseq` does), not UTF-16 units --
read names can hold non-BMP characters. Pinned by ci-spec
`an-enumeration-sees-a-symbol-the-program-only-read`,
`UserMacroExpanderTest#aProgramAskingWhatAPackageHoldsCarriesWhatItRead`.

### The member table

**A runtime package records its members, and a symbol is STILL its spelling.** A real intern table
with symbol identity was rejected: it would touch the reader, `eq`, every baked spelling on JVM and
both WASM backends (a WASM symbol is a string-table OFFSET, `.kb/symbol-runtime-api.md`) and every
printer table, to win only ANSI `import.5` (an uninterned symbol gaining a home) and identity after
`unintern`. `.kb/symbol-runtime-api.md`, "Is identity-by-name stable?" is the standing answer;
re-evaluate only when a consumer needs symbol objects.

The table IS `LispPackage.symbols` (own present names, a mutable concurrent set, O(1) `intern`) plus
`LispPackage.imports`. Writers (interpreter's live registry, mirrored in the compiled runtime entries):
- `intern` (`internSpelling(name, record=true)` -> `recordInterned`): the home of the answered spelling
  OWNS the member unless it already provides it.
- **The reader of a live image**: a `recordingReadSymbols()` resolver (`LispEvaluator`'s -- interpreter
  AND the compile paths' macro-time evaluator) records every name it MINTS for source
  (`PackageResolver.mint`, `markRecorded`), form at a time, as CL's reader interns. Consumer: plump's
  macro-time `find-symbol` dispatch. Not recorded: an exported-only standard name read by a cl-using
  package; exact-case probes; `printsBare` (it must not UNSEAL by printing); implementation helper
  forms (`resolveHelper`: `LispEvaluator.evalHelper`, SWANK's inspector -- they leaked a lambda's `X`
  into the current package, visible in `SwankServerTest`); libraries `CompileFrontend` splices ahead
  of the program (`implementationPrefix`, `resolveUnrecorded`: a spliced lexical `OK` shadowed rove's
  `ok` after `(use-package :rove)`; ci-spec `use-package` pins it). `use-package` has no conflict
  check, so a name read before the use stays the target's own where CL signals.
  **The backends' whole-program resolvers record nothing**: their registry becomes the baked tables, so
  recording would grow every walking/computed-lookup program by every name read, and macro-time reads
  would still be missing. Macro-time records arrive in a program that asks ("What a program read"),
  where a run-time lookup tells a read-only name from one the package lacks ("A package known whole").
  Pinned by ci-spec
  `macro-time-find-symbol-sees-a-symbol-only-read` (all four backends),
  `LispEvaluatorTest#findSymbolSeesSymbolsReadOrDefinedInsideAUserPackage`.
- `export` (`exportSymbols`): a symbol homed elsewhere must be accessible (an inherited one becomes an
  import redirect); one homed in the target is taken on its spelling (may be a read-time symbol the
  table never saw). Conflicts: a different accessible symbol of that name; a USER of the target with
  its own present, non-shadowing symbol. `unexport` leaves an inherited symbol alone (SBCL).
- `import`/`shadowing-import` (`importInto`): redirect to the home (bare: `cl-user`, or `cl` for a
  standard name); a different PRESENT symbol conflicts for `import`, is uninterned by
  `shadowing-import` (names join `shadows`). A symbol its home UNINTERNED redirects to that home
  directly, not via `trueHome` (whose table may hold the displacing symbol): parenscript's
  `re-export-symbols`. It prints `PS-DOM1-SYMBOLS::CLASS-NAME` where SBCL prints `#:CLASS-NAME`.
- `shadow` (`shadowSymbols`): present -> marked; absent -> fresh own member, marked.
- `unintern` (`uninternSymbol`): removes own/import/external/shadow; an own symbol is TOMBSTONED
  (`PackageRegistry.markUnhomed`: `symbol-package` nil, `find-symbol` stops answering it) until an
  `intern` `rehome`s it (CL mints a distinct symbol -- documented deviation). A shadowing symbol
  hiding two different inherited symbols refuses.
- **A runtime-minted member is verbatim and never a reader-case mismatch.** The resolver's case-fold
  retries (`.kb/wit.md`) would fold `Abc`/`ABC` onto a recorded `abc` (Scheme's `|A:b|` in
  `SchemeSpecE2eTest`). Guards: runtime `intern` resolves with `exactCase`; retries skip
  `PackageRegistry.isRecorded` members. `LispEvaluatorTest#internRecordsAMemberOfARuntimePackage`.
- Literal consumption (`tryConsumeExport`/`tryConsumeImport`/`consumeDefsectionExports`) spells a bare
  quoted symbol as the READER did (`internSpellingOnly`); keyword/`#:`/string designators name the
  target's own symbol. Failures are `RuntimePackageException` -> catchable `package-error`
  (`signalPackageError`).

Readers -- ONE lookup, `PackageResolver.accessible(pkg, name, definedProbe)`, so `find-symbol`, its
status, the enumerations and conflict checks cannot disagree: keyword; `cl`; PRESENT (`presentIn`:
import redirect, own member, the interpreter's `definedInImage` probe -- a definition is an interning, but
for the implementation's bare names);
INHERITED (`inheritedFrom`, use order). `cl-user` answers `:inherited` for standard names, `:internal`
for recorded/defined names, else nil. `memberSpelling`/`memberStatus` are views; `accessibleEntries`
is the same rule over the package. `symbolPackageName` reads the home off the spelling
(`isClMemberName`) minus tombstones.

Compiled: lookups on a runtime entry route through `LispMacroExpander.runtimeMemberLookup` (only
under `runtimePackagesMutable`); a runtime package's own symbols spell `PKG::NAME`, as on the
interpreter. `intern`'s second value is the status BEFORE the intern on every backend
(`lowerMvProducer`; interpreter `publishSecondValue(..., secondFirst)`).
`NoGcWasmCompiler.isConsumedPackageResidue` drops a consumed `defpackage`'s bare keyword. The baked
table plus a symbol builder in one WASM program needs the fdlibm tables placed
(`.kb/transcendentals.md`).

ANSI packages chapter (interpreter, suite `ca06bd9`), failures left that the member table cannot fix:
package IDENTITY (a deleted or renamed package object -- unmodellable while a package IS its
keyword); `import.5`; `find-symbol.4` (no keyword
table); `find-all-symbols.error.2` (documented extension).

## The compile image's packages
**Decision: what code the compile paths' macro-time evaluator ran did to its packages joins the
compile-time tier, where the code ran.** That evaluator is the compile image (SBCL's compile-file
image); the compilers' resolver learns packages only from consumed directives, so `make-package`, a
nested `defpackage`, or a computed `export`/`import`/`use-package`/`shadow` never reached it.
Consumers: static-dispatch's `(defvar ... (make-package ...))` whose expansions `gentemp` in it;
cl-environments' computed re-export of every `cl` external (generic-cl's `:mix` packages).
- **Mechanism**: `UserMacroExpander.Session` watches the macro-time registry's records
  (`PackageRegistry.modifications`). Changes during a top-level form's directive resolution
  (`resolveTopLevel`) the compilers' resolver makes itself; anything else was code. Each such package
  goes, as the image holds it then (before a directive runs), into an `(%image-packages ROW...)` marker
  in front of the NEXT emitted form, so the form whose expansion made it can name it;
  `applyImagePackages` takes the row over, `spellsExternal` included.
- **The program's `make-package` of it answers it once**: its `%baked-packages%` entry carries a
  trailing `t`; the prelude's `make-package` of that name drops the flag and answers it; a second call
  signals. (In SBCL the fresh image's load runs the library's own `make-package` first.) The
  interpreter's does the same for a package a marker it read made (`PackageRegistry.takeImagePackage`):
  only a dump read back shows it one (`.kb/ir-dump.md`).
- **A computed call, and a directive the resolver leaves to its function (`runUnconsumedDirective`), run at
  compile time** where the position runs forms: a compile-time `eval-when`, a spliced system's top level. A
  compile-time `eval-when` opens the macro pass by itself (`expand`'s gate), and so does a computed package
  call (`PackageResolver.isComputedPackageCall`) between a system's `%begin-system` and `%end-system` where
  the compile loads it (`holdsComputedPackageCallInSystem`, the deferred-component depth as `accept`); the
  program's own computed calls do not. Pin: `UserMacroExpanderTest#aSplicedSystemReplaysAtMacroTimeButNotAComponentItsLoadLeavesUnrun`.
- **Rejected**: keeping the package runtime-tier (every baked table would need a third kind of
  package, resolvable but not baked, and the run-time package would lack its compiled symbols'
  members); one marker of every package's FINAL state (a change would take effect before the form that
  made it, and a package a later `defpackage` uses would not exist yet).
- **Divergences**: `find-package` answers an image package before the program's `make-package` ran
  (SBCL: nil); `delete-package`/`rename-package` refuse it. Member-table-only changes (`intern`,
  `gentemp`) are not handed over (enumerating programs get them via `%read-symbols`). Image deletes/
  renames by code and code-made local nicknames are not handed over.
- Measured: `(ql:quickload :generic-cl)` works on all four backends (`generic-cl:+`, `=`, `map`,
  iterators, lazy-sequence `remove`).
- **What the image READ goes the same way, where an import asks for it**. A consumed `defmacro`, a
  macro body or a compile-time-only member is never read by the compilers' resolver, so a package
  minting nothing else stays sealed there and `(:import-from :p #:hidden*)` failed `no symbol named`
  (serapeum over `serapeum/iter::collecting*`). The image's resolver, made
  `notingImportedReadSymbols`, notes at `collectImportFrom` each member a clause took from an
  image-made package that does not declare it, and `emit` puts them in a `%read-symbols` marker ahead
  of the directive (`importedReadSymbolsMarker`). **Rejected**: a trace per consumed definition
  (`%own-symbol`'s way -- misses macro-body/compile-time interns, needs one per definition kind);
  handing the seal over (re-runs a passed check, leaves the member out).
- Pinned by ci-spec `a-package-the-compile-image-made-or-changed`,
  `UserMacroExpanderTest#whatTheCompileImageDidToThePackagesReachesTheCompilersResolver`.

## Tests
`PackageResolverTest` (the `::` cases, defpackage clause/error cases, the json.lisp fixed-point pin,
the `*package*` runtime-variable cases, the runtime-tier create/delete/rename/gate/baked-table cases),
`LispEvaluatorTest#{packageDefaultsToClUser,packageVarIsReadWhenTheFormRunsNotWhenItIsResolved,setqOfPackageVarSwitchesTheCurrentPackage,withStandardIoSyntaxBindsTheStandardTable,runtimeMakeDeleteRenamePackage,runtimePackageFailuresSignalCatchablePackageErrors,runtimePackageEnumeration}`,
`JvmLispCompilerTest#{compileAndRunPackageVarIsReadWhenTheFormRuns,compileAndRunRuntimePackageApi}`,
`WasmLispCompilerIntegrationTest#{packageVarIsReadWhenTheFormRuns,runtimePackageApi}`,
`PackageResolverTest#{unusePackageDirectiveNarrowsTheUseList,unusePackageAcceptsADesignatorListATargetAndRejectsUnknownNames,aPackageDirectiveOfAComputedDesignatorABadArityOrADottedListStaysARuntimeCall,defpackageNestedIsLeftVerbatimForTheRuntimeTier,defpackageInternClauseOwnsTheNamesWithoutExportingThem,defpackageDesignatorsAcceptCharacters,interpreterDefpackageProductsJoinTheRuntimeTier,defpackageClauseViolationsAreHardErrorsAtTopLevel}`,
`LispEvaluatorTest#{runtimeUnusePackageNarrowsTheUseList,nonTopLevelDefpackageRegistersARuntimePackage,defpackageClauseViolationsSignalProgramError,defpackageNicknameAndPackageErrorsArePackageErrors,defpackageImportOfAMissingSymbolOffersAContinueRestartThatInternsIt,defpackageInternOfAnInheritedNameFindsTheInheritedSymbol}`,
the member table: `LispEvaluatorTest#{internRecordsAMemberOfARuntimePackage,usePackageInheritsARuntimePackagesExports,shadowMintsAPresentSymbolAheadOfTheInheritedOne,shadowingImportDisplacesThePresentSymbol,uninternRemovesAMemberAndUnhomesTheSymbol,exportAndImportCheckAccessibilityAndConflicts,withPackageIteratorWalksTheMemberTable,doSymbolsSpellsARedirectAtItsHomeAndAClNameBare,findSymbolAnswersTheStandardSymbolsThroughAUsePackage,defpackageAnswersThePackageKeyword}`,
and `LonePackageOperationFixture`, one package operation alone too: `LispEvaluatorTest#lonePackageOperation`,
`JvmLispCompilerTest#compileAndRunALonePackageOperation`,
`WasmLispCompilerIntegrationTest#lonePackageOperation`, ci-spec
`defpackage-use-export`, `packages-cl-user-default-uses-cl-and-the`, `runtime-package-api`,
`a-package-directive-below-the-top-level-or-handed-to-eval`,
`runtime-package-member-table`, `unuse-package`. Limitations: README.

## An interpreter call of another package's symbol
The last-resort lookup of `resolveFunction` falls back to the bare member name only for a `%`-helper of the shared image: a cl-user defun is no definition of `pkg::name` (SBCL: undefined function), as the compile paths answer. Pin: `LispEvaluatorTest#evalCallOfUndefinedFunctionThrows`.
