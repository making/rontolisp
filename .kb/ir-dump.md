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
  the pretty printer's `%pp-start` read back by the interpreter and a compile's front end).
- **A spliced definition the interpreter answers itself prints behind
  `#-rontolisp-interpreter`** (`LispPreludeLibrary.compiledBackendsOwn`, asked by `printIr`): the
  prelude entries a fresh interpreter binds to a Java function (`INTERPRETER_NATIVE`, 22: the
  package operators and walks over its registry, `equalp`, `char-name`, the octet decoders,
  `%dump-image`, `make-instances-obsolete`, the float-spelling helpers), and a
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
  **Not guarded: the macro reflection** (`macro-function`, `compiler-macro-function` and its
  writer, `macroexpand`, `macroexpand-1`, `%macroexpand-all`), native on the interpreter too:
  their spliced copies answer from the baked rows of the program's macros, which a dump holds
  nowhere else. Pinned by `LispPreludeLibraryTest#theEntriesTheInterpreterBindsNativelyAreTheOnesAReadBackProgramKeepsFromIt`
  (the 28 natives are the 22 plus those 6) and `dumpIrShowsTheExpandedCoreFormsAndRoundTrips`.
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
  library's under `string<`, 35 forms of the corpus).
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
  (`ECASE: no clause matches "x"` under a handler that stores). Pinned by
  `dumpIrLeavesShadowedAndUnlowerableFormsAlone`.
- **A form is printed for the package it is read back in** (`printIr` follows the forms with
  a resolver of its own, `PackageResolver.readsClNamesAsClUserDoes`). The IR is not resolved
  (`in-package` rides verbatim), the dump's lowering runs ahead of resolution where a
  consumer's runs after it, and a symbol a pass wrote is told from a token only by identity
  (`ReaderSymbols`), which printing loses. So: under a package that does not use `cl` or
  shadows a name of it, the form is NOT lowered (a lowering's `IF` read back as the package's
  own: `(when 2 3)` under a package shadowing `if` called the program's `if`) and
  `spellingClNames` spells `CL:NIL`, `CL:T` and the reader's symbols `CL:LIST`, the package's
  own `quote` heading a list of two with its package (printed bare it is abbreviated to the
  reader's); under any other package of the program's the lowering stands and
  `qualifyingWrittenInternals` spells an internal name it QUOTES `CL::` (`'%READTABLE` under
  `with-standard-io-syntax` read as the package's symbol: `unknown instance type
  CI-APP/TESTS::%READTABLE`; in operator position the name resolves to the implementation's
  anyway). What the lowering wrote is what was not in the form before it, by identity. A
  dump whose every form is read in `cl-user` is unchanged. Pinned by
  `dumpIrShowsTheExpandedCoreFormsAndRoundTrips` (three packages).
- **Round trip, measured 2026-12-24** on the ci-spec corpus (1,430 cases as one program, a
  marker line between cases; `.class` dump, 17,132 forms; the interpreter run form by form,
  going on after a failing one, read in the standard syntax): failing forms 290 -> 87, cases
  whose output differs 91 -> 19, of which `a-package-defining-an-implementation-internal-name-...`
  only by the form-at-a-time run (no read ahead of the file). With `t`/`nil` read as `cl`'s
  everywhere, the steps: 261 / 90, the guard 197 / 78, the slot writes 151 / 56, the pushback
  defuns, the packed vectors and the packages' own internal names 111 / 34, the type tests and
  the string stores 107 / 27, the correctable operators and the package sections 91 / 21.
  Read as the CLI reads it, 4,774 forms failed before: one readtable case leaves
  `*readtable*` inverted and every later form misreads. The dump does not compile on a
  compiled backend at that scale (`#<circular literal>`). Each of the 90 cases alone (source
  -> dump -> interpreter and JVM, before the changes): 22 differed on the interpreter alone,
  57 on both alike, 1 on the JVM alone, 9 only inside the corpus, 1 does not run alone. What
  is left, by cause (a99):
  - on both: `#<...>` printed for a circular or shared literal, a method combination's
    function, a class object as specializer (33 forms); `make-load-form` (a
    `%class-PKG::NAME` tag as data); a symbol the program only read; the empty name printed
    `||`; `eq` of two builds of one quoted constant; a readtable changed at the top level.
  - interpreter alone: what the front end consumes. It drops `defmacro`,
    `define-compiler-macro` and `(setf macro-function)`, folds a parameterized `deftype`, and
    appends what a compiled program asks instead (`macro-function` over the names,
    `%eval-expansion` and its rows, `(declaim (%deftype-instance ...))`) AFTER the program,
    for the packages to exist where it is resolved
    (`UserMacroExpander.emitMacroFunctionTable`); a compile reads declarations and defines
    every top-level function before the first form runs, the interpreter in order, so the
    natives answer until the end and know no macro of the dump, and no `%deftype-instance`
    (6 cases). `reader-per-backend-features` by design (the dump is one target's). A package
    the compile image made (`make-package` of it answers once on a compile, signals here).
  - the JVM alone: `a-package-defining-an-implementation-internal-name-...` compiled from its
    dump prints the condition's type `|CI-OWN-INTERNAL::CI-OI-CONDITION|`.
  Other splices' definitions of names the interpreter binds natively are not guarded, none
  seen to differ: `uiop:symbol-call`, `rontolisp:json-*`, `geom:mesh`/`wireframe`/`read-obj`.
