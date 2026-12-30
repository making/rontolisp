# n66. Compile-path answers the interpreter gets right: the ANSI residue

Difficulty: Medium

What is left of the compile-path gap (`.todo/715`, "The compile paths") once the owned causes are
taken out. Each row is a cross-backend divergence; fix it on all four backends, test first, or
decide it and say so in `doc/{en,ja}`. Instrument: the passing names of a chapter against the
interpreter's (`.todo/715`), and for a form `eval` runs, the same form on the interpreter and in
compiled output (`handler-case` around `(eval '(op))` for every standard function found what the
suite does not).

## Where it stands (suite `ca06bd9`, passing names, 2026-12-27)

| chapter | interpreter | JVM | wasm (Preview 1) |
|---|---:|---:|---:|
| `data-and-control-flow` | 1,392 | 1,389 | 1,384 |
| `eval-and-compile` | 298 | 298 | 297 |
| `symbols` | 1,121 | 1,121 | 1,124 |
| `system-construction` | 43 | 41 | 41 |

No name of these four is left that only the interpreter passes, but the documented or decided ones below: `complement.9`,
`psetf.35`, `rotatef.35`, `load-pathname.1`, `load-truename.1`, and on wasm `apply.4`, `case.5`, `ccase.8`, `ecase.8`,
`function.17`, `dynamic-extent.8`.

The other chapters: `.todo/715`, "The compile paths" (2026-12-25).

## Left (no ANSI test)

Four of the five rows are fixed on `todo/n66` (2026-12-30):
`open` of a file stream reopens the file it names (directly and eval'd); an eval'd updating macro of a
place an eval'd `define-setf-expander` defines reads/stores through the expander's five values; a
reader in quoted data and `eval` named by a string beside a reader count for `EvalReferences`;
non-held literal `read-from-string` text holds its tokens and is judged. 4 backends verified
(interpreter, JVM, wasm P1, component); `WasmTreeShakerCorpusTest` and
`JvmDeadMethodEliminationCorpusTest` green.

Size 2026-12-30 (raw / `gzip -9 -n`): byte-identical to 4c8c8f0222 (`hello-clack` 148,096 / 81,707,
`hello-ningle` 532,964 / 266,870, `httpbin` 72,405 / 37,502, `spring-di` 1,030,600 / 622,517) and,
after merging 1870c4b393, byte-identical to a build of 1870c4b393 (`hello-clack` 146,876 / 81,728,
`hello-ningle` 495,753 / 250,427, `httpbin` and `spring-di` the same). The `open` stream-path
changes are gated on `LispMacroExpander.pathMayTakeStream`, scanned on the program's own source forms
before the bundled libraries are spliced (so java.lisp's `%java-file-open` is not a program's
`open`), and the stream unwrap in the open lowering and wrappers shares that gate; see
`.kb/pathnames.md`.

**Left open: `adjust-array` of a packed array.** The packed `adjust-array` support of the first pass
was reverted: it is gated on `adjustsPackedArray` (packed arrays exist and the program names
`adjust-array`), and hello-ningle's cl-ppcre names `adjust-array` on general/character arrays, so
`hello-ningle` grew 532,964 / 266,870 -> 533,049 / 266,959 (+85 / +89) and was not byte-identical.
A symbol-presence gate cannot separate cl-ppcre's `MAYBE-ACCUMULATE` / `GATHER-STRINGS` calls (their
first arguments are a CLOS slot and a `let*` variable); separating them needs a flow predicate for
"a packed array can reach `adjust-array`" or one runtime helper per program. Packed arrays still
refuse `adjust-array` as before (interpreter and JVM signal, wasm traps; `.kb/adjustable-arrays.md`).
Not run: native rebuild + `CiSpecE2eTest` native leg (ci-spec.yaml changed), `DocExamplesTest`.

## Documented or decided

- An eval'd `defgeneric` or `defclass` of a computed name (`complement.9`, `psetf.35`, `rotatef.35`), `macroexpand-1` of
  a form read at run time whose macro only the compile knew, `load` in a read form where no code calls it, the 102
  functions a read form cannot name: `doc/en/guides/eval-limitations.md`. What a group of the 102
  (`EvalReferences.NOT_REFERENCED_FOR_READ_FORMS`) adds to a 1,075,378 B module, KB raw: CLOS protocol 158, calendar time
  70, bit arrays 70, readtables 51, streams of streams 44, pathnames 39, package changers 32, files 21, logical pathnames
  20, `pprint` 10.
- `*load-truename*` of a file loaded at run time is the path as given, and `load`'s `:verbose` and `:print` write nothing
  (`load.8`/`.13`): `doc/en/reference/functions/load.md`.
- A compiled direct `open`, `load` or `file-write-date` of a computed value that is no pathname designator is a trap on
  wasm, a `type-error` with the datum nil on the JVM, for the bytes (`.kb/pathnames.md`).
- `*load-pathname*`/`*load-truename*` hold the entry file in a compiled program, as a file run by the interpreter does
  (`load-pathname.1`/`load-truename.1` assume a non-loading run; `.kb/read-load-streams.md`, "Load-context variables").
- `most-positive-fixnum` is `2^30-1` on wasm (`.kb/read-time-constants.md`; `incf.9`, `logandc2.3`, `function.17`,
  `case.5`, `ccase.8`, `ecase.8`, `dynamic-extent.8`, `subtypep.fixnum.integer`) and its `call-arguments-limit` 256
  (`apply.4`).
- The `format`/`formatter` traps over every code below #x10000 are an interpreter failure too (`.kb/error-handling.md`,
  "What still traps in EH mode"); the interpreter's `ccase` before the first restart form a program runs is a
  `simple-error` (same file).

## Size of a program that reads forms (wasm raw)

A reader of text the compile does not see carries about 1.0 MB (1,013,621 B for
`a-run-time-read-interns-in-the-current-package` on 2026-12-24; `.kb/eval-runtime.md`, "What a form can reach",
has the breakdown and the per-function sizes). Levers sized there and not made,
each for such a program only:

| lever | raw |
|---|---:|
| `read-preserving-whitespace` as `read`'s body with a flag | -3.3 KB |
| the ten string comparisons over one keyword parse | about -4 KB |
| `nunion`, `nintersection`, `nset-difference` over the non-destructive ones | -2.3 KB |
| a function that reads only literals (`(defun rd (s) (read-from-string s))` whose every call hands a literal): the names of the call sites, which takes a walk across definitions | up to -640 KB a program |

## Closed

2026-12-30: the malformed lambda list and `#'5`/`#'(car cdr)` row was already fixed by 814235a5ff (in the base):
in code both compile with a warning and signal at run time, under `eval` the names and lambda lists are a
`program-error` / `Malformed name:` as the interpreter has them; what is left is the documented lambda-list
keyword of `_eval`'s `lambda` (`.kb/eval-runtime.md`, "Argument counts"). An eval'd symbol macro's place
expands before the value, once, under `eval`'s `setf`, `setq`, `incf` and `psetf` (`%eval-symbol-macro-place`,
`%eval-expand-places-sm`; `.kb/eval-runtime.md`, "The built-in macros"); a `compile` of text a `read-from-string`
literal holds counts the names the text spells; `--no-gc` prints the report of a `%program-error` at its position
and traps (`.kb/no-gc-scalar-wasm.md`). The five Workers are byte-identical.

2026-12-27: an eval'd `setf`, `psetf`, `incf` and the like store in every place the interpreter's do -- `values`, `ldb`,
`subseq`, `(apply #'aref ...)`, `fill-pointer`, an accessor of a structure or a class, a `(setf name)` function of any
origin (`fdefinition.5`), `(eval '#'(setf f))` and `(eval '#'nil)` too; an eval'd form of the right count with a place, a
binding or a clause that is none, and a direct malformed form of any kind, is a `program-error` where it runs
(`.kb/eval-runtime.md`, "The built-in macros", "Argument counts"); `constantp` in a macro knows the `defconstant` above
its call (`constantp.6`; `.kb/read-time-constants.md`); a correctable operator assigns its place in the wasm loop
compilers' eyes (`ctypecase.12`; `.kb/error-handling.md`); a variable of `prog` or of an async lambda named like a macro of
the program is no call of it. 12 `lambda` tests were the chapter splitter's.

2026-12-05 to 2026-12-25: each `.kb` file names its pins (`.kb/eval-runtime.md`, `.kb/read-load-streams.md`,
`.kb/error-handling.md`, `.kb/pathnames.md`, `.kb/defmacro-backquote.md`).
