# a99: a `--dump-ir` dump re-run: what still differs

Difficulty: High

## Premise (measured 2026-12-24)

The compile path's output run as a PROGRAM by the interpreter -- today only a `--dump-ir`
re-run; `StartupImage` runs the module's own definitions on purpose -- differs from the source
where a spliced definition replaces an interpreter native, where the dump does not spell what
the program held, or where the dump's own lowering expands without the program around it.

Corpus run (the acceptance run; method in `.kb/ir-dump.md`, "Round trip, measured
2026-12-24", harness and commands in
`.todo/artefacts/a99-interpreter-parity-for-compile-path-injected-runtime/`): ci-spec's 1,429
cases as one program, `.class` dump, 17,361 forms and 217 carried definitions, read with
`t`/`nil` as each package reads them: **290 -> 35 failing forms, 91 -> 7 cases differing**.
Step by step (the first six rows read with `t`/`nil` as `cl`'s everywhere):

| | failing forms | cases differing |
|---|---|---|
| before | 261 | 90 |
| spliced natives guarded (`#-rontolisp-interpreter`) | 197 | 78 |
| `slot-value` writes left to the consumer | 151 | 56 |
| pushback defuns, packed vectors, a package's own internal names | 111 | 34 |
| class-listing type tests, string stores | 107 | 27 |
| correctable operators, forms printed for their package | 91 | 21 |
| (read as each package reads them) | 87 | 19 |
| consumed definitions carried, macro reflection guarded, `%operator-function` | 69 | 14 |
| `notinline` kept, the image's package answered once | 68 | 13 |
| method combinations, run-time macro writes, `setf` of `fdefinition` | 36 | 11 |
| class objects as their read-time `find-class` | 35 | 10 |
| `cl-user` names with no bare spelling, qualified in a package section | 35 | 7 |

## Closed

The item's own scope, the interpreter alone, is closed but for what is by design
(`reader-per-backend-features`: the dump is one target's), and so is the JVM-alone case the
item named. What each fix is and why: `.kb/ir-dump.md`.

- The spliced natives, the pushback helpers, the context-free lowerings, the package sections
  (first round).
- What the front end consumes (`defmacro`, `define-compiler-macro`, `define-modify-macro`,
  `(setf macro-function)`, a parameterized `deftype`, below the top level too): carried behind
  `#+rontolisp-interpreter` where it stood, the appended tables and the spliced reflection
  behind `#-rontolisp-interpreter` (six cases).
- A package the compile image made: the interpreter's `make-package` answers it once.
- The JVM alone: a dumped `type-of` interned its spelling in the current package
  (`CurrentPackageIntern` now leaves a call over `%home-spelling`).
- `setf-macro-function-at-run-time`: `%set-macro-function` is the interpreter's too, and a
  `setf` of `(fdefinition 'name)` stays as written.
- `define-method-combination`: the dump holds the definition, not the marker's function.
- A class object in a form (a specializer written `#.(class-of 1)`): printed as the read-time
  `find-class` that answers it.
- `||`, `|a:b|` and `|"a|` of `cl-user` under another package's section: spelled
  `COMMON-LISP-USER::` there (three cases).

## Left, every backend (the dump's own fidelity)

Each is a form the printer does not spell as the program held it; the corpus dump compiles on
no backend for the first.

1. **Circular and shared literals** (27 forms, 7 more needing what those define; three cases:
   `quoted-builds-larger-than-one-function-body`,
   `reader-label-sharing-and-circles-in-a-constant`, `reader-label-shared-between-quote-sites`).
   A `LispCircularLiteral` prints `#<circular literal>`; structure two quote sites share prints
   twice. `#n=` labels can spell a circle and sharing inside ONE top-level form; the cases also
   share across forms (a `progn` of two `defun`s the front end flattens, an object a macro
   splices into two forms), which a form a line cannot spell.
2. `make-load-form-literal-object`: a `%class-MLF-PKG::SPOT` tag as data in a package section
   (`%OBJ-NEW: unknown instance type MLF-PKG::%class-MLF-PKG::SPOT`).
3. A symbol the program only read (`an-enumeration-sees-a-symbol-the-program-only-read`:
   `(%PSW-PAT)` for `NIL`).
4. A readtable changed at the top level: the dump is standard syntax, the switching forms stay.
5. A class object of a program's own metaclass, and a function object, in a form: `#<...>`.
   No case of the corpus holds one.

## Left, compiled from the dump (measured on the JVM, each case by itself)

The interpreter re-runs both right since the `COMMON-LISP-USER::` spelling; before, they
differed on both.

- `a-run-time-read-interns-in-the-current-package`: the class of the dump stops at its first
  form reading at run time, `(PRINT (LIST (EQ (RD "foo") 'FOO) ...))`, with `Unhandled
  condition: NIL`.
- `the-empty-name-is-a-symbol-like-any-other`: `(multiple-value-list (find-symbol ""))` answers
  `(||)` for `(|| :INTERNAL)`. The dump holds the list already lowered over `%MV-SPILL`, around
  the one-argument call `CurrentPackageIntern` spelled out, which the reading compile spells
  out once more.

## Left, no case of the corpus differs

- The library's one-argument `intern` / `find-symbol` calls that spell no `%home-spelling`
  (`%symbol-in-package`, the baked-table and reader helpers): a compile reading a dump makes
  them read `*package*`. Seen only through `type-of`, fixed.
- Other splices' definitions over interpreter natives, unguarded: `uiop:symbol-call`,
  `rontolisp:json-parse`/`-stringify`/`-span`/`-value`, `geom:mesh`/`wireframe`/`read-obj`.
- A `locally` declaring `notinline` that a TOP-LEVEL form's compiler macro expands into is
  flattened by the macro pass, so the interpreter applies the carried compiler macro once more
  there. A method combination whose body calls a macro of the program does not compile from the
  dump.

## Tests

- `RontoLispCliTest#dumpIrShowsTheExpandedCoreFormsAndRoundTrips` and
  `#dumpIrLeavesShadowedAndUnlowerableFormsAlone` take each new re-run pin;
  `LispPreludeLibraryTest#theEntriesTheInterpreterBindsNativelyAreTheOnesAReadBackProgramKeepsFromIt`
  the native set. The corpus run is the acceptance run; four backends for every fix that
  changes what a compile reads.
