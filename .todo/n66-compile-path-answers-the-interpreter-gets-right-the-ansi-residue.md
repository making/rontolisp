# n66. Compile-path answers the interpreter gets right: the ANSI residue

Difficulty: Medium

What is left of the compile-path gap (`.todo/715`, "The compile paths") once the owned causes are
taken out. Each row is a cross-backend divergence; fix it on all four backends, test first, or
decide it and say so in `doc/{en,ja}`. Instrument: the passing names of a chapter against the
interpreter's (`.todo/715`), and for a form `eval` runs, the same form on the interpreter and in
compiled output (`handler-case` around `(eval '(op))` for every standard function found what the
suite does not).

## Left (suite `ca06bd9`; `data-and-control-flow` measured 2026-12-25, the others 2026-12-24)

Passing names (wasm is Preview 1):

| chapter | interpreter | JVM | wasm |
|---|---:|---|---:|
| `data-and-control-flow` | 1,390 | 1,386 | 1,341 on 2026-12-24 |
| `eval-and-compile` | 263 | 243 -> 277 | 276 |
| `system-construction` | 33 | 29 -> 33 | 33 |
| `symbols` | 1,102 | 1,100 | not run |

The JVM's 1,386 is the chapter's run (1,379) and the seven names closed after it, run on both backends in a program of
their own files (`defsetf`, `define-setf-expander`, `ccase.31`); the chapter was not run on wasm again.

The names only the interpreter passes there, all of them but the decided ones below, on both
backends:

| shape | tests |
|---|---|
| an eval'd `(setf (f 'a) 'b)` of a `(setf f)` that `(setf (fdefinition (list 'setf f)) ...)` or an eval'd `defun` defines assigns nothing (documented): `%eval-setf-form` knows the compiled definitions only | `fdefinition.5` |
| `constantp`, asked while a macro of the program expands, does not know a `defconstant` above it | `constantp.6` |
| an eval'd `defgeneric` / `defclass` of a computed name (documented) | `complement.9`, `psetf.35`, `rotatef.35` |
| wasm only: `ctypecase.12` ends in a trap (`cast failure`) in the chapter's module; the form alone answers right | `ctypecase.12` |

No ANSI test:

| shape | where |
|---|---|
| `adjust-array` of a packed vector: CL answers a fresh array of the same element type (SBCL: new slots zero); the interpreter and the JVM refuse it (`not applicable to a packed ... array`), wasm traps (`WasmLispCompilerIntegrationTest#compileAdjustArrayTrapsOnAPackedFloatArray`). `expandAdjustArray` writes the whole copy at each site; a prelude function over `%array-alike` behind one representation test per site would do. The Workers' own sources (`examples/cloudflare-workers`) spell no `adjust-array` (2026-12-24); the systems they splice were not searched, so build the two clack Workers before and after | all four |
| a malformed form handed to `eval` that no count tells (probe 2026-12-25): `(dolist (x) 1)` nil and `(dotimes (i) 1)` a `type-error` of `<` on the compile paths, a `program-error` worded `Index 1 out of bounds for length 1` on the interpreter; `(cond ())` a null dereference on the JVM, a trap (`cast failure`) on wasm, a `type-error` on the interpreter. One in text a string literal holds is not judged at all: only its names are read | all four |
| a direct call of an operator an earlier pass walks fails the compile with that pass's text where a wrong count is judged as a call-time `program-error`: `(when)`, `(let)`, `(dolist)`, `(the)`, `(case)`, `(prog1)`, `(multiple-value-bind)`, `(nth-value 1)`, `(lambda)`, `(block)`, `(push 1 2)`, `(pop 5)`, and in a function's body alone `(check-type 1)`, `(assert)` (`settleDefunTails`, `FreeVarAnalyzer`, `expandSetf`); SBCL compiles each into the run-time error | both |
| an eval'd `(setf (values a b) ...)`, `(setf (ldb ...) ...)`, `(setf (subseq ...) ...)`, `(setf (apply #'aref ...) ...)`, `(setf (fill-pointer v) ...)` and a structure accessor's assign nothing (documented), and a symbol macro's place runs after the value (`.kb/eval-runtime.md`, "The built-in macros") | both |
| `(eval '#'(setf f))` of a compiled `(defun (setf f) ...)`: a null dereference on the JVM, a trap on wasm, the function on the interpreter; close to `fdefinition.5` | both |
| an eval'd `(incf (lst x))` or another updating macro of a place an eval'd `define-setf-expander` defined calls `lst` to read it, not the access form, so an accessor that names no function is undefined; compiled code reads through the access form. The rows would build on the expander's five values instead of `%eval-once-place` | both |
| `(eval (list 'open stream))` of a file stream: a `type-error` on the JVM, a trap on wasm; the interpreter opens its file | both |
| what the rule of `EvalReferences` does not count: a reader inside quoted data (`(eval '(eval (read-from-string s)))`), and `eval` reached by a string beside a reader (`(funcall (intern "EVAL") (read))`; counting the string "EVAL" would make a reader of anything of every program that prints it). Such a program names only what its data spells | both |
| `(eval '#'nil)` where no local function is named `nil`: nil on the compile paths, `FUNCTION expects a function name or lambda expression, got NIL` on the interpreter | both |
| `(compile nil (read-from-string "(lambda () (dolist (x l) x))"))` with no `eval`: the names the text spells count only beside an `eval` (`compile` and `coerce` say nothing of what a form names), so the row of `dolist` is missing | both |
| `macroexpand-1` of a form read at run time whose macro only the compile knew signals; `eval` expands it | both |
| a form read at run time cannot name 102 functions (`EvalReferences.NOT_REFERENCED_FOR_READ_FORMS`, listed in `doc/en/guides/eval-limitations.md`). What a group adds to a 1,075,378 B module, KB raw: CLOS protocol 158, calendar time 70, bit arrays 70, readtables 51, streams of streams 44, pathnames 39, package changers 32, files 21, logical pathnames 20, `pprint` 10 | both |
| `load` in a form read at run time is an undefined function where no code of the program calls `load` (documented): a reference to it keeps every library definition from the pruner, which a program that calls it pays already | both |
| `*load-truename*` of a file loaded at run time is the path as given, the interpreter's is absolute (documented) | both |
| `load`'s `:verbose` and `:print` write nothing (documented); `load.8`/`.13` read the output | all four |
| a compiled direct `open`, `load` or `file-write-date` of a computed value that is no pathname designator: a trap on wasm, a `type-error` with the datum nil on the JVM (decided for the bytes, `.kb/pathnames.md`) | both |

Before the next round, measure the other chapters on wasm and the JVM: they were last measured
2026-12-07.

## Size of a program that reads forms (measured 2026-12-24, wasm raw)

A reader of text the compile does not see carries about 1.0 MB (1,013,621 B for
`a-run-time-read-interns-in-the-current-package`; `.kb/eval-runtime.md`, "What a form can reach",
has the breakdown and the per-function sizes). Levers sized there and not made,
each for such a program only:

| lever | raw |
|---|---:|
| `read-preserving-whitespace` as `read`'s body with a flag | -3.3 KB |
| the ten string comparisons over one keyword parse | about -4 KB |
| `nunion`, `nintersection`, `nset-difference` over the non-destructive ones | -2.3 KB |
| a function that reads only literals (`(defun rd (s) (read-from-string s))` whose every call hands a literal): the names of the call sites, which takes a walk across definitions | up to -640 KB a program |

Closed 2026-12-25: every form `eval` runs binds a special by name (`lambda`, `destructuring-bind`, `loop`, `dolist`,
...), and a name a compiled form only declares special for itself is none of eval's (`macrolet.43`;
`.kb/eval-runtime.md`, "Specials"); a wrong argument count of an eval'd macro or special form is a `program-error`,
and a direct one where the backend judges it ("Argument counts"); an eval'd `setf` and `psetf` run the arguments of a
place ahead of its value ("The built-in macros"); an eval'd `open`, `load` and `file-write-date` check their path
(`.kb/pathnames.md`); `load` in a read form of a program whose code calls it ("What a form can reach"); a macro handed
a `defsetf` reads it as written (`defsetf.error.1`, `defsetf.1`, `define-setf-expander.error.1`;
`.kb/defmacro-backquote.md`); an eval'd `defsetf` or `define-setf-expander` stores (`defsetf.7a`,
`define-setf-expander.6`/`.7`; "The built-in macros"); a `ccase` under a consumer of several values keeps its restart
(`ccase.31`; `.kb/error-handling.md`). What a program's own `defsetf` does not store in is `q02`.

Closed 2026-12-24, second round (`.kb/eval-runtime.md`): an eval'd `push`, `pop` and `pushnew`
evaluate the item, then the place's subforms, once ("Argument counts"); `(eval '(find-class ...))`
and `(eval '(compile ...))` of quoted data, `eval` named as a value, a symbol quoted inside the
data, the two other readers; a program whose every read and built symbol comes from a string
literal names what the literals spell, 57 to 76% smaller than a reader of anything ("What a form
can reach"); a local function or macro named `nil` (`flet.49`/`.50`, `labels.24`/`.25`,
`macrolet.16`) and a destructured value that is no list (`destructuring-bind.error.10`) ("The
built-in macros").

Closed 2026-12-24 (each `.kb` file names its pins): an eval'd `defmacro`,
`(setf macro-function)` and `define-compiler-macro`, a run-time-named macro (33 tests), the
standard functions, condition classes and argument tails a form read at run time names, an eval'd
`make-array`'s `:element-type`, `#'read-line`'s eof-error-p (`.kb/eval-runtime.md`,
`.kb/read-load-streams.md`); `load` of a stream and its keyword checks (`.kb/read-load-streams.md`,
"Load-context variables and `load` options"); an eval'd `ccase`, `ctypecase`, `check-type` and
`assert` in a program that uses restarts (`.kb/error-handling.md`, "The correctable operators in
restart mode"); an eval'd `symbol-function` checks its arguments (`.kb/eval-runtime.md`, "Argument
counts"). `find-symbol.5` and `find-symbol.order.1` pass since one symbol answers to both colon
counts.

Closed 2026-12-05 to 2026-12-09: `array-displacement` of a packed vector, an eval'd `declaim
special` and the special-binding forms, the stream of an `end-of-file` with no stream argument,
`open`'s keys as a value and computed, a repeated `:start`/`:end` of a Gray rewrite,
`do-all-symbols` over a special (`.kb/read-load-streams.md`, `.kb/eval-runtime.md`).

Decided, not gaps: `*load-pathname*`/`*load-truename*` hold the entry file in a compiled program,
as a file run by the interpreter does (`load-pathname.1`/`load-truename.1` assume a non-loading
run; the suite's own drivers remove them when `*load-pathname*` is set; `.kb/read-load-streams.md`,
"Load-context variables"); `most-positive-fixnum` is `2^30-1` on wasm (`.kb/read-time-constants.md`;
`incf.9`, `logandc2.3`, `function.17`, `case.5`, `ccase.8`, `ecase.8`, `dynamic-extent.8`,
`subtypep.fixnum.integer`) and its `call-arguments-limit` 256 (`apply.4`); the `format`/`formatter`
traps over every code below #x10000 are an interpreter failure too (`.kb/error-handling.md`, "What
still traps in EH mode"); the interpreter's `ccase` before the first restart form a program runs is
a `simple-error` (`.kb/error-handling.md`).
