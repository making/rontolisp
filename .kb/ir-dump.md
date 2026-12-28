# `--dump-ir`: the IR of one compile (2026-11-24, m04)

**Invariant: `--dump-ir` is a compile that stops after `CompileFrontend.run` and prints the
program it would hand its backend; the target is the one `-o` and its flags name, and
nothing is written.** User docs: `doc/en/compiling/ir-dump.md`.

- **The premise it replaced** (2026-09-30, `ab2386d86`): "the dump happens before any backend
  is chosen, so it is the same for every target; `-o` is refused". Measured false
  (2026-11-24): the front end reads with the target's `Features` and lowers for it, so the old
  dump, run with no target flag, was always the `.class` compile's IR -- `#+rontolisp-jvm`
  read, `#+rontolisp-wasm` dropped. What differs by target: the features (`rontolisp-jvm` /
  `-wasm` / `-reactor` / `-servlet` / `-component` / `-body-imports` / `-native`), the library
  splices keyed on `WitExportDirective.Backend`, `ExitLibrary`'s reactor arms, `JavaLibrary`'s
  variant, and a Java program's entry (`JavaLowering.exportEntries`: a class with no `main` is
  l94's reactor on `--no-wasi` alone, l85's `@WitExport` world on `--component` alone, refused
  elsewhere). Any front end is affected, not only Java's: of the 17 `examples/clojure/*.clj`, 15 dump
  differently for `.class` and `-o x.wasm`. `examples/java/http/Server.java`
  dumps five different IRs: `.class` 704 lines / 267,116 B, `--no-wasi` 776 / 287,379,
  `--no-wasi --host-fetch --host-boundary=streaming` 780 / 287,955, `--native` 785 / 290,204,
  `--component` 1,829 / 329,654.
- **Where**: `RontoLispCli.run` routes `--dump-ir` into `compileToFile` with the `-o` name, or
  without one `dumpTarget`'s: `--native` a native name, a flag only a `.wasm` output takes
  (`--no-wasi`, `--component`, `--no-gc`, `--host-*`, `--reentrant`, `--report-locations`,
  `--emit-wit`, `--emit-js-glue`, `--emit-worker-entry`) a `.wasm`, else a `.class` (the old behavior, so
  `ClojureNativeLoweringE2eTest`'s dumps are unchanged). `compileRecorded` runs every refusal
  the compile runs, skips the native shim's load, and returns after the front end
  (`--warnings-as-errors` fails it before anything prints). No second options builder: the
  dump cannot drift from the compile it names. A flag that changes no front-end input
  (`--host-output`, `--host-random`, `--optimize`, `--class-name`) is accepted and changes
  nothing, as on the compile it names.
- **A no-`main` Java class with no target flag stays refused**, the `.class` compile's
  refusal; dumping it as the reactor it can only be would pick a target the command line
  did not name. The refusal already names `-o out.wasm --no-wasi`, which the dump now takes.
- **Compiles unchanged** (2026-11-24, byte-compared against the base jar): `Calc.java
  --no-wasi` 1,307 B, `Server.java --no-wasi --host-output` 585,788 B, the `@WitExport`
  `Counter` component 8,164 B, `Server.java -o X.class` 389,570 B.
- **Printed to read back** (`RenderCycleGuard.readBack`), with no depth cap: a form nested
  deeper than the renderers' 256 frames printed `#`, which reads back as a variable (`The
  variable # is unbound`); java-spec's 83 cases as one program dumped `Object%class-of`'s
  chain of `IF`s so (2026-11-29). A value already on the path still prints `#`.
- **A lone surrogate is spelled, not written**: the UTF-8 standard output writes one as `?`
  (`String s = "x\uD800y"` read back 63 for 55296). Inside `readBack` a `LispChar` prints
  `#\U+D800` (`char-name`'s name, which the lexer reads) and a `LispString` holding one
  `#.(CL:CONCATENATE 'CL:STRING "x" (CL:STRING #\U+D800) "y")` -- a string has no escape in
  CL, `#.` reads on every path (`.kb/reader-features.md`) and evaluates in Java, so the pieces
  rejoin as the UTF-16 string they were. A text encoding (the three bytes wasm writes) was
  rejected: every source decoder would take a non-UTF-8 file, and a character stream reads
  those bytes as U+FFFD. Not covered: a symbol name holding one. Measured 2026-11-29: java-spec's
  `the-buffers-are-arrays-read-in-an-order` round-trips to its direct output; a dump with no
  lone surrogate is unchanged by construction.
- **A library's definition of an implementation name prints `CL::`-qualified** (`(DEFUN
  CL::%PP-START ...)`, `CL::%BIT-CHECK-2`; `ImplementationNames`): bare, it reads back as a
  `cl-user` definition every path refuses
  (`.kb/packages.md`, "A package defining a name of `cl`'s implementation"). Only those names
  change; a dump splicing none is byte-identical. A dump of a dump re-splices the libraries
  (the program's definitions do not suppress every splice), so it is longer, not identical.
- **Pinned by** `RontoLispCliTest.dumpIrPrintsTheIrOfTheCompileItsFlagsName` (the four
  features across no flag, `-o .wasm` not written, `-o .war`, `--no-wasi`; a compile's
  refusal; the Java reactor and its refusal) and the other `dumpIr*` tests (the round trip;
  `dumpIrShowsTheExpandedCoreFormsAndRoundTrips` a body 300 deep, a lone surrogate in a
  string and a character, and `string<`'s `%string-compare`; `dumpIrDumpsTheLoweredSchemeForms`
  the same definition under `string<?`, read back by the interpreter and a compile's front end).
- **A spliced definition the interpreter answers itself prints behind
  `#-rontolisp-interpreter`** (`LispPreludeLibrary.compiledBackendsOwn`, asked by `printIr`): the
  prelude entries a fresh interpreter binds to a Java function (`INTERPRETER_NATIVE`, 28: the
  package operators and walks over its registry, `equalp`, `char-name`, the octet decoders,
  `%dump-image`, `make-instances-obsolete`, the float-spelling helpers, the macro reflection),
  the two it defines on first use (below), and a
  `(%PRELUDE-DEFUN 'name)` marker with the definition it names. Unguarded, the dump's defun
  replaced the native: `make-package` then read `%BAKED-PACKAGES%`, which only a compile
  injects, and a methoded `class-name` stopped at its marker. Provenance is exact, not by name:
  the front end reports what the splice defined (`CompileFrontend.Result.preludeFunctions`), the
  splice defines nothing the program defines and stands ahead of it, so only the FIRST
  top-level defun of a reported name is guarded; the program's own `make-package` never is.
  The IR is untouched: compiled outputs are byte-identical to the tree without the dump's
  changes (2026-12-24, `5526f669a` against itself with their main sources reverse-applied: the
  classes, modules and components of seven programs, 13 files; the Workers `hello-java`
  2,742 / 1,593 gzip -9 with its glue and `httpbin` 123,673 / 55,028). Rejected: a marker in
  the IR for every such entry (a quoted name roots the defun in `LibraryDefunPruner`, and
  `StartupImage`, which runs the module's own definitions on purpose, would stop at it);
  keeping the native by name in the interpreter (a program's own `(defun make-package ...)`
  replaces it on every path, and must).
  **The macro reflection is guarded** (`macro-function`, `compiler-macro-function` and its
  writer, `macroexpand`, `macroexpand-1`, `%macroexpand-all`): the spliced copies answer from
  the baked names and rows, the natives from the macros the dump defines for the interpreter
  (next bullet). Two more are guarded that the interpreter binds to nothing: `%set-macro-function`
  (the run-time `(setf macro-function)`; the spliced one fills a list only the spliced
  `macro-function` reads) and `%operator-function` (`symbol-function` of an operator; the
  spliced one keeps a function per name of its own, so `(eq (fdefinition 'unless)
  (symbol-function (intern "UNLESS")))` was NIL). It defines each in Lisp, as the operation it
  stands for, the first time a program names it (`LispPreludeLibrary.interpreterForms`, the
  pushback defuns' way). **Not natives**: a Java function of an internal name has to be known
  to the compile paths -- a call shape, the tail discipline
  (`everyFunctionThatAnswersSeveralValuesIsKnownToTheTailDiscipline`), the start-up run's list
  -- and a known single-valued name gets its tail calls settled, which changes the code of a
  program that calls it. Pinned by
  `LispPreludeLibraryTest#theEntriesTheInterpreterBindsNativelyAreTheOnesAReadBackProgramKeepsFromIt`
  (the natives among the entries are exactly the 28) and
  `dumpIrShowsTheExpandedCoreFormsAndRoundTrips`.
- **What the macro pass consumes prints behind `#+rontolisp-interpreter`, where it stood**
  (`eval/ConsumedDefinitions`). A compiled program holds no macro table and asks what the pass
  appends AFTER the program (`macro-function` over the names, `%eval-expansion` and its rows,
  `(declaim (%deftype-instance ...))`); read in order, the interpreter's natives answered until
  the end and knew no macro of the dump. So `--dump-ir` alone sets
  `Options.carriesConsumedDefinitions`, and `UserMacroExpander` then puts a CARRIER ahead of the
  next form it emits: a top-level atom (a `LispJavaObject`) no pass reads into, so the splices,
  rewrites and the pruner behind it leave it in place and make of the program what they make
  without it. No backend compiles one, and a compile emits none: compiled outputs cannot change.
  - **Carried**: a top-level `defmacro`, `define-compiler-macro`, `define-modify-macro`,
    `defsetf`, `define-setf-expander` as read; what an expansion made of one, a top-level
    `(setf (macro-function ...))`, a `let`/`flet` of macro definitions, `define-symbol-macro`,
    a `defmacro` in an expanded `eval-when`, a definition below the top level with the constant
    `let*`s it is replayed in, and one a form handed to `eval` defines -- each resolved, so
    spelled for the package current WHERE IT WAS CONSUMED (`requalifyShadowedClNames` then: an
    `in-package` may stand between it and the next emitted form). A parameterized `deftype`
    follows its folded form, and stands where the forms are read in order. Not carried: the
    definitions of the libraries spliced in front of the program (`implementationPrefix`).
  - **The appended tables are announced** by a second carrier naming them, and print
    `#-rontolisp-interpreter`: the pass appends a table only where the program defines no
    function of the name, so the first definition after the announcement is the table.
  - **`define-method-combination` stays its definition in a carrying run**: the marker a
    backend takes holds a function of the compile's image, which printed `#<function ...>` and
    read on no path. The dump therefore differs from the compile's IR at that form, and the
    passes behind see what the definition names. A body calling a macro of the program does not
    compile from the dump (the macros are the interpreter's lines).
  - **Traps**: the interpreter applies a carried compiler macro to the calls the compile left.
    CLHS has a compiler macro meet its own expansion, so one that declines or expands under
    `notinline` is unaffected, and the dump's lowering keeps a `locally` declaring `notinline`
    whole for that; one a top-level form expands into is flattened by the pass and lost. A
    definition below the top level is defined ahead of its form, not when the function runs.
  - **Rejected**: anchoring a definition to the form after it by identity (the passes behind
    copy forms); a marker in every compile's IR (its names root library definitions, the bytes
    change); a `notinline` proclamation after each compiler macro (no path honours a global
    one, and a program's later `inline` would undo it); guarding nothing and hoisting the
    tables (their names are spelled in packages the program makes).
  - Measured 2026-12-24: the corpus dump minus its 211 carried lines and its guards is the dump
    before, form for form, but for the forms now left as written (below) and the five method
    combinations. Against `origin/integration` (`2acc3f14a`) the classes and wasm-GC modules of
    eight ci-spec programs (macros, a method combination, an image package, run-time macro
    writes) and the two Workers are byte-identical: `hello-java` 2,729 / 1,572 gzip -9 with its
    glue, `httpbin` 120,326 / 54,414. Pinned by `dumpIrShowsTheExpandedCoreFormsAndRoundTrips`.
- **A package the compile's image made answers the program's `make-package` once on the
  interpreter too** (`PackageRegistry.takeImagePackage`, asked by `createRuntimePackage`): the
  `%image-packages` marker a dump holds makes the package where it is read, and the program's
  own call then signalled `package already exists`.
- **A one-argument `intern` / `find-symbol` of the IR is the verbatim one, and a compile
  reading a dump has to take it for one** where the program can leave `cl-user`
  (`CurrentPackageIntern.leavesClUser`). The pass has been over the program a dump prints:
  what it holds is a library's call of a spelling it baked, a lowering's, or the `cl-user` arm
  the pass wrote. Read as the reading compile's PROGRAM each was made to read `*package*`:
  `%baked-symbols`, which fills its table by such calls, looked in the table being filled --
  the compiled dump of a program that leaves `cl-user` overflowed the stack, never ended, or
  stopped at its first run-time read with `Unhandled condition: NIL` (2026-12-25). Two halves:
  - **The pass leaves a whole definition of an implementation name**, `(defun cl::%name ...)`,
    which only a dumped library spells (`ImplementationNames`; `isClInternal` holds fewer, not
    `%baked-symbols`), and a call over `(%home-spelling text)`, a dump's or a lowering's
    spelling of the verbatim call. Pinned by
    `CurrentPackageScanTest#internReadsThePackageOnlyWhereTheProgramCanLeaveClUser`.
  - **Any other form holding such a call prints twice** (`spellingVerbatimCalls`, over the
    pass's own walk): `#-rontolisp-interpreter` with the call over `(%home-spelling name)`,
    `#+rontolisp-interpreter` as it stands. That is a library function of another name and
    the pass's `cl-user` arm. The pass makes a call so spelled the bare call again where the
    name is a literal: a lowering folds a literal `find-symbol`, and over a computed name the
    two compile alike -- but for an `intern` where `cl-user` is known whole, which the compile
    makes the bare call again (`tellingInternsApart`, `.kb/packages.md`, "A package known whole").
  - **Why two lines**: the interpreter's `%home-spelling` qualifies a bare name with
    `cl-user`, and there its one-argument `find-symbol` finds nothing and `intern`'s second
    value is nil (probe 2026-12-25: `(find-symbol (%home-spelling ""))` answers `(NIL NIL)`
    for `(|| :INTERNAL)`). Its own call reads the current package as the source's did, the
    same symbol under the pass's `cl-user` arm. Rejected: one spelling for both readers
    (that probe); an identity operator of its own (a name every compile path has to know);
    recognising the pass's `(if (eq *package* :cl-user) ...)` (the dump's lowering reshapes
    it under a `multiple-value-list`).
  - Not spelled: a library's function object (`#'intern`), none in the corpus; a carried
    definition, which only the interpreter reads.
- **A form is lowered with `cl`'s names bare** (`PackageResolver.bareClNames`, in a package
  that reads them as `cl-user` does). The dump's lowering runs ahead of resolution and tells
  an operator by its bare name, so `(multiple-value-list (cl:if c (floor 7 2) 1))` -- what
  `CurrentPackageIntern` writes around a call -- lost its consumer to the lowering and kept
  the producers in its branches unsettled: a compile of the dump answered one value (`(3)`
  for `(3 1)`, `(||)` for `(|| :INTERNAL)`), the interpreter, where every call publishes,
  both. `cl:while` keeps its package (`isClExtensionName`: bare, it may be the package's own;
  ci-spec `a-package-own-definition-of-while-wins-over-cl`).
- **The pushback defuns are guarded by name** (`UnreadCharLibrary.definesHelper`: the seven
  `rontolisp::%unread-*` a rewritten read names, the implementation's, which no program
  defines), and the interpreter defines them itself on first use as the operators they stand
  for (`interpreterForms`: `(defun rontolisp::%unread-read-char (a b c) (read-char a b c))`
  and so on, Lisp so that `read-line`'s second value comes through). Its built-ins already
  park the character and check their stream where they are called: the library's bodies, run
  there, answered `file-position` one parked character short (-1 for 0) and parked a character
  on a closed stream, where a compile wraps the helper's stream in `%check-stream`. No native
  and no `InternalCallShapes` row: nothing a compile reads changed. A program that names a
  helper itself and no `unread-char` runs on the interpreter and is an undefined function
  compiled, where nothing splices the library for it.
- **What the printer spells so it reads back as it was**: a packed integer vector with its
  width (`#8@(1 2 44)`; `LispIntVector.print` under `RenderCycleGuard.readingBack()`: as
  `#(...)` its `array-element-type` was T and a store did not wrap); a definition of an
  implementation-internal name `CL::`-qualified only where it is a library's, in `cl-user` --
  under an `in-package` of the program's own it is that package's function and keeps its
  spelling (`PackageResolver.definesItsOwnClInternal`, the walk `resolveProgram` notes
  `definedClInternals` with: qualified, the package's `%string-compare` replaced the
  library's under `string<`, 35 forms of the corpus); a class object as the read-time
  evaluation that answers it, `#.(CL:FIND-CLASS 'CL-USER::INTEGER)` (`LispInstance` under
  `readingBack()`; a specializer written `#.(class-of 1)` printed `#<BUILT-IN-CLASS ...>`), for
  a class of `standard-class`, `built-in-class` or `structure-class` -- a class of a program's
  own metaclass is not told there, where no registry says what its class descends from.
- **A node the literal data of a form reaches twice prints under a `#n=` label**
  (`ReadBackLabels`, asked by each aggregate renderer under `RenderCycleGuard.readBack`: cons,
  array, instance, `#S` literal, packed vector; a labelled tail ends its list ` . #n#`). A
  `LispCircularLiteral` prints its datum there, the circle closing on a label: it printed
  `#<circular literal>`, which reads on no path, and sharing printed as two copies (`eq` of
  two builds of one constant NIL). Only DATA is counted -- what a `quote` holds, an instance,
  an array or a wrapper in code position -- with code walked as the printer walks it, a
  shared cell again each time: labels on code a lowering duplicated would be most of a dump's.
  The one form counted is a `load-time-value`, one evaluation where two places hold one cell
  (the box two `make-load-form` objects share; `spellingClNames` rebuilds a shared cell once
  for it).
- **A node the literals of two FORMS reach is read from a table** (`ReadBackSharing`): a
  label ends with its form, and the front end splits a top-level `progn` whose members share
  one, a macro splices one constant of its image into two forms. The shared nodes are closed
  downward and a connected set is a unit (`QuotedSharing`'s), defined ahead of the first form
  that reaches it by `(cl:eval-when (:compile-toplevel :execute) (cl:defparameter
  rontolisp::%ir-shared-N '(entry...)))`; a form holds `#.(cl:nth K rontolisp::%ir-shared-N)`
  where it held an entry. That is the reader's own `(%read-eval form)` marker in the form,
  which the printer of a text to read back prints `#.form` (a tail ` . #.form`). Every reader
  evaluates both where it reads, the interpreter and a compile's macro pass alike, and no
  compiled program holds the table. Rejected: one `progn` around the forms sharing a node
  (read whole before any of it runs: an `in-package`, a `defstruct` or a `#.(find-class ...)`
  inside reads too early).
  - Limits: a unit is defined where its FIRST form stands, so an entry of a type defined
    after that reads too early; a `load-time-value` cell two forms share is two; under a
    package that does not read `cl`'s names, a `nil` inside a table or a wrapped circle
    prints bare.
- **An instance tag of a type of another package prints `|%class-|PKG::NAME`** in a text read
  back (`LispSymbol.print`): the prefix barred, the package marker a marker, the token
  `PackageResolver.resolveSymbolName` tells a tag by. Barred whole (`|%class-PKG::NAME|`)
  it read as a `cl-user` symbol whose name holds a colon (`%OBJ-NEW: unknown
  instance type`: a `make-load-form-saving-slots` creation form quotes the tag), and as a program
  prints it (`%class-PKG::NAME`) as a symbol of another package. Probe
  2026-12-25: `(eq (%obj-tag o) '|%class-|P::SPOT)` and `%obj-new` of it answer on the
  interpreter, the JVM and wasm-GC, under `P` and under `cl-user`.
- **A form whose expansion takes from its consumer what the dump's lowering has not is left
  as written** (`LispMacroExpander.CONTEXT_FREE`, set by `BuiltinMacroLowering.lower`; the
  refusal `LeftToTheConsumer` leaves through the enclosing expander, so a `with-slots` holding
  a write stays whole and its body is walked, `(setf a v)` becoming `(setq a v)`, which every
  backend takes as the slot write). Three things, each measured as a dump that ran wrong on
  every backend: the program's classes off the empty registry -- a write of a `slot-value`
  place dumped `(PROGN obj value (ERROR "The slot A is missing"))`, or `(%OBJ-SET obj 0 v)`
  where a built-in class declares a slot of the name (a metaobject's `name`), and a
  `typecase` clause of
  `error`, `standard-object`, `structure-object` or `stream` listed the tags the registry-less
  expander knows, none of the program's (a user condition fell to the `t` clause); and whether
  strings exist -- the registry-less `setf` is `macroexpand-1`'s and the scalar backend's, so
  a store into an element of what a variable holds (`aref`, `elt`, `row-major-aref`) dumped the
  bare `%aset` with no string arm (`%ASET on a string literal`, the JVM a cast failure). A
  store into what a call answers has no such arm and is lowered. **The correctable operators
  stay whole** (`ccase`, `ctypecase`, `check-type`, `assert`; the walk's own arm, their keys
  and type specifiers being data): the dispatch's expansion is the fallback that signals and
  offers no `store-value`, which a consumer's establishes over its restart runtime
  (`ECASE: no clause matches "x"` under a handler that stores). A place of a setf expander, which
  the dump has not, stands as `(%place place (lambda (value) store))`, the text of a report the walk
  changed as the datum of the `assert` or as `(%report-subject text [string])`
  ([declarations-type-checks.md](declarations-type-checks.md)). **So does what a consumer reads
  off the form as written**: `(setf (fdefinition 'name) v)` / `(setf (symbol-function 'name)
  v)` of a literal name -- lowered, the store went through a temporary and a compile of the
  dump took a call of the name for one of an undefined function (`the function CW-FIRST is
  undefined; compiled as a call-time error`) -- and a `locally` declaring `notinline`
  (`BuiltinMacroLowering`'s own arm). Pinned by `dumpIrLeavesShadowedAndUnlowerableFormsAlone`.
- **A form is printed for the package it is read back in** (`printIr` follows the forms with
  a resolver of its own, `PackageResolver.readsClNamesAsClUserDoes`). The IR is not resolved
  (`in-package` rides verbatim), the dump's lowering runs ahead of resolution where a
  consumer's runs after it, and a symbol a pass wrote is told from a token only by identity
  (`ReaderSymbols`), which printing loses. So: under a package that does not use `cl` or
  shadows a name of it, the form is NOT lowered (a lowering's `IF` read back as the package's
  own: `(when 2 3)` under a package shadowing `if` called the program's `if`),
  `spellingClNames` spells `CL:NIL`, `CL:T` and the reader's symbols `CL:LIST`, and a list of two a
  token `quote` or `function` heads prints whole, `(QUOTE 6)` (`readBack`'s `tokensAreCls`): `'6` is the
  reader's own `quote`, and `PKG::QUOTE` is not what the token reads as without `cl`
  ([packages.md](packages.md)); under any other package of the program's the lowering stands and
  `qualifyingWrittenInternals` spells an internal name it QUOTES `CL::` (`'%READTABLE` under
  `with-standard-io-syntax` read as the package's symbol: `unknown instance type
  CI-APP/TESTS::%READTABLE`; in operator position the name resolves to the implementation's
  anyway). What the lowering wrote is what was not in the form before it, by identity. Under
  any package but `cl-user`, a `cl-user` symbol whose name has no bare spelling (the empty
  name, a name holding a colon or starting with a double quote:
  `LispSymbol.framedClUserMember`) is spelled `COMMON-LISP-USER::||`: it prints as a bare one
  does, and read back as the package's own. A dump whose every form is read in `cl-user` is
  unchanged. Pinned by `dumpIrShowsTheExpandedCoreFormsAndRoundTrips` (three packages).
- **Round trip, measured 2026-12-24** on the ci-spec corpus (1,429 cases as one program, a
  marker line between cases; `.class` dump, 17,144 forms and 211 carried definitions; the
  interpreter run form by form, going on after a failing one, read in the standard syntax):
  failing forms 290 -> 35, cases whose output differs 91 -> 7, of which
  `a-package-defining-an-implementation-internal-name-...` only by the form-at-a-time run (no
  read ahead of the file). With `t`/`nil` read as `cl`'s everywhere, the first steps: 261 / 90,
  the guard 197 / 78, the slot writes 151 / 56, the pushback defuns, the packed vectors and the
  packages' own internal names 111 / 34, the type tests and the string stores 107 / 27, the
  correctable operators and the package sections 91 / 21. Read as each package reads them,
  from 87 / 19: the carried definitions, the guarded reflection and `%operator-function`
  69 / 14 (six cases gone, one new: a compiler macro applied again), the `notinline` kept and
  the image's package 68 / 13, the method combinations, the run-time macro writes and the
  `setf` of `fdefinition` 36 / 11, the class objects 35 / 10, the `cl-user` names with no bare
  spelling 35 / 7 (over the spec merged since: 17,361 forms, 217 carried). **2026-12-25:
  0 / 3** (17,756 forms, 10 shared tables; the dump 23 s and 1.7 GB): the labels, the
  shared tables, the instance tags and the labelled `load-time-value`.
  Read as the CLI reads it, 4,774 forms failed before any of it (2026-12-24): one readtable
  case leaves `*readtable*` inverted and every later form misreads. Each of the 90 cases
  alone (source -> dump -> interpreter and JVM, before the changes): 22 differed on the
  interpreter alone, 57 on both alike, 1 on the JVM alone, 9 only inside the corpus, 1 does
  not run alone. What is left, by cause (a99):
  - on both: `an-enumeration-sees-a-symbol-the-program-only-read` (a spliced definition's
    parameter, `%PSW-PAT`, is a `cl-user` symbol once a dump is read: `apropos-list` finds
    it); a readtable changed at the top level.
  - interpreter alone: `reader-per-backend-features`, by design (the dump is one target's);
    `a-package-defining-an-implementation-internal-name-...` in the corpus run only (form at
    a time, no read ahead of the file).
  - the JVM alone (each case run by itself): none since 2026-12-25 of the ten cases that
    differed last (the seven, the two the JVM alone had,
    `a-package-own-definition-of-while-wins-over-cl`): but for the two above they compile
    from their dumps to what they compile to from their sources.
  - **the corpus dump compiled as ONE program** (the JVM, 2026-12-25; it stopped at
    `#<circular literal>` before): a literal form compiled ahead that the compile refuses
    and reruns without (`.kb/eval-runtime.md`) is in the dump, the first run's IR --
    `(DEFUN |%EVAL--ahead206| NIL (DEFSTRUCT (SO-BAD (:INITIAL-OFFSET 1)) A))`, ci-spec
    `defstruct-options` -- and is an error to the compile reading it. With that site written
    back as `eval` the dump compiles, and its run stops making progress in
    `gray-stream-operators-as-function-values` (case 28), which answers right from its own
    dump: not analysed.
  Other splices' definitions of names the interpreter binds natively are not guarded, none
  seen to differ: `uiop:symbol-call`, `rontolisp:json-*`, `geom:mesh`/`wireframe`/`read-obj`.
