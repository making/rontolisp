# a99: a `--dump-ir` dump re-run: what still differs

Difficulty: Medium

## Premise (measured 2026-12-25)

The compile path's output run as a PROGRAM -- today only a `--dump-ir` re-run -- differs from
the source where the dump does not spell what the program held.

Corpus run (the acceptance run; method in `.kb/ir-dump.md`, "Round trip, measured", harness
and commands in `.todo/artefacts/a99-interpreter-parity-for-compile-path-injected-runtime/`):
ci-spec's 1,429 cases as one program, `.class` dump, 17,756 forms, read with `t`/`nil` as each
package reads them: **290 -> 0 failing forms, 91 -> 3 cases differing** on the interpreter.

| | failing forms | cases differing |
|---|---|---|
| before | 290 | 91 |
| first two rounds (2026-12-24; the steps in `.kb/ir-dump.md`) | 35 | 7 |
| labels, shared tables, instance tags, labelled `load-time-value` (2026-12-25) | 0 | 3 |

Each of the ten cases that differed last, by itself (source -> dump -> interpreter and JVM,
2026-12-25): eight answer from their dump what they answer from their source on both; the two
left are below.

## Closed

What each fix is and why: `.kb/ir-dump.md`.

- The interpreter alone, but for what is by design (first two rounds).
- The JVM alone (2026-12-25): a compile reading a dump took its one-argument `intern` /
  `find-symbol` calls for calls not yet read for the current package, and the dump's lowering
  did not know a `cl:`-qualified operator (`a-run-time-read-interns-in-the-current-package`,
  `the-empty-name-is-a-symbol-like-any-other`).
- Circular and shared literals (2026-12-25): `#n=` labels inside a form, a read-time table for
  a node two forms reach (`quoted-builds-larger-than-one-function-body`,
  `reader-label-sharing-and-circles-in-a-constant`, `reader-label-shared-between-quote-sites`).
- `make-load-form-literal-object` (2026-12-25): the tag of a class of another package, and the
  `load-time-value` two creation forms share.

The source and the dump of the three programs the pinning test holds answer alike on the
interpreter, the JVM, wasm-GC Preview 1 and the component (2026-12-25, wasmtime 51.0.0).

## Left

1. `an-enumeration-sees-a-symbol-the-program-only-read` (both): a spliced definition's
   parameter is a `cl-user` symbol once a dump is read, so `(apropos-list "%PSW-PAT")` answers
   `(%PSW-PAT)` for `NIL`. The names are the libraries' own (`%PSW-...`, `%BSY-...`); a
   spelling no reader homes in `cl-user` is needed, and what an uninterned name does as a
   parameter on each backend is not measured.
2. A readtable changed at the top level: the dump is standard syntax, the switching forms stay.
3. A class object of a program's own metaclass, and a function object, in a form: `#<...>`.
   No case of the corpus holds one.
4. By design: `reader-per-backend-features` (the dump is one target's).
5. **The corpus dump compiled as ONE program** (the JVM, 2026-12-25; it stopped at
   `#<circular literal>` before). Two stops, neither among the cases the interpreter run
   lists:
   - a literal form compiled ahead that the compile refuses and reruns without
     (`.kb/eval-runtime.md`): the dump is the first run's, so it holds `(DEFUN
     |%EVAL--ahead206| NIL (DEFSTRUCT (SO-BAD (:INITIAL-OFFSET 1)) A))` (ci-spec
     `defstruct-options`), an error to the compile reading it. A dump that is the IR of the
     run the backend accepted would need that backend run.
   - with that one site written back as `(eval '...)` the dump compiles, and its run stops
     making progress in `gray-stream-operators-as-function-values` (case 28 of 1,429), which
     answers right from its own dump. Not analysed; the JVM answers of the cases behind it
     are not measured inside the corpus.

## Left, no case of the corpus differs

- Other splices' definitions over interpreter natives, unguarded: `uiop:symbol-call`,
  `rontolisp:json-parse`/`-stringify`/`-span`/`-value`, `geom:mesh`/`wireframe`/`read-obj`.
- A `locally` declaring `notinline` that a TOP-LEVEL form's compiler macro expands into is
  flattened by the macro pass, so the interpreter applies the carried compiler macro once more
  there. A method combination whose body calls a macro of the program does not compile from the
  dump.
- The shared tables: a unit is defined where its first form stands, so an entry of a type
  defined after that form reads too early; a `load-time-value` cell two FORMS share is two.
- Under a package that does not read `cl`'s names, a `nil` inside a table or a wrapped circle
  prints bare.
- A library's function object of `intern` / `find-symbol` (`#'intern`) is not spelled as the
  verbatim call is; no library of the corpus holds one.

## Not measured

- The corpus dump on the wasm backends (the per-case runs compile on the JVM).
- Each of the 1,429 cases by itself on the JVM: the per-case runs cover the cases the
  interpreter run listed.

## Tests

- `RontoLispCliTest#dumpIrShowsTheExpandedCoreFormsAndRoundTrips` (the re-run pins, and three
  programs compiled from their dumps on the JVM) and
  `#dumpIrLeavesShadowedAndUnlowerableFormsAlone`;
  `LispPreludeLibraryTest#theEntriesTheInterpreterBindsNativelyAreTheOnesAReadBackProgramKeepsFromIt`
  the native set. The corpus run is the acceptance run; four backends for every fix that
  changes what a compile reads.
