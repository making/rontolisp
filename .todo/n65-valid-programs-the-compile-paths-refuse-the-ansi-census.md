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

## Left (measured 2026-12-06, suite `ca06bd9`, every chapter; less the rows closed 2026-12-07)

Refused tests 2026-12-06: wasm 35, JVM 34. 2026-12-07, chapters `streams`, `conditions`,
`strings`, `data-and-control-flow` measured before and after as a diff of passing names: wasm
3,052 -> 3,059, JVM 3,057 -> 3,064 (+7 each, none fewer); refused 11 / 10 -> 4 / 4 (the 039 and
031 rows). The interpreter 3,079 -> 3,094 (+15, none fewer: a free special declaration no longer
reaches a lambda's `&optional`/`&aux` init forms). What is left, every chapter, is the 27 of the table on each backend.

| shape | tests |
|---|---:|
| `loop` `being`/`across` destructuring and hash clauses | 14, `.todo/029` |
| `(trace (setf f))` read as a one-argument `setf`; `trace` exists on no backend | 3, `.todo/042` |
| `with-simple-restart` / `restart-case` clause shapes; `&whole` | 2 + 2, `.todo/039`, `.todo/031` |
| a macro-time evaluation reads a global the program sets at run time (`*UNIVERSE*`: unbound on the interpreter too, no gap in passes) | 2 |
| `find-class 'logical-pathname`: rontolisp has no logical-pathname type (`.kb/pathnames.md`), so a class without one would answer `typep` wrong | 2 |
| `macro-function.7`: a `macrolet` expander quoted into code (`Cannot quote: #<function>`); a local macro closes over no binding (CLHS macrolet), so its source could be emitted as a lambda | 1 |
| a generic redefined with another number of required parameters (`defgeneric.fun.31`): a compiled generic has one dispatcher, one lambda list | 1 |

Lost forms beyond the eight every chapter loses on all backends, the interpreter included (the
aux `handler-case`/`handler-bind` redefinitions, the `random-state` specializer): a class or a
structure below the top level whose initform reads a variable around it (5 `objects` forms, 1
`structures`), the long-form method combinations (`.kb/clos.md` residuals), a `(:metaclass
'standard-class)` SBCL refuses too.

Rank by tests. The rows this item still owns are 2 + 2 + 1 + 1 tests and each needs a design of
its own (a logical-pathname type, a macro function emitted as code, a generic whose lambda list
changes at run time); `*UNIVERSE*` is no gap. Re-measure every chapter before taking one.
