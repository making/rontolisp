# a99: a `--dump-ir` dump re-run on the interpreter: what still differs

Difficulty: High

## Premise (measured 2026-12-24)

The compile path's output run as a PROGRAM by the interpreter -- today only a `--dump-ir`
re-run; `StartupImage` runs the module's own definitions on purpose -- differs from the source
where a spliced definition replaces an interpreter native, where the dump does not spell what
the program held, or where the dump's own lowering expands without the program around it.

Corpus run (the acceptance run; method in `.kb/ir-dump.md`, "Round trip, measured
2026-12-24"): ci-spec's 1,430 cases as one program, `.class` dump, 17,132 forms.

| | failing forms | cases differing |
|---|---|---|
| before | 261 | 90 |
| spliced natives guarded (`#-rontolisp-interpreter`) | 197 | 78 |
| `slot-value` writes left to the consumer | 151 | 56 |
| pushback defuns, packed vectors, a package's own internal names | 111 | 34 |
| class-listing type tests, string stores | 107 | 27 |

Each of the 90 alone, before the changes: 22 interpreter-only, 57 on the JVM alike, 1 JVM-only,
9 only inside the corpus, 1 not runnable alone.

## Closed here

- The original hole 1 (`%baked-packages%` / `%runtime-packages%`): the dump's package defuns
  no longer reach the interpreter. The two-tier table was not needed: the interpreter's natives
  were being replaced, and keep answering now.
- `(%PRELUDE-DEFUN 'name)` (a hole newer than the item): guarded with its defun.
- The original hole 2 (`%error-runtime`): no dump carries it (`HEADS_LEFT_AS_IS`).
- The original hole 3 (typed arrays): a printer loss, not a shadowing -- `#8@(...)` printed
  `#(...)`. Printed with its width now.
- The pushback helpers (`rontolisp::%unread-*`): guarded, and the interpreter's are the
  operators they stand for.
- The dump's context-free lowering of what needs the program: `slot-value` writes, type tests
  listing classes, stores into a string-capable element, the correctable operators.
- A package's own definition of an implementation-internal name printed `CL::`.

## Left, interpreter alone (the item's own scope)

1. **The program's macros** (`defmacro-user-macros`, `macro-function-and-special-operator-p`,
   `setf-macro-function-at-run-time`, `character-and-compile-of-a-name`,
   `makunbound-and-compiler-macro-function`, `eval-and-compile-run-the-macros-of-the-program`).
   The front end drops `defmacro`, `define-compiler-macro`, `define-modify-macro` and
   `(setf macro-function)` and appends what a compiled program asks instead (`macro-function`
   over the names, `%eval-expansion` and its `%eval-user-row-n`) AFTER the program, where the
   packages its names are spelled in exist (`UserMacroExpander.emitMacroFunctionTable`). A
   compile defines every top-level function before the first form runs; the interpreter runs in
   order, so its natives answer until the end and know no macro of the dump
   (`(CI-NESTED-M NIL ...)` for T, `The function UEM-M is undefined` under `eval`). Keeping the
   natives was measured no better. Shape: the dump prints the dropped definitions for the
   interpreter (`#+rontolisp-interpreter`), where they stood and as they were read -- the front
   end has to report them with their place, and a later pass may copy the form a place is
   anchored to; nested `defmacro`s and `(setf macro-function)` are consumed elsewhere.
2. `a-package-the-compile-image-made-or-changed` alone: `MAKE-PACKAGE: package already exists:
   CI-IMAGE-MADE` (a compile answers the image's package once).
3. Other splices' definitions over interpreter natives, unguarded, none seen to differ:
   `uiop:symbol-call`, `rontolisp:json-parse`/`-stringify`/`-span`/`-value`,
   `geom:mesh`/`wireframe`/`read-obj`.
4. `reader-per-backend-features`: by design, the dump is one target's.

## Left, every backend (the dump's own fidelity)

- `#<circular literal>` and shared `#n=` structure (`eq` between two quote sites), a
  `%define-method-combination` marker's function, a class object as a `defmethod`
  specializer: 33 forms do not read. The corpus dump compiles on no backend.
- A section read in a package of the program's own. A rewrite's `NIL` and the reader's own
  symbols (`ReaderSymbols`: `LIST`, `CONS`, `LET`) print bare, and so does what the dump's
  lowering writes: read back where the package does not use `cl` or shadows the name they are
  the package's (`CI-NOCL::NIL`, `CI-RW-BARE::CONS`, `FPG-NL::LET`); a quoted internal name is
  the package's anywhere (`with-standard-io-syntax` lowers to `(%OBJ-NEW '%READTABLE ...)`:
  `unknown instance type CI-APP/TESTS::%READTABLE`). Shape: per section, ask a resolver run
  over the forms whether the package reads `cl`'s names as `cl`'s; where not, do not lower and
  spell `CL:NIL` / `CL:LIST`.
- A readtable changed at the top level: the dump is standard syntax, the switching forms stay.
- `make-load-form` (`%class-MLF-PKG::SPOT`), an `allocate-instance`d object filled by
  `%OBJ-SET` with another layout's slot index, `(check-type x generic-function)` and a type no
  class names, a symbol the program only read (`an-enumeration-sees-...`), the empty name
  printed `||` for `COMMON-LISP-USER::||`, `eq` of two builds of one quoted constant
  (`quoted-builds-larger-than-one-function-body`).

## Tests

- `RontoLispCliTest#dumpIrShowsTheExpandedCoreFormsAndRoundTrips` and
  `#dumpIrLeavesShadowedAndUnlowerableFormsAlone` take each new re-run pin;
  `LispPreludeLibraryTest#theEntriesTheInterpreterBindsNativelyAreTheOnesAReadBackProgramKeepsFromIt`
  the native set. The corpus run is the acceptance run; four backends for every fix.
