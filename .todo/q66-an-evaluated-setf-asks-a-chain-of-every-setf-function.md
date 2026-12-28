# An evaluated `setf` asks a chain of every `(setf name)` function

Difficulty: Medium

Where a module evaluates, `%eval-setf-function` (`LispMacroExpander.evalSetfRuntime`, `segmentedNameDispatch`) compares
the place's name with the name of each `(setf name)` function of the program and answers `#'(setf name)`. In wasm an arm
is about 48 bytes: the compare, the test of the function cell, the value by its number, the undefined-function report. In
hello-ningle its three segments are 5,539 + 6,500 + 2,757 B (`-Drontolisp.wasm.debug-func-sizes=1`).

Tried 2026-12-28 in a scratch copy, not committed: no chain, but the lookup a computed `(fdefinition (list 'setf n))` makes,

    (let ((s (%setf-function-symbol op))) (if (fboundp s) (symbol-function s) <the miss>))

Raw / `gzip -9`:

| program | the chain | the lookup |
| --- | ---: | ---: |
| hello-ningle | 583,648 / 286,131 | 561,844 / 277,204 |
| P1, eight arms (three functions of its own), `--optimize` | 687,676 / 238,046 | 687,159 / 237,795 |
| the same, `--optimize=size` | 344,263 / 182,405 | 343,706 / 182,022 |

hello-ningle: code -18.3 KB, globals -2.5 KB (507 fewer), 20 functions fewer. The small program answers the same with both
at both levels: `(setf (f o) v)` read and evaluated for an accessor, a `:writer`, a `(defun (setf f) ...)`, one an evaluated
form defines, one nothing defines, `incf` and `with-accessors`, all in a package of its own. Nothing else was run: no test,
no Worker request, no other backend.

## Plan

1. Say which functions hello-ningle loses. Two are segments. If one of the others is a `(setf name)` function, the chain's
   `#'` was what made it a value and the lookup finds no row: an evaluated assignment would become an undefined-function.
   Then the row has to stay (`WasmLispCompiler.nameProducers`).
2. Take the lookup on wasm where no program that evaluates, reads or loads grows.
3. The JVM: the segments are there for the 64 KB method limit
   (`JvmLispCompilerTest#anEvaldSetfFindsItsSetfFunctionThroughSegmentsTheJitCompiles`). Measure the classes; one shape for
   both backends if the lookup is no larger.
4. `_eval` itself (2,666 B in hello-ningle, 3,740 B in `(print (eval (read)))`): a third of its printed instructions repeat
   longer runs, one of 60 lines four times and one of 26 six times. Shared exits are estimated at 600 to 900 B; not measured.
5. `WasmValueMakers.noteEvaluation` may be redundant: `_eval` is reached exactly where a reached unit evaluates, so
   `nameProducers` could take `_eval` in place of those units. The bytes must not move.
