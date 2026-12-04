# ANSI test suite -- JVM

Each chapter compiled as one program (`-o chapter.jar`) and run with `java -jar chapter.jar`; `ansi-test/README.md` says how.

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**18,588 / 21,599 tests pass (86.1%)** -- 1,329 fail, 1,605 signal an error, 76 were refused by the compiler, 1 ended the run.

0 top-level forms could not be read, 248 could not be compiled or ended the run, 7 did not terminate; every test those forms would have defined is missing from the counts above.

| chapter | tests | pass | fail | error | refused | ended the run | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| arrays | 1,290 | 1,265 | 2 | 23 | 0 | 0 | 98.1% | 9 |
| characters | 259 | 232 | 4 | 23 | 0 | 0 | 89.6% | 8 |
| conditions | 673 | 602 | 26 | 39 | 6 | 0 | 89.5% | 8 |
| cons | 1,722 | 1,626 | 48 | 48 | 0 | 0 | 94.4% | 13 |
| data-and-control-flow | 1,428 | 1,294 | 38 | 78 | 17 | 1 | 90.6% | 8 |
| environment | 210 | 111 | 12 | 84 | 3 | 0 | 52.9% | 8 |
| eval-and-compile | 318 | 239 | 18 | 58 | 3 | 0 | 75.2% | 8 |
| files | 87 | 37 | 10 | 40 | 0 | 0 | 42.5% | 8 |
| hash-tables | 157 | 145 | 6 | 6 | 0 | 0 | 92.4% | 10 |
| iteration | 843 | 768 | 41 | 20 | 14 | 0 | 91.1% | 8 |
| misc | 740 | 728 | 6 | 6 | 0 | 0 | 98.4% | 8 |
| numbers | 1,444 | 1,251 | 100 | 90 | 3 | 0 | 86.6% | 11 |
| objects | 862 | 553 | 68 | 238 | 3 | 0 | 64.2% | 38 |
| packages | 500 | 441 | 37 | 22 | 0 | 0 | 88.2% | 8 |
| pathnames | 215 | 144 | 27 | 44 | 0 | 0 | 67.0% | 8 |
| printer | 2,436 | 1,687 | 509 | 240 | 0 | 0 | 69.3% | 12 |
| rctest | 0 | 0 | 0 | 0 | 0 | 0 | 0.0% | 8 |
| reader | 579 | 490 | 47 | 42 | 0 | 0 | 84.6% | 12 |
| sequences | 3,287 | 3,180 | 38 | 62 | 7 | 0 | 96.7% | 8 |
| streams | 801 | 682 | 45 | 72 | 2 | 0 | 85.1% | 8 |
| strings | 509 | 455 | 48 | 4 | 2 | 0 | 89.4% | 9 |
| structures | 1,394 | 1,138 | 55 | 201 | 0 | 0 | 81.6% | 9 |
| symbols | 1,142 | 1,090 | 24 | 21 | 7 | 0 | 95.4% | 11 |
| system-construction | 77 | 20 | 2 | 46 | 9 | 0 | 26.0% | 8 |
| types-and-classes | 626 | 410 | 118 | 98 | 0 | 0 | 65.5% | 9 |
| **total** | **21,599** | **18,588** | **1,329** | **1,605** | **76** | **1** | **86.1%** | **255** |

## Gap against the interpreter

Passing tests the interpreter has and this backend does not, per chapter, against `results/interpreter.md`.

| chapter | interpreter pass | jvm pass | gap | interpreter rate | jvm rate |
|---|---:|---:|---:|---:|---:|
| cons | 1,760 | 1,626 | 134 | 93.5% | 94.4% |
| reader | 555 | 490 | 65 | 83.1% | 84.6% |
| arrays | 1,328 | 1,265 | 63 | 97.9% | 98.1% |
| objects | 599 | 553 | 46 | 70.8% | 64.2% |
| environment | 142 | 111 | 31 | 67.6% | 52.9% |
| eval-and-compile | 259 | 239 | 20 | 84.6% | 75.2% |
| streams | 702 | 682 | 20 | 87.6% | 85.1% |
| iteration | 777 | 768 | 9 | 92.2% | 91.1% |
| system-construction | 28 | 20 | 8 | 36.4% | 26.0% |
| misc | 734 | 728 | 6 | 99.2% | 98.4% |
| symbols | 1,095 | 1,090 | 5 | 95.6% | 95.4% |
| numbers | 1,255 | 1,251 | 4 | 86.9% | 86.6% |
| sequences | 3,184 | 3,180 | 4 | 96.9% | 96.7% |
| packages | 444 | 441 | 3 | 88.8% | 88.2% |
| strings | 458 | 455 | 3 | 90.0% | 89.4% |
| characters | 233 | 232 | 1 | 90.0% | 89.6% |
| files | 37 | 37 | 0 | 42.5% | 42.5% |
| pathnames | 144 | 144 | 0 | 67.0% | 67.0% |
| rctest | 0 | 0 | 0 | 0.0% | 0.0% |
| hash-tables | 144 | 145 | -1 | 91.7% | 92.4% |
| conditions | 600 | 602 | -2 | 89.2% | 89.5% |
| types-and-classes | 405 | 410 | -5 | 64.8% | 65.5% |
| printer | 1,677 | 1,687 | -10 | 68.8% | 69.3% |
| data-and-control-flow | 1,277 | 1,294 | -17 | 89.4% | 90.6% |
| structures | 1,022 | 1,138 | -116 | 79.4% | 81.6% |
| **total** | **18,859** | **18,588** | **271** | **86.6%** | **86.1%** |

## Most frequent failure reasons

| count | reason |
|---:|---|
| 276 | `The variable *MINI-UNIVERSE* is unbound` |
| 239 | `The variable *UNIVERSE* is unbound` |
| 71 | `The function CLASS-PRECEDENCE-LIST-FOO is undefined` |
| 51 | `The function DEFGENERIC is undefined` |
| 50 | `The variable *METHODS* is unbound` |
| 50 | `refused: X cannot redefine the standard operator X` |
| 48 | `The function DEFCLASS is undefined` |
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
| 9 | `The function MAKE-SBT-16 is undefined` |

