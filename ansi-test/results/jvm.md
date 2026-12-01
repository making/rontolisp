# ANSI test suite -- JVM

Each chapter compiled as one program (`-o chapter.jar`) and run with `java -jar chapter.jar`; `ansi-test/README.md` says how.

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**16,228 / 21,574 tests pass (75.2%)** -- 1,957 fail, 3,192 signal an error, 195 were refused by the compiler, 2 ended the run.

0 top-level forms could not be read, 298 could not be compiled or ended the run, 9 did not terminate; every test those forms would have defined is missing from the counts above.

| chapter | tests | pass | fail | error | refused | ended the run | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| arrays | 1,290 | 1,251 | 12 | 27 | 0 | 0 | 97.0% | 9 |
| characters | 259 | 231 | 5 | 23 | 0 | 0 | 89.2% | 8 |
| conditions | 673 | 218 | 102 | 344 | 9 | 0 | 32.4% | 8 |
| cons | 1,722 | 1,570 | 99 | 48 | 5 | 0 | 91.2% | 13 |
| data-and-control-flow | 1,428 | 1,244 | 74 | 89 | 20 | 1 | 87.1% | 11 |
| environment | 210 | 106 | 12 | 79 | 13 | 0 | 50.5% | 8 |
| eval-and-compile | 318 | 236 | 19 | 38 | 25 | 0 | 74.2% | 8 |
| files | 87 | 37 | 10 | 40 | 0 | 0 | 42.5% | 8 |
| hash-tables | 157 | 143 | 7 | 6 | 1 | 0 | 91.1% | 10 |
| iteration | 843 | 768 | 41 | 20 | 14 | 0 | 91.1% | 8 |
| misc | 740 | 690 | 7 | 41 | 2 | 0 | 93.2% | 8 |
| numbers | 1,444 | 1,248 | 103 | 90 | 3 | 0 | 86.4% | 11 |
| objects | 848 | 444 | 36 | 351 | 17 | 0 | 52.4% | 66 |
| packages | 492 | 297 | 77 | 93 | 25 | 0 | 60.4% | 26 |
| pathnames | 215 | 144 | 27 | 44 | 0 | 0 | 67.0% | 8 |
| printer | 2,435 | 1,641 | 515 | 275 | 4 | 0 | 67.4% | 13 |
| rctest | 0 | 0 | 0 | 0 | 0 | 0 | 0.0% | 9 |
| reader | 579 | 216 | 204 | 159 | 0 | 0 | 37.3% | 13 |
| sequences | 3,287 | 3,040 | 150 | 66 | 31 | 0 | 92.5% | 8 |
| streams | 799 | 655 | 66 | 76 | 2 | 0 | 82.0% | 8 |
| strings | 509 | 420 | 71 | 9 | 8 | 1 | 82.5% | 9 |
| structures | 1,394 | 113 | 176 | 1,105 | 0 | 0 | 8.1% | 9 |
| symbols | 1,142 | 1,086 | 28 | 21 | 7 | 0 | 95.1% | 11 |
| system-construction | 77 | 20 | 2 | 46 | 9 | 0 | 26.0% | 8 |
| types-and-classes | 626 | 410 | 114 | 102 | 0 | 0 | 65.5% | 9 |
| **total** | **21,574** | **16,228** | **1,957** | **3,192** | **195** | **2** | **75.2%** | **307** |

## Gap against the interpreter

Passing tests the interpreter has and this backend does not, per chapter, against `results/interpreter.md`.

| chapter | interpreter pass | jvm pass | gap | interpreter rate | jvm rate |
|---|---:|---:|---:|---:|---:|
| structures | 1,022 | 113 | 909 | 79.4% | 8.1% |
| conditions | 600 | 218 | 382 | 89.2% | 32.4% |
| reader | 555 | 216 | 339 | 83.1% | 37.3% |
| cons | 1,749 | 1,570 | 179 | 92.9% | 91.2% |
| objects | 599 | 444 | 155 | 70.8% | 52.4% |
| packages | 444 | 297 | 147 | 88.8% | 60.4% |
| sequences | 3,128 | 3,040 | 88 | 95.2% | 92.5% |
| arrays | 1,328 | 1,251 | 77 | 97.9% | 97.0% |
| streams | 701 | 655 | 46 | 87.5% | 82.0% |
| misc | 734 | 690 | 44 | 99.2% | 93.2% |
| printer | 1,678 | 1,641 | 37 | 68.9% | 67.4% |
| environment | 142 | 106 | 36 | 67.6% | 50.5% |
| data-and-control-flow | 1,277 | 1,244 | 33 | 89.4% | 87.1% |
| eval-and-compile | 259 | 236 | 23 | 84.6% | 74.2% |
| strings | 437 | 420 | 17 | 85.9% | 82.5% |
| iteration | 777 | 768 | 9 | 92.2% | 91.1% |
| system-construction | 28 | 20 | 8 | 36.4% | 26.0% |
| numbers | 1,255 | 1,248 | 7 | 86.9% | 86.4% |
| symbols | 1,091 | 1,086 | 5 | 95.3% | 95.1% |
| characters | 233 | 231 | 2 | 90.0% | 89.2% |
| hash-tables | 144 | 143 | 1 | 91.7% | 91.1% |
| files | 37 | 37 | 0 | 42.5% | 42.5% |
| pathnames | 144 | 144 | 0 | 67.0% | 67.0% |
| rctest | 0 | 0 | 0 | 0.0% | 0.0% |
| types-and-classes | 406 | 410 | -4 | 64.9% | 65.5% |
| **total** | **18,768** | **16,228** | **2,540** | **86.2%** | **75.2%** |

## Most frequent failure reasons

| count | reason |
|---:|---|
| 276 | `The variable *MINI-UNIVERSE* is unbound` |
| 221 | `The value X is not of type X` |
| 220 | `X: there is no class named X` |
| 193 | `The variable *UNIVERSE* is unbound` |
| 183 | `The function DEFGENERIC is undefined` |
| 70 | `The function CLASS-PRECEDENCE-LIST-FOO is undefined` |
| 60 | `refused: Cannot capture variable: X` |
| 56 | `The function SET-UP-PACKAGES is undefined` |
| 51 | `The function DEFCLASS is undefined` |
| 50 | `The variable *METHODS* is unbound` |
| 50 | `refused: X cannot redefine the standard operator X` |
| 32 | `The function PPRINT-TABULAR is undefined` |
| 31 | `The function FORMATTER is undefined` |
| 30 | `The function DEFMETHOD is undefined` |
| 26 | `(X X): The value X is not of type X` |
| 26 | `refused: X: unknown specializer X (a class must be defined by defclass before the method)` |
| 25 | `The function PPRINT-LINEAR is undefined` |
| 25 | `The variable *CLASSES* is unbound` |
| 25 | `Unhandled condition: There is no method on #<function X with qualifiers X and specializers (#X :X X :X X :X X ` |
| 23 | `The assertion (X V 'X) failed.` |
| 22 | `the value is not of the expected type` |
| 21 | `refused: No such package: X` |
| 20 | `The function WITH-CONDITION-RESTARTS is undefined` |
| 19 | `Tail is X, length should be 1` |
| 18 | `refused: Cannot compile symbol reference: X` |
| 18 | `refused: X is only supported as a literal top-level form on the compile path` |
| 17 | `Invalid array rank: #X` |
| 17 | `X: no package named X` |
| 17 | `compile-file-pathname is not supported (no file compiler: nothing names its output)` |
| 16 | `#X#- feature conditionals are not supported by the compiled runtime reader` |
| 16 | `The function PPRINT-FILL is undefined` |
| 15 | `The function SIGNALS-ERROR is undefined` |
| 13 | `#S(X::X X): X::X is not a defined structure type` |
| 13 | `The assertion (X V) failed.` |
| 13 | `The function DEFTYPE is undefined` |
| 13 | `format: not enough arguments for directive ~a` |
| 13 | `refused: setf does not support place: X` |
| 13 | `refused: while compiling defun X: Cannot compile symbol reference: Xm0` |
| 12 | `Function expects 1 argument, got 3` |
| 12 | `No applicable method: X on X` |

