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

| shape | where |
|---|---|
| `adjust-array` of a packed vector: CL answers a fresh array of the same element type (SBCL: new slots zero); the interpreter and the JVM refuse it (`not applicable to a packed ... array`), wasm traps (`WasmLispCompilerIntegrationTest#compileAdjustArrayTrapsOnAPackedFloatArray`). `expandAdjustArray` writes the whole copy at each site; a prelude function over `%array-alike` behind one representation test per site would do. The Workers' own sources (`examples/cloudflare-workers`) spell no `adjust-array` (2026-12-24); the systems they splice were not searched, so build the two clack Workers before and after | all four |
| a malformed lambda list, `#'5` and `#'(car cdr)` (probed 2026-12-27). In code the compile fails (`Parameter must be a symbol: 5`, `Cannot compile: #'5`) where the interpreter and SBCL signal a `program-error` when the form runs. Under `eval` `(lambda (5) 1)` is a function, `(funcall (lambda (5) 1) 2)` 1, `(destructuring-bind (5) '(1) 1)` `(1)`, `(destructuring-bind 5 '(1) 1)` a `type-error`, each a `program-error` on the interpreter; `(defun 5 () 1)` answers 5 on wasm, a `type-error` with the datum nil on the interpreter and the JVM. The lambda list would be one more `MacroCallShapes.Pieces`; `UserMacroExpander.malformedForm` leaves `function` alone because the walk meets the type specifier too | both |
| an eval'd symbol macro's place runs after the value (`.kb/eval-runtime.md`, "The built-in macros") | both |
| an eval'd `(incf (lst x))` or another updating macro of a place an eval'd `define-setf-expander` defined calls `lst` to read it, not the access form, so an accessor that names no function is undefined (documented); compiled code reads through the access form. The rows would build on the expander's five values instead of `%eval-once-place` | both |
| `(eval (list 'open stream))` of a file stream: a `type-error` on the JVM, a trap on wasm; the interpreter opens its file | both |
| what the rule of `EvalReferences` does not count: a reader inside quoted data (`(eval '(eval (read-from-string s)))`), and `eval` reached by a string beside a reader (`(funcall (intern "EVAL") (read))`; counting the string "EVAL" would make a reader of anything of every program that prints it). Such a program names only what its data spells | both |
| `(compile nil (read-from-string "(lambda () (dolist (x l) x))"))` with no `eval`: the names the text spells count only beside an `eval` (`compile` and `coerce` say nothing of what a form names), so the row of `dolist` is missing | both |
| a malformed form in a `--no-gc` function is refused as `unsupported operation '%PROGRAM-ERROR'`, at its position: `NoGcWasmCompiler` should print the report the form carries | `--no-gc` |
| a malformed form in text a string literal holds, in a program that reads no other: only its names are read, so it is not judged (`.kb/eval-runtime.md`, "Argument counts") | both |

Every backend answers alike and SBCL differently (2026-12-27): `((lambda (&key #1=#:foo) #1#) :foo 12)` refuses `:foo`;
`(let ((x 1 2)) x)` and `(lambda (x x) 1)` are taken; `(return-from nowhere 1)` and `(tagbody (go nowhere))` under `eval`
are a `simple-error`, `(5 6)` a `type-error`, each a `program-error` there.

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
