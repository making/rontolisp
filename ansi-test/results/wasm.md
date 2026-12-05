# ANSI test suite -- wasm-GC

Each chapter compiled as one program (`-o chapter.wasm`) and run under `wasmtime run --dir .`; `ansi-test/README.md` says how.

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**18,814 / 21,602 tests pass (87.1%)** -- 1,196 fail, 1,492 signal an error, 77 were refused by the compiler, 23 ended the run.

0 top-level forms could not be read, 248 could not be compiled or ended the run, 5 did not terminate; every test those forms would have defined is missing from the counts above.

| chapter | tests | pass | fail | error | refused | ended the run | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| arrays | 1,290 | 1,265 | 2 | 21 | 0 | 2 | 98.1% | 9 |
| characters | 259 | 232 | 4 | 23 | 0 | 0 | 89.6% | 8 |
| conditions | 673 | 602 | 26 | 39 | 6 | 0 | 89.5% | 8 |
| cons | 1,722 | 1,626 | 48 | 48 | 0 | 0 | 94.4% | 13 |
| data-and-control-flow | 1,428 | 1,290 | 41 | 79 | 18 | 0 | 90.3% | 8 |
| environment | 210 | 108 | 14 | 85 | 3 | 0 | 51.4% | 8 |
| eval-and-compile | 318 | 238 | 19 | 58 | 3 | 0 | 74.8% | 8 |
| files | 87 | 37 | 10 | 40 | 0 | 0 | 42.5% | 8 |
| hash-tables | 157 | 145 | 6 | 6 | 0 | 0 | 92.4% | 10 |
| iteration | 843 | 768 | 41 | 20 | 14 | 0 | 91.1% | 8 |
| misc | 740 | 728 | 6 | 6 | 0 | 0 | 98.4% | 8 |
| numbers | 1,444 | 1,248 | 105 | 88 | 3 | 0 | 86.4% | 11 |
| objects | 862 | 556 | 88 | 215 | 3 | 0 | 64.5% | 38 |
| packages | 499 | 443 | 36 | 20 | 0 | 0 | 88.8% | 9 |
| pathnames | 215 | 140 | 27 | 44 | 0 | 4 | 65.1% | 8 |
| printer | 2,438 | 1,917 | 353 | 162 | 0 | 6 | 78.6% | 11 |
| rctest | 0 | 0 | 0 | 0 | 0 | 0 | 0.0% | 8 |
| reader | 579 | 490 | 47 | 42 | 0 | 0 | 84.6% | 12 |
| sequences | 3,287 | 3,180 | 38 | 62 | 7 | 0 | 96.7% | 8 |
| streams | 801 | 686 | 40 | 72 | 2 | 1 | 85.6% | 8 |
| strings | 509 | 455 | 48 | 4 | 2 | 0 | 89.4% | 9 |
| structures | 1,394 | 1,138 | 55 | 201 | 0 | 0 | 81.6% | 9 |
| symbols | 1,144 | 1,093 | 21 | 20 | 7 | 3 | 95.5% | 9 |
| system-construction | 77 | 20 | 2 | 39 | 9 | 7 | 26.0% | 8 |
| types-and-classes | 626 | 409 | 119 | 98 | 0 | 0 | 65.3% | 9 |
| **total** | **21,602** | **18,814** | **1,196** | **1,492** | **77** | **23** | **87.1%** | **253** |

## Gap against the interpreter

Passing tests the interpreter has and this backend does not, per chapter, against `results/interpreter.md`.

| chapter | interpreter pass | wasm pass | gap | interpreter rate | wasm rate |
|---|---:|---:|---:|---:|---:|
| cons | 1,760 | 1,626 | 134 | 93.5% | 94.4% |
| reader | 574 | 490 | 84 | 85.8% | 84.6% |
| arrays | 1,333 | 1,265 | 68 | 98.3% | 98.1% |
| objects | 609 | 556 | 53 | 72.0% | 64.5% |
| environment | 142 | 108 | 34 | 67.6% | 51.4% |
| eval-and-compile | 259 | 238 | 21 | 84.6% | 74.8% |
| streams | 703 | 686 | 17 | 87.8% | 85.6% |
| iteration | 777 | 768 | 9 | 92.2% | 91.1% |
| data-and-control-flow | 1,298 | 1,290 | 8 | 90.9% | 90.3% |
| system-construction | 28 | 20 | 8 | 36.4% | 26.0% |
| numbers | 1,255 | 1,248 | 7 | 86.9% | 86.4% |
| misc | 734 | 728 | 6 | 99.2% | 98.4% |
| pathnames | 144 | 140 | 4 | 67.0% | 65.1% |
| strings | 458 | 455 | 3 | 90.0% | 89.4% |
| structures | 1,140 | 1,138 | 2 | 81.8% | 81.6% |
| symbols | 1,095 | 1,093 | 2 | 95.6% | 95.5% |
| characters | 233 | 232 | 1 | 90.0% | 89.6% |
| packages | 444 | 443 | 1 | 88.8% | 88.8% |
| files | 37 | 37 | 0 | 42.5% | 42.5% |
| hash-tables | 145 | 145 | 0 | 92.4% | 92.4% |
| rctest | 0 | 0 | 0 | 0.0% | 0.0% |
| sequences | 3,179 | 3,180 | -1 | 96.7% | 96.7% |
| conditions | 600 | 602 | -2 | 89.2% | 89.5% |
| types-and-classes | 405 | 409 | -4 | 64.8% | 65.3% |
| printer | 1,682 | 1,917 | -235 | 69.0% | 78.6% |
| **total** | **19,034** | **18,814** | **220** | **87.0%** | **87.1%** |

## Most frequent failure reasons

| count | reason |
|---:|---|
| 276 | `The variable *MINI-UNIVERSE* is unbound` |
| 239 | `The variable *UNIVERSE* is unbound` |
| 71 | `The function CLASS-PRECEDENCE-LIST-FOO is undefined` |
| 51 | `The function DEFGENERIC is undefined` |
| 50 | `The variable *METHODS* is unbound` |
| 50 | `refused: X cannot redefine the standard operator X` |
| 26 | `refused: X: unknown specializer X (a class must be defined by defclass before the method)` |
| 25 | `The variable *CLASSES* is unbound` |
| 25 | `Unhandled condition: There is no method on #<function X with qualifiers X and specializers (#X :X X :X X :X X ` |
| 21 | `The assertion (X V 'X) failed.` |
| 21 | `The function WITH-CONDITION-RESTARTS is undefined` |
| 21 | `compile-file is not supported (no file compiler: a program is compiled whole)` |
| 19 | `Tail is X, length should be 1` |
| 17 | `The function DEFMETHOD is undefined` |
| 17 | `compile-file-pathname is not supported (no file compiler: nothing names its output)` |
| 15 | `The function SIGNALS-ERROR is undefined` |
| 15 | `ended the run: wasm trap: cast failure` |
| 14 | `The function CLASS-NAME is undefined` |
| 14 | `The function DEFCLASS is undefined` |
| 14 | `The function DISASSEMBLE is undefined` |
| 14 | `X: no package named X` |
| 14 | `X: there is no class named X` |
| 13 | `No applicable method: X on X` |
| 13 | `The function DEFTYPE is undefined` |
| 13 | `format: not enough arguments for directive ~a` |
| 13 | `refused: setf does not support place: X` |
| 12 | `Function expects 1 argument, got 3` |
| 12 | `Tail is (X), length should be 0` |
| 12 | `The function %OBJ-NEW is undefined` |
| 12 | `X: cannot open file compile-file-test-file.lsp` |
| 12 | `refused: X :method-combination supports the X short forms only (progn/and/orXlist/nconc/append/max/min), got X` |
| 11 | `The function DEFINE-COMPILER-MACRO is undefined` |
| 11 | `The function DEFMACRO is undefined` |
| 11 | `The function UNTRACE is undefined` |
| 11 | `make-sequence: unsupported result type #X :X X :X X :X X :X X :X X` |
| 10 | `The function COMPILE-AND-LOAD is undefined` |
| 10 | `X: no clause matches 1` |
| 9 | `The function FILE-AUTHOR is undefined` |
| 9 | `refused: X is only supported as a literal top-level form on the compile path` |
| 8 | `<: The value X is not of type X` |

