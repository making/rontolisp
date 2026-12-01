# ANSI test suite -- wasm-GC

Each chapter compiled as one program (`-o chapter.wasm`) and run under `wasmtime run --dir .`; `ansi-test/README.md` says how.

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**16,210 / 21,569 tests pass (75.2%)** -- 1,959 fail, 3,167 signal an error, 194 were refused by the compiler, 39 ended the run.

0 top-level forms could not be read, 307 could not be compiled or ended the run, 13 did not terminate; every test those forms would have defined is missing from the counts above.

| chapter | tests | pass | fail | error | refused | ended the run | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| arrays | 1,290 | 1,251 | 12 | 25 | 0 | 2 | 97.0% | 9 |
| characters | 259 | 231 | 5 | 23 | 0 | 0 | 89.2% | 8 |
| conditions | 673 | 218 | 102 | 344 | 9 | 0 | 32.4% | 8 |
| cons | 1,722 | 1,570 | 99 | 48 | 5 | 0 | 91.2% | 13 |
| data-and-control-flow | 1,428 | 1,233 | 77 | 96 | 21 | 1 | 86.3% | 11 |
| environment | 210 | 103 | 14 | 79 | 13 | 1 | 49.0% | 8 |
| eval-and-compile | 318 | 235 | 20 | 38 | 25 | 0 | 73.9% | 8 |
| files | 87 | 37 | 10 | 40 | 0 | 0 | 42.5% | 8 |
| hash-tables | 157 | 143 | 7 | 6 | 1 | 0 | 91.1% | 10 |
| iteration | 843 | 768 | 41 | 20 | 14 | 0 | 91.1% | 8 |
| misc | 740 | 692 | 7 | 41 | 0 | 0 | 93.5% | 8 |
| numbers | 1,444 | 1,246 | 107 | 88 | 3 | 0 | 86.3% | 11 |
| objects | 848 | 444 | 36 | 351 | 17 | 0 | 52.4% | 66 |
| packages | 492 | 297 | 77 | 93 | 25 | 0 | 60.4% | 26 |
| pathnames | 215 | 140 | 27 | 44 | 0 | 4 | 65.1% | 8 |
| printer | 2,437 | 1,639 | 513 | 264 | 4 | 17 | 67.3% | 19 |
| rctest | 0 | 0 | 0 | 0 | 0 | 0 | 0.0% | 9 |
| reader | 572 | 217 | 203 | 149 | 0 | 3 | 37.9% | 20 |
| sequences | 3,287 | 3,040 | 150 | 66 | 31 | 0 | 92.5% | 8 |
| streams | 799 | 655 | 64 | 77 | 2 | 1 | 82.0% | 8 |
| strings | 509 | 420 | 71 | 9 | 8 | 1 | 82.5% | 9 |
| structures | 1,394 | 113 | 176 | 1,105 | 0 | 0 | 8.1% | 9 |
| symbols | 1,142 | 1,089 | 24 | 20 | 7 | 2 | 95.4% | 11 |
| system-construction | 77 | 20 | 2 | 39 | 9 | 7 | 26.0% | 8 |
| types-and-classes | 626 | 409 | 115 | 102 | 0 | 0 | 65.3% | 9 |
| **total** | **21,569** | **16,210** | **1,959** | **3,167** | **194** | **39** | **75.2%** | **320** |

## Gap against the interpreter

Passing tests the interpreter has and this backend does not, per chapter, against `results/interpreter.md`.

| chapter | interpreter pass | wasm pass | gap | interpreter rate | wasm rate |
|---|---:|---:|---:|---:|---:|
| structures | 1,022 | 113 | 909 | 79.4% | 8.1% |
| conditions | 600 | 218 | 382 | 89.2% | 32.4% |
| reader | 555 | 217 | 338 | 83.1% | 37.9% |
| cons | 1,749 | 1,570 | 179 | 92.9% | 91.2% |
| objects | 599 | 444 | 155 | 70.8% | 52.4% |
| packages | 444 | 297 | 147 | 88.8% | 60.4% |
| sequences | 3,128 | 3,040 | 88 | 95.2% | 92.5% |
| arrays | 1,328 | 1,251 | 77 | 97.9% | 97.0% |
| streams | 701 | 655 | 46 | 87.5% | 82.0% |
| data-and-control-flow | 1,277 | 1,233 | 44 | 89.4% | 86.3% |
| misc | 734 | 692 | 42 | 99.2% | 93.5% |
| environment | 142 | 103 | 39 | 67.6% | 49.0% |
| printer | 1,678 | 1,639 | 39 | 68.9% | 67.3% |
| eval-and-compile | 259 | 235 | 24 | 84.6% | 73.9% |
| strings | 437 | 420 | 17 | 85.9% | 82.5% |
| iteration | 777 | 768 | 9 | 92.2% | 91.1% |
| numbers | 1,255 | 1,246 | 9 | 86.9% | 86.3% |
| system-construction | 28 | 20 | 8 | 36.4% | 26.0% |
| pathnames | 144 | 140 | 4 | 67.0% | 65.1% |
| characters | 233 | 231 | 2 | 90.0% | 89.2% |
| symbols | 1,091 | 1,089 | 2 | 95.3% | 95.4% |
| hash-tables | 144 | 143 | 1 | 91.7% | 91.1% |
| files | 37 | 37 | 0 | 42.5% | 42.5% |
| rctest | 0 | 0 | 0 | 0.0% | 0.0% |
| types-and-classes | 406 | 409 | -3 | 64.9% | 65.3% |
| **total** | **18,768** | **16,210** | **2,558** | **86.2%** | **75.2%** |

## Most frequent failure reasons

| count | reason |
|---:|---|
| 276 | `The variable *MINI-UNIVERSE* is unbound` |
| 221 | `The value X is not of type X` |
| 220 | `X: there is no class named X` |
| 193 | `The variable *UNIVERSE* is unbound` |
| 183 | `The function DEFGENERIC is undefined` |
| 70 | `The function CLASS-PRECEDENCE-LIST-FOO is undefined` |
| 57 | `refused: Cannot find variable for closure: X` |
| 56 | `The function SET-UP-PACKAGES is undefined` |
| 51 | `The function DEFCLASS is undefined` |
| 50 | `The variable *METHODS* is unbound` |
| 50 | `refused: X cannot redefine the standard operator X` |
| 38 | `ended the run: wasm trap: cast failure` |
| 32 | `The function PPRINT-TABULAR is undefined` |
| 31 | `The function FORMATTER is undefined` |
| 30 | `The function DEFMETHOD is undefined` |
| 27 | `Invalid digits after #x/#o/#b` |
| 26 | `(X X): The value X is not of type X` |
| 26 | `refused: X: unknown specializer X (a class must be defined by defclass before the method)` |
| 25 | `The function PPRINT-LINEAR is undefined` |
| 25 | `The variable *CLASSES* is unbound` |
| 25 | `Unhandled condition: There is no method on #<function X with qualifiers X and specializers (#X :X X :X X :X X ` |
| 23 | `The assertion (X V 'X) failed.` |
| 21 | `refused: No such package: X` |
| 20 | `The function WITH-CONDITION-RESTARTS is undefined` |
| 19 | `Tail is X, length should be 1` |
| 19 | `refused: Cannot compile symbol: X` |
| 19 | `refused: X is only supported as a literal top-level form on the compile path` |
| 17 | `Invalid array rank` |
| 17 | `X: no package named X` |
| 17 | `compile-file-pathname is not supported (no file compiler: nothing names its output)` |
| 16 | `#X#- feature conditionals are not supported by the compiled runtime reader` |
| 16 | `The function PPRINT-FILL is undefined` |
| 15 | `The function SIGNALS-ERROR is undefined` |
| 13 | `#S: not a defined structure type` |
| 13 | `The assertion (X V) failed.` |
| 13 | `The function DEFTYPE is undefined` |
| 13 | `format: not enough arguments for directive ~a` |
| 13 | `refused: Cannot compile symbol: Xm0` |
| 13 | `refused: setf does not support place: X` |
| 12 | `Function expects 1 argument, got 3` |

