# r43. A library's own macros in the forms it evaluates at run time (compiled output)

Difficulty: High

A compiled program's `eval` and `compile` expand the macros the program defines
(`.kb/eval-runtime.md`, "A macro of the program") but none a spliced library defines: "a library's:
not carried", for its size. Four of the libraries probed until 2027-01-01 stop there when compiled,
all of them right on the interpreter:

| library | the form it makes | the JVM and Preview 1 say |
|---|---|---|
| fiveam | a test body, `(compile nil '(lambda () ... named-lambda ...))` in `register-test` | `The function ALEXANDRIA:NAMED-LAMBDA is undefined` |
| cl-markup | `(eval '(cl-markup:markup ...))` in `markup*` | `The function CL-MARKUP:MARKUP is undefined` |
| djula | arnesi's code walker asks `macroexpand-1` of a call of a library's macro | `macroexpand-1: a compiled program cannot expand a macro at run time` |
| petalisp | its native backend compiles kernels that name its own macros | as fiveam (the JVM; `.kb/asdf.md`) |

fiveam alone is a test framework dozens of libraries' own suites use.

## Plan

1. Measure what the quoted data of a LIVE library function names, after `LibraryDefunPruner` has run:
   a macro is carried only where a function that stays evaluates or compiles data that spells it. The
   trap recorded in `.kb/eval-runtime.md` is the other way round: selecting by every quoted symbol of
   every spliced library made 10 example programs grow.
2. Carry those as `MacroRow`s, to the same fixpoint the program's own rows have.
3. A form built by a function the walk cannot read (`(list 'named-lambda ...)` in a helper) is found
   by the spelling in that helper's quoted data, as the program's own is.

No program of the size report may grow: none of them evaluates a form that names a library's macro.
Check `hello-clack` (clack's `eval` keeps every defun in a cell), `hello-ningle`, the `httpbin` Worker.

Test first: ci-spec `eval-and-compile-run-the-macros-of-the-program` has the program's half; a
library's half needs a spliced system (`AsdfLibraryE2eSupport`, a small tree with one macro and one
function that evaluates a call of it), or the existing FiveAM probe below.

Probe: `(ql:quickload "fiveam")`, `(def-suite s) (in-suite s) (test add (is (= 3 (+ 1 2))))`,
`(run! 's)`.
