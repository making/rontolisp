# n65. Valid programs the compile paths refuse: the ANSI census

Difficulty: Medium

A refusal costs a user the whole build, where the interpreter runs the program and at worst
signals at run time. Instrument: `ANSI_BACKEND=wasm|jvm ansi-test/measure.sh <every chapter>`
(`.todo/715`, "The compile paths"); `REFUSED` lines of `results/logs/*-{wasm,jvm}.log` count
tests, `%%%COMPILE` lines lost forms; measure a fix as a diff of passing names.

Closed 2026-12-03 to 2026-12-06 (each `.kb` file names its pins): the compiler crashes, the free
variable no form defines, the nested `defmacro`, a nested `provide`, `(setf symbol-plist)`,
`(setf mask-field)` (and `setf ldb`'s order), `cons`/`null` result types, a quoted key `fill`
admits, `flet`/`labels` of `nil`/`t`/a keyword, a class object as a `typecase` key, the block
around a `defsetf`/`define-setf-expander` body, a read-time global function object.

## Left (measured 2026-12-06, suite `ca06bd9`, every chapter)

Refused tests: wasm 35, JVM 34 (77 / 76 before), less `handler-bind.9` (fixed after the run).

| shape | tests |
|---|---:|
| `loop` `being`/`across` destructuring and hash clauses | 14, `.todo/029` |
| `(trace (setf f))` read as a one-argument `setf`; `trace` exists on no backend | 3, `.todo/042` |
| `with-simple-restart` / `restart-case` clause shapes; `&whole` | 2 + 2, `.todo/039`, `.todo/031` |
| a macro-time evaluation reads a global the program sets at run time (`*UNIVERSE*`: unbound on the interpreter too, no gap in passes) | 2 |
| `setf` of `char`/`schar` whose string is no variable (`(progn ... s)`): an immutable string has nowhere to be stored back | 2 |
| `with-open-file` option KEYS computed (`(cdr '(nil . :direction))`, `(return-from done x)`): `lowerRuntimeOpenOptions` takes literal keys | 2 |
| `find-class 'logical-pathname` (no such class on any backend) | 2 |
| `macro-function.7`: a `macrolet` expander quoted into code (`Cannot quote: #<function>`) | 1 |
| `handler-case` `:no-error` with a lambda-list keyword (`(z &aux (y x))`): the three backends bind symbols only | 1 |
| a generic redefined with another number of required parameters (`defgeneric.fun.31`) | 1 |
| a `defsetf` expander closing over a run-time `let` (`defsetf.6a`) | 1 |
| `macrolet` naming `nil` (`macrolet.15`): wasm refuses `(NIL)`, the JVM and the interpreter signal | 1 wasm |

Lost forms beyond the eight every chapter loses on all backends, the interpreter included (the
aux `handler-case`/`handler-bind` redefinitions, the `random-state` specializer): a class or a
structure below the top level whose initform reads a variable around it (5 `objects` forms, 1
`structures`), the long-form method combinations (`.kb/clos.md` residuals), a `(:metaclass
'standard-class)` SBCL refuses too.

Rank by tests. `with-open-file` keys and `:no-error` are each one lowering; `char` of a
non-variable string needs a mutable string representation; the macro-time rows need state the
program builds at run time.
