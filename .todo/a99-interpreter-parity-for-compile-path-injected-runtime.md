# a99: a `--dump-ir` dump re-run on the interpreter: what still differs

Difficulty: High

## Premise (measured 2026-12-24)

The compile path's output run as a PROGRAM by the interpreter -- today only a `--dump-ir`
re-run; `StartupImage` runs the module's own definitions on purpose -- differs from the source
where a spliced definition replaces an interpreter native, where the dump does not spell what
the program held, or where the dump's own lowering expands without the program around it.

Corpus run (the acceptance run; method in `.kb/ir-dump.md`, "Round trip, measured
2026-12-24", harness and commands in
`.todo/artefacts/a99-interpreter-parity-for-compile-path-injected-runtime/`): ci-spec's 1,430
cases as one program, `.class` dump, 17,132 forms, read with `t`/`nil` as each package reads
them: **290 -> 87 failing forms, 91 -> 19 cases differing** (the same 87 and 19 over the
1,429 cases and 17,144 forms of the spec merged since).
Step by step (read with `t`/`nil` as `cl`'s everywhere):

| | failing forms | cases differing |
|---|---|---|
| before | 261 | 90 |
| spliced natives guarded (`#-rontolisp-interpreter`) | 197 | 78 |
| `slot-value` writes left to the consumer | 151 | 56 |
| pushback defuns, packed vectors, a package's own internal names | 111 | 34 |
| class-listing type tests, string stores | 107 | 27 |
| correctable operators, forms printed for their package | 91 | 21 |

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
- A section read in a package of the program's own: not lowered where the package does not
  read `cl`'s names, `nil` and the reader's symbols `cl:`-qualified, a quoted internal name
  `cl::`.

## Left, interpreter alone (the item's own scope)

1. **What the front end consumes and a compiled program gets back in another shape, appended
   after the program** (6 cases: `defmacro-user-macros`,
   `macro-function-and-special-operator-p`, `character-and-compile-of-a-name`,
   `makunbound-and-compiler-macro-function`, `eval-and-compile-run-the-macros-of-the-program`,
   `check-type-tests-what-typep-tests`). `defmacro`, `define-compiler-macro`,
   `define-modify-macro`, `(setf macro-function)` and a parameterized `deftype` are dropped or
   folded; the compiled program gets `macro-function` over the names, `%eval-expansion` and
   its `%eval-user-row-n`, `(declaim (%deftype-instance ...))`, all AFTER the program, where
   the packages their names are spelled in exist (`UserMacroExpander.emitMacroFunctionTable`).
   A compile reads declarations and defines every top-level function before the first form
   runs; the interpreter runs in order, knows no `%deftype-instance`, and its natives know no
   macro of the dump (`(CI-NESTED-M NIL ...)` for T, `The function UEM-M is undefined` under
   `eval`, `(check-type 9 (ci-ct-range 5))` passing). Keeping the natives was measured no
   better; hoisting the `declaim` behind its `deftype` changed nothing. Shape: the dump prints
   the consumed definitions for the interpreter (`#+rontolisp-interpreter`), where they stood
   and as they were read -- the front end has to report them with their place, and a later
   pass may copy the form a place is anchored to; nested `defmacro`s and
   `(setf macro-function)` are consumed elsewhere.
2. `a-package-the-compile-image-made-or-changed` alone: `MAKE-PACKAGE: package already exists:
   CI-IMAGE-MADE` (a compile answers the image's package once).
3. Other splices' definitions over interpreter natives, unguarded, none seen to differ:
   `uiop:symbol-call`, `rontolisp:json-parse`/`-stringify`/`-span`/`-value`,
   `geom:mesh`/`wireframe`/`read-obj`.
4. `reader-per-backend-features`: by design, the dump is one target's.

## Left, the JVM alone

- `a-package-defining-an-implementation-internal-name-keeps-its-own-function`: the dump
  compiled answers `(|CI-OWN-INTERNAL::CI-OI-CONDITION| "ahead")` for `(CI-OI-CONDITION
  "ahead")` (the interpreter re-runs it right). Not isolated.

## Left, every backend (the dump's own fidelity)

- `#<circular literal>` and shared `#n=` structure (`eq` between two quote sites, two builds
  of one quoted constant), a `%define-method-combination` marker's function, a class object
  as a `defmethod` specializer: 33 forms do not read. The corpus dump compiles on no backend.
- A readtable changed at the top level: the dump is standard syntax, the switching forms stay.
- `make-load-form` (a `%class-MLF-PKG::SPOT` tag as data in a package section), a symbol the
  program only read (`an-enumeration-sees-...`), a symbol printed `||` or `|a:b|` for
  `COMMON-LISP-USER::||` and `COMMON-LISP-USER::|a:b|` (two cases),
  `a-run-time-read-interns-in-the-current-package` (one value),
  `setf-macro-function-at-run-time` (`setf MACRO-FUNCTION expects a function, got NIL`; the
  JVM `The function CW-FIRST is undefined`).

## Tests

- `RontoLispCliTest#dumpIrShowsTheExpandedCoreFormsAndRoundTrips` and
  `#dumpIrLeavesShadowedAndUnlowerableFormsAlone` take each new re-run pin;
  `LispPreludeLibraryTest#theEntriesTheInterpreterBindsNativelyAreTheOnesAReadBackProgramKeepsFromIt`
  the native set. The corpus run is the acceptance run; four backends for every fix.
