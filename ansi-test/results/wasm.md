# ANSI test suite -- wasm-GC

Each chapter compiled as one program (`-o chapter.wasm`) and run under `wasmtime run --dir .`; `ansi-test/README.md` says how.

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**18,576 / 21,601 tests pass (86.0%)** -- 1,356 fail, 1,573 signal an error, 77 were refused by the compiler, 19 ended the run.

0 top-level forms could not be read, 248 could not be compiled or ended the run, 5 did not terminate; every test those forms would have defined is missing from the counts above.

| chapter | tests | pass | fail | error | refused | ended the run | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| arrays | 1,290 | 1,265 | 2 | 21 | 0 | 2 | 98.1% | 9 |
| characters | 259 | 232 | 4 | 23 | 0 | 0 | 89.6% | 8 |
| conditions | 673 | 602 | 26 | 39 | 6 | 0 | 89.5% | 8 |
| cons | 1,722 | 1,626 | 48 | 48 | 0 | 0 | 94.4% | 13 |
| data-and-control-flow | 1,428 | 1,289 | 41 | 79 | 18 | 1 | 90.3% | 8 |
| environment | 210 | 108 | 14 | 85 | 3 | 0 | 51.4% | 8 |
| eval-and-compile | 318 | 238 | 19 | 58 | 3 | 0 | 74.8% | 8 |
| files | 87 | 37 | 10 | 40 | 0 | 0 | 42.5% | 8 |
| hash-tables | 157 | 145 | 6 | 6 | 0 | 0 | 92.4% | 10 |
| iteration | 843 | 768 | 41 | 20 | 14 | 0 | 91.1% | 8 |
| misc | 740 | 728 | 6 | 6 | 0 | 0 | 98.4% | 8 |
| numbers | 1,444 | 1,248 | 105 | 88 | 3 | 0 | 86.4% | 11 |
| objects | 862 | 556 | 88 | 215 | 3 | 0 | 64.5% | 38 |
| packages | 499 | 440 | 37 | 22 | 0 | 0 | 88.2% | 9 |
| pathnames | 215 | 140 | 27 | 44 | 0 | 4 | 65.1% | 8 |
| printer | 2,437 | 1,687 | 509 | 240 | 0 | 1 | 69.2% | 11 |
| rctest | 0 | 0 | 0 | 0 | 0 | 0 | 0.0% | 8 |
| reader | 579 | 490 | 47 | 42 | 0 | 0 | 84.6% | 12 |
| sequences | 3,287 | 3,180 | 38 | 62 | 7 | 0 | 96.7% | 8 |
| streams | 801 | 682 | 43 | 73 | 2 | 1 | 85.1% | 8 |
| strings | 509 | 455 | 48 | 4 | 2 | 0 | 89.4% | 9 |
| structures | 1,394 | 1,138 | 55 | 201 | 0 | 0 | 81.6% | 9 |
| symbols | 1,144 | 1,093 | 21 | 20 | 7 | 3 | 95.5% | 9 |
| system-construction | 77 | 20 | 2 | 39 | 9 | 7 | 26.0% | 8 |
| types-and-classes | 626 | 409 | 119 | 98 | 0 | 0 | 65.3% | 9 |
| **total** | **21,601** | **18,576** | **1,356** | **1,573** | **77** | **19** | **86.0%** | **253** |

## Gap against the interpreter

Passing tests the interpreter has and this backend does not, per chapter, against `results/interpreter.md`.

| chapter | interpreter pass | wasm pass | gap | interpreter rate | wasm rate |
|---|---:|---:|---:|---:|---:|
| cons | 1,760 | 1,626 | 134 | 93.5% | 94.4% |
| reader | 555 | 490 | 65 | 83.1% | 84.6% |
| arrays | 1,328 | 1,265 | 63 | 97.9% | 98.1% |
| objects | 599 | 556 | 43 | 70.8% | 64.5% |
| environment | 142 | 108 | 34 | 67.6% | 51.4% |
| eval-and-compile | 259 | 238 | 21 | 84.6% | 74.8% |
| streams | 702 | 682 | 20 | 87.6% | 85.1% |
| iteration | 777 | 768 | 9 | 92.2% | 91.1% |
| system-construction | 28 | 20 | 8 | 36.4% | 26.0% |
| numbers | 1,255 | 1,248 | 7 | 86.9% | 86.4% |
| misc | 734 | 728 | 6 | 99.2% | 98.4% |
| packages | 444 | 440 | 4 | 88.8% | 88.2% |
| pathnames | 144 | 140 | 4 | 67.0% | 65.1% |
| sequences | 3,184 | 3,180 | 4 | 96.9% | 96.7% |
| strings | 458 | 455 | 3 | 90.0% | 89.4% |
| symbols | 1,095 | 1,093 | 2 | 95.6% | 95.5% |
| characters | 233 | 232 | 1 | 90.0% | 89.6% |
| files | 37 | 37 | 0 | 42.5% | 42.5% |
| rctest | 0 | 0 | 0 | 0.0% | 0.0% |
| hash-tables | 144 | 145 | -1 | 91.7% | 92.4% |
| conditions | 600 | 602 | -2 | 89.2% | 89.5% |
| types-and-classes | 405 | 409 | -4 | 64.8% | 65.3% |
| printer | 1,677 | 1,687 | -10 | 68.8% | 69.2% |
| data-and-control-flow | 1,277 | 1,289 | -12 | 89.4% | 90.3% |
| structures | 1,022 | 1,138 | -116 | 79.4% | 81.6% |
| **total** | **18,859** | **18,576** | **283** | **86.6%** | **86.0%** |

## Most frequent failure reasons

| count | reason |
|---:|---|
| 276 | `The variable *MINI-UNIVERSE* is unbound` |
| 239 | `The variable *UNIVERSE* is unbound` |
| 71 | `The function CLASS-PRECEDENCE-LIST-FOO is undefined` |
| 51 | `The function DEFGENERIC is undefined` |
| 50 | `The variable *METHODS* is unbound` |
| 50 | `refused: X cannot redefine the standard operator X` |
| 35 | `The function PPRINT-TABULAR is undefined` |
| 26 | `The function PPRINT-LINEAR is undefined` |
| 26 | `refused: X: unknown specializer X (a class must be defined by defclass before the method)` |
| 25 | `The variable *CLASSES* is unbound` |
| 25 | `Unhandled condition: There is no method on #<function X with qualifiers X and specializers (#X :X X :X X :X X ` |
| 21 | `The assertion (X V 'X) failed.` |
| 21 | `The function WITH-CONDITION-RESTARTS is undefined` |
| 21 | `compile-file is not supported (no file compiler: a program is compiled whole)` |
| 19 | `Tail is X, length should be 1` |
| 19 | `The function PPRINT-FILL is undefined` |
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

