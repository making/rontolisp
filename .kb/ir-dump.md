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
  The IR is untouched (compiled outputs byte-identical, 2026-12-24: `Prog.class` 605,750 B,
  wasm 445,496 B, component 447,071 B, the Workers `hello-java` 2,761 / 1,606 gzip -9 and
  `httpbin` 125,613 / 55,598). Rejected: a marker in the IR for every such entry (a quoted
  name roots the defun in `LibraryDefunPruner`, and `StartupImage`, which runs the module's own
  definitions on purpose, would stop at it); keeping the native by name in the interpreter (a
  program's own `(defun make-package ...)` replaces it on every path, and must).
  **Not guarded: the macro reflection** (`macro-function`, `compiler-macro-function` and its
  writer, `macroexpand`, `macroexpand-1`, `%macroexpand-all`), native on the interpreter too:
  their spliced copies answer from the baked rows of the program's macros, which a dump holds
  nowhere else. Pinned by `LispPreludeLibraryTest#theEntriesTheInterpreterBindsNativelyAreTheOnesAReadBackProgramKeepsFromIt`
  (the 28 natives are the 22 plus those 6) and `dumpIrShowsTheExpandedCoreFormsAndRoundTrips`.
- **A write of a `slot-value` place is left to the consumer** (`LispMacroExpander.CONTEXT_FREE`,
  set by `BuiltinMacroLowering.lower`): the registry-less `setf` knows no class, so `setf`,
  `incf`, `push`, `pop`, a `with-slots` body and a symbol macro over one dumped as
  `(PROGN obj value (ERROR "The slot A is missing"))` and signalled on every backend. The
  refusal propagates out of the enclosing expander, so a `with-slots` holding a write stays
  whole, its body walked (`(setf a v)` becomes `(setq a v)`, which every backend takes as the
  slot write). Pinned by `dumpIrLeavesShadowedAndUnlowerableFormsAlone`.
- **Round trip, measured 2026-12-24** on the ci-spec corpus (1,430 cases as one program, a
  marker line between cases; `.class` dump, 17,132 forms; the interpreter run form by form,
  going on after a failing one, read in the standard syntax with `t`/`nil` as `cl`'s):
  failing forms 261 -> 197 (the guard) -> 151 (the slot writes), cases whose output differs
  90 -> 78 -> 56. Read as the CLI reads it, 4,774 forms fail: one readtable case leaves
  `*readtable*` inverted and every later form misreads. The dump does not compile on a
  compiled backend at that scale either (`#<circular literal>`). Each of the 90 cases alone
  (source -> dump -> interpreter and JVM, before the two changes): 22 differ on the interpreter
  alone, 57 on both alike, 1 on the JVM alone (`package-local-nicknames-read-in-the-package-that-has-them`),
  9 only inside the corpus, 1 does not run alone. What is left, by cause (a99):
  - on both: `#<...>` printed for a circular or shared literal, a method combination's
    function, a class object as specializer; a packed `#8@(...)` literal printed `#(...)`
    (`array-element-type` T, no wrap); a rewrite's `NIL` and bare spellings read in a package
    not using `cl`; `%READTABLE` / `%class-...` instance types spelled in the current package;
    a mutated string literal; `ccase`/`check-type` restarts; a package defining an
    implementation-internal name (`%string-compare` of the library and the package's read as
    one).
  - interpreter alone: the macro reflection (5 cases); the pushback helpers
    (`rontolisp::%unread-*` run as Lisp over natives that already park the character:
    no closed-stream check at a helper call, `file-position` counts the parked character
    twice; 3 cases); `runtime-reads-honor-the-current-readtable`; a package the compile image
    made (`make-package` of it answers once on a compile, signals here);
    `reader-per-backend-features` by design (the dump is one target's).
  Other splices' definitions of names the interpreter binds natively are not guarded, none
  seen to differ: `uiop:symbol-call`, `rontolisp:json-*`, `geom:mesh`/`wireframe`/`read-obj`.
