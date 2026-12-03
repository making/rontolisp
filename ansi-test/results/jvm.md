# ANSI test suite -- JVM

Each chapter compiled as one program (`-o chapter.jar`) and run with `java -jar chapter.jar`; `ansi-test/README.md` says how.

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**17,885 / 21,578 tests pass (82.9%)** -- 1,623 fail, 1,909 signal an error, 160 were refused by the compiler, 1 ended the run.

0 top-level forms could not be read, 297 could not be compiled or ended the run, 7 did not terminate; every test those forms would have defined is missing from the counts above.

| chapter | tests | pass | fail | error | refused | ended the run | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| arrays | 1,290 | 1,254 | 9 | 27 | 0 | 0 | 97.2% | 9 |
| characters | 259 | 231 | 5 | 23 | 0 | 0 | 89.2% | 8 |
| conditions | 673 | 600 | 26 | 38 | 9 | 0 | 89.2% | 8 |
| cons | 1,722 | 1,624 | 50 | 48 | 0 | 0 | 94.3% | 13 |
| data-and-control-flow | 1,428 | 1,255 | 67 | 85 | 20 | 1 | 87.9% | 11 |
| environment | 210 | 106 | 12 | 79 | 13 | 0 | 50.5% | 8 |
| eval-and-compile | 318 | 236 | 19 | 38 | 25 | 0 | 74.2% | 8 |
| files | 87 | 37 | 10 | 40 | 0 | 0 | 42.5% | 8 |
| hash-tables | 157 | 143 | 7 | 6 | 1 | 0 | 91.1% | 10 |
| iteration | 843 | 768 | 41 | 20 | 14 | 0 | 91.1% | 8 |
| misc | 740 | 722 | 7 | 9 | 2 | 0 | 97.6% | 8 |
| numbers | 1,444 | 1,250 | 101 | 90 | 3 | 0 | 86.6% | 11 |
| objects | 848 | 540 | 70 | 221 | 17 | 0 | 63.7% | 66 |
| packages | 493 | 299 | 76 | 93 | 25 | 0 | 60.6% | 25 |
| pathnames | 215 | 144 | 27 | 44 | 0 | 0 | 67.0% | 8 |
| printer | 2,436 | 1,640 | 517 | 275 | 4 | 0 | 67.3% | 12 |
| rctest | 0 | 0 | 0 | 0 | 0 | 0 | 0.0% | 9 |
| reader | 579 | 217 | 213 | 149 | 0 | 0 | 37.5% | 12 |
| sequences | 3,287 | 3,178 | 40 | 62 | 7 | 0 | 96.7% | 8 |
| streams | 801 | 670 | 57 | 72 | 2 | 0 | 83.6% | 8 |
| strings | 509 | 455 | 48 | 4 | 2 | 0 | 89.4% | 9 |
| structures | 1,394 | 996 | 77 | 321 | 0 | 0 | 71.4% | 9 |
| symbols | 1,142 | 1,090 | 24 | 21 | 7 | 0 | 95.4% | 11 |
| system-construction | 77 | 20 | 2 | 46 | 9 | 0 | 26.0% | 8 |
| types-and-classes | 626 | 410 | 118 | 98 | 0 | 0 | 65.5% | 9 |
| **total** | **21,578** | **17,885** | **1,623** | **1,909** | **160** | **1** | **82.9%** | **304** |

## Gap against the interpreter

Passing tests the interpreter has and this backend does not, per chapter, against `results/interpreter.md`.

| chapter | interpreter pass | jvm pass | gap | interpreter rate | jvm rate |
|---|---:|---:|---:|---:|---:|
| reader | 555 | 217 | 338 | 83.1% | 37.5% |
| packages | 444 | 299 | 145 | 88.8% | 60.6% |
| cons | 1,749 | 1,624 | 125 | 92.9% | 94.3% |
| arrays | 1,328 | 1,254 | 74 | 97.9% | 97.2% |
| objects | 599 | 540 | 59 | 70.8% | 63.7% |
| printer | 1,678 | 1,640 | 38 | 68.9% | 67.3% |
| environment | 142 | 106 | 36 | 67.6% | 50.5% |
| streams | 701 | 670 | 31 | 87.5% | 83.6% |
| structures | 1,022 | 996 | 26 | 79.4% | 71.4% |
| eval-and-compile | 259 | 236 | 23 | 84.6% | 74.2% |
| data-and-control-flow | 1,277 | 1,255 | 22 | 89.4% | 87.9% |
| misc | 734 | 722 | 12 | 99.2% | 97.6% |
| iteration | 777 | 768 | 9 | 92.2% | 91.1% |
| system-construction | 28 | 20 | 8 | 36.4% | 26.0% |
| numbers | 1,255 | 1,250 | 5 | 86.9% | 86.6% |
| characters | 233 | 231 | 2 | 90.0% | 89.2% |
| hash-tables | 144 | 143 | 1 | 91.7% | 91.1% |
| symbols | 1,091 | 1,090 | 1 | 95.3% | 95.4% |
| conditions | 600 | 600 | 0 | 89.2% | 89.2% |
| files | 37 | 37 | 0 | 42.5% | 42.5% |
| pathnames | 144 | 144 | 0 | 67.0% | 67.0% |
| rctest | 0 | 0 | 0 | 0.0% | 0.0% |
| types-and-classes | 406 | 410 | -4 | 64.9% | 65.5% |
| strings | 437 | 455 | -18 | 85.9% | 89.4% |
| sequences | 3,140 | 3,178 | -38 | 95.5% | 96.7% |
| **total** | **18,780** | **17,885** | **895** | **86.2%** | **82.9%** |

## Most frequent failure reasons

| count | reason |
|---:|---|
| 276 | `The variable *MINI-UNIVERSE* is unbound` |
| 235 | `The variable *UNIVERSE* is unbound` |
| 71 | `The function CLASS-PRECEDENCE-LIST-FOO is undefined` |
| 60 | `refused: Cannot capture variable: X` |
| 56 | `The function SET-UP-PACKAGES is undefined` |
| 51 | `The function DEFGENERIC is undefined` |
| 50 | `The variable *METHODS* is unbound` |
| 50 | `refused: X cannot redefine the standard operator X` |
| 48 | `The function DEFCLASS is undefined` |
| 32 | `The function PPRINT-TABULAR is undefined` |
| 31 | `The function FORMATTER is undefined` |
| 26 | `refused: X: unknown specializer X (a class must be defined by defclass before the method)` |
| 25 | `The function PPRINT-LINEAR is undefined` |
| 25 | `The variable *CLASSES* is unbound` |
| 25 | `Unhandled condition: There is no method on #<function X with qualifiers X and specializers (#X :X X :X X :X X ` |
| 23 | `The assertion (X V 'X) failed.` |
| 22 | `the value is not of the expected type` |
| 21 | `refused: No such package: X` |
| 20 | `The function WITH-CONDITION-RESTARTS is undefined` |
| 20 | `X: there is no class named X` |
| 19 | `Tail is X, length should be 1` |
| 18 | `refused: Cannot compile symbol reference: X` |
| 18 | `refused: X is only supported as a literal top-level form on the compile path` |
| 17 | `Invalid array rank: #X` |
| 17 | `The function DEFMETHOD is undefined` |
| 17 | `X: no package named X` |
| 17 | `compile-file-pathname is not supported (no file compiler: nothing names its output)` |
| 16 | `#X#- feature conditionals are not supported by the compiled runtime reader` |
| 16 | `The function PPRINT-FILL is undefined` |
| 15 | `The function SIGNALS-ERROR is undefined` |
| 14 | `The function DISASSEMBLE is undefined` |
| 13 | `The assertion (X V) failed.` |
| 13 | `The function DEFTYPE is undefined` |
| 13 | `format: not enough arguments for directive ~a` |
| 13 | `refused: setf does not support place: X` |
| 13 | `refused: while compiling defun X: Cannot compile symbol reference: Xm0` |
| 12 | `Function expects 1 argument, got 3` |
| 12 | `No applicable method: X on X` |
| 12 | `Tail is (X), length should be 0` |
| 12 | `The function %OBJ-NEW is undefined` |

