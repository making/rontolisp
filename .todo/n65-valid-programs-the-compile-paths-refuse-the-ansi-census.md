# n65. Valid programs the compile paths refuse: the ANSI census

Difficulty: Medium

A refusal costs a user the whole build, where the interpreter runs the program and at worst
signals at run time. Instrument: `ANSI_BACKEND=wasm|jvm ansi-test/measure.sh <every chapter>`
(`.todo/715`, "The compile paths"); `REFUSED` lines of `results/logs/*-{wasm,jvm}.log` count
tests, `%%%COMPILE` lines lost forms; measure a fix as a diff of passing names.

Closed 2026-12-03 to 2026-12-07 (each `.kb` file names its pins): the compiler crashes, the free
variable no form defines, the nested `defmacro`, a nested `provide`, `(setf symbol-plist)`,
`(setf mask-field)` (and `setf ldb`'s order), `cons`/`null` result types, a quoted key `fill`
admits, `flet`/`labels` of `nil`/`t`/a keyword, a class object as a `typecase` key, the block
around a `defsetf`/`define-setf-expander` body, a read-time global function object; 2026-12-07
a computed `with-open-file`/`open` option key, a `:no-error` lambda list, `setf` of a
`char`/`schar` whose string is no variable, a `defsetf`/`define-setf-expander` closing over a
`let`, a `macrolet` of `nil`/`t`.

## Left (measured 2026-12-09, suite `ca06bd9`, every chapter, before and after on one base)

Closed 2026-12-09: `find-class` of `logical-pathname`/`restart`/`structure-class` and the
`random-state`/`logical-pathname`/`restart` specializers (`.kb/clos.md`; they also lost
`class-precedence-list-foo`, behind 66 of the 71 `*-CPL` tests on every backend, the interpreter
included), a local macro's function quoted into code (`macro-function.7`,
`.kb/defmacro-backquote.md`). Passing names, interpreter 19,349 -> 19,425, wasm 19,160 ->
19,235, JVM 19,173 -> 19,250 (+78 each, none fewer but the random-input `print.backquote.random.*`
/ `format.e.26`); refused tests 27 -> 24 on both, lost forms 96 -> 71 on both.

What is left on each backend, 24 refused tests:

| shape | tests |
|---|---:|
| `loop` `being`/`across` destructuring and hash clauses | 14, `.todo/029` |
| `(trace (setf f))` read as a one-argument `setf`; `trace` exists on no backend | 3, `.todo/042` |
| `with-simple-restart` / `restart-case` clause shapes; `&whole` (`destructuring-bind.20`, `macrolet.36`) | 2 + 2, `.todo/039`, `.todo/031` |
| a macro-time evaluation reads `*UNIVERSE*`, which the program sets at run time (`macroexpand.3`, `macroexpand-1.3`; unbound on the interpreter too, no gap in passes) | 2 |
| a generic redefined with another number of required parameters (`defgeneric.fun.31`): a compiled generic has one dispatcher, one lambda list | 1 |

Lost forms beyond the 48 every chapter loses on all backends, the interpreter included (the aux
`handler-case`/`handler-bind` redefinitions): a class or a structure below the top level whose
initform reads a variable around it (5 `objects` forms, 1 `structures`), the long-form method
combinations (`.kb/clos.md` residuals), a `(:metaclass 'standard-class)` SBCL refuses too.

The one row this item still owns is `defgeneric.fun.31` (1 test; a design of its own: register
the redefinition under another internal name and switch the binding when the second
`defgeneric` runs). `*UNIVERSE*` is no gap. Re-measure every chapter before taking it.
