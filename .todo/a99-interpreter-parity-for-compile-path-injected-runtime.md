# a99: a `--dump-ir` dump re-run on the interpreter: what still differs

Difficulty: High

## Premise (measured 2026-12-24, integration at `5405e370a` plus this item's two changes)

The compile path's output run as a PROGRAM by the interpreter -- today only a `--dump-ir`
re-run; `StartupImage` runs the module's own definitions on purpose -- differs from the source
where a spliced definition replaces an interpreter native, where the dump does not spell what
the program held, or where a lowered form meets an interpreter built-in with another contract.

Corpus run (the acceptance run; method in `.kb/ir-dump.md`, "Round trip, measured
2026-12-24"): ci-spec's 1,430 cases as one program, `.class` dump, 17,132 forms.

| | failing forms | cases differing |
|---|---|---|
| before | 261 | 90 |
| spliced natives guarded (`#-rontolisp-interpreter`) | 197 | 78 |
| `slot-value` writes left to the consumer | 151 | 56 |

Each of the 90 alone, before the changes: 22 interpreter-only, 57 on the JVM alike, 1 JVM-only,
9 only inside the corpus, 1 not runnable alone.

## Closed here

- The original hole 1 (`%baked-packages%` / `%runtime-packages%`): the dump's package defuns
  no longer reach the interpreter (12 interpreter-only cases; `runtime-package-api`,
  `loop-being-symbols`, ...). The two-tier table was not needed: the interpreter's natives
  were being replaced, and keep answering now.
- `(%PRELUDE-DEFUN 'name)` (a new hole since the item was written): guarded with its defun.
- `(setf (slot-value ...))` dumped as a missing-slot error (22 cases, both paths).
- The original hole 2 (`%error-runtime`): no dump carries it; the dump leaves the condition
  designators unexpanded (`BuiltinMacroLowering.HEADS_LEFT_AS_IS`).

## Left, interpreter alone (the item's own scope)

1. **Macro reflection** (`defmacro-user-macros`, `macro-function-and-special-operator-p`,
   `character-and-compile-of-a-name`, `makunbound-and-compiler-macro-function`,
   `eval-and-compile-run-the-macros-of-the-program`): the dump holds the program's macros only
   as the baked rows of the spliced `macro-function` family, which run on the interpreter and
   answer differently (`(CI-NESTED-M NIL ...)` for T, `:FUNCTION` for `:MACRO`, `The function
   MFP-MAC is undefined`). Keeping the natives instead was measured no better (the natives know
   no macro of the dump). Either the rows register with the interpreter's macro table, or the
   dump prints the `defmacro`s for it.
2. **Pushback helpers** (`file-position-of-a-character-file-stream-is-its-byte-offset`,
   `stream-operators-refuse-a-closed-stream`, `stream-operators-refuse-a-stream-of-the-wrong-direction`):
   `rontolisp::%unread-char-push` &c run as Lisp over natives that already park the character.
   No check at a helper call (a compile wraps the stream in `%check-stream`), and
   `%unread-file-position` subtracts the parked character a second time (-1 for 1). Shape:
   bind the seven helper names natively to the operators they stand for (rows in
   `InternalCallShapes`, the census test) and guard unread-char.lisp's defuns in the dump as
   the prelude's are.
3. `runtime-reads-honor-the-current-readtable`: a read's end position answers 4 where the
   source answers 5, and 1 for 2. Not isolated.
4. `a-package-the-compile-image-made-or-changed` alone: `MAKE-PACKAGE: package already exists:
   CI-IMAGE-MADE` (a compile answers the image's package once).
5. Other splices' definitions over interpreter natives, unguarded, none seen to differ:
   `uiop:symbol-call`, `rontolisp:json-parse`/`-stringify`/`-span`/`-value`,
   `geom:mesh`/`wireframe`/`read-obj`. The guard takes any splice that reports its names as the
   prelude does (`CompileFrontend.Result.preludeFunctions`).

## Left, every backend (the dump's own fidelity; split off if it grows)

- `#<circular literal>`, `#<function ...>` (`%define-method-combination`), a class object as a
  `defmethod` specializer: 33 forms do not read. The corpus dump compiles on no backend.
- A packed vector literal prints `#(...)`: `(array-element-type #32@(1 2))` answers T and a
  store does not wrap (999 for 231) -- the original hole 3, a printer loss, not a shadowing.
- A readtable changed at the top level: the dump is standard syntax, the switching forms stay.
- A package not using `cl`: a rewrite's `NIL` and bare spellings read as the package's own
  (`CI-NOCL::NIL`, `CI-RW-BARE::CONS`, `FPG-NL::LET`), `%READTABLE` and `%class-...` instance
  types spelled in the current package (`unknown instance type CI-APP/TESTS::%READTABLE`).
- A package defining an implementation-internal name: the library's `CL::%STRING-COMPARE` and
  the package's own read as one function (`<: The value :MINE is not of type REAL`, 35 forms).
- A mutated string literal (`%ASET on a string literal`; the JVM `String cannot be cast to
  ArrayList`), `ccase`/`ctypecase`/`check-type`/`assert` with `store-value`, `make-load-form`,
  an `allocate-instance`d object filled by `%OBJ-SET` with another layout's slot index.

## Tests

- `RontoLispCliTest#dumpIrShowsTheExpandedCoreFormsAndRoundTrips` and
  `#dumpIrLeavesShadowedAndUnlowerableFormsAlone` take each new re-run pin;
  `LispPreludeLibraryTest#theEntriesTheInterpreterBindsNativelyAreTheOnesAReadBackProgramKeepsFromIt`
  the native set. The corpus run is the acceptance run; four backends for every fix.
