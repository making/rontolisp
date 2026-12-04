# ANSI test suite -- interpreter

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**19,034 / 21,889 tests pass (87.0%)** -- 1,450 fail, 1,405 signal an error.

0 top-level forms could not be read, 219 could not be evaluated, 5 did not terminate; every test those forms would have defined is missing from the counts above.

| chapter | tests | pass | fail | error | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|
| arrays | 1,356 | 1,333 | 3 | 20 | 98.3% | 8 |
| characters | 259 | 233 | 4 | 22 | 90.0% | 8 |
| conditions | 673 | 600 | 29 | 44 | 89.2% | 8 |
| cons | 1,882 | 1,760 | 73 | 49 | 93.5% | 8 |
| data-and-control-flow | 1,428 | 1,298 | 51 | 79 | 90.9% | 8 |
| environment | 210 | 142 | 11 | 57 | 67.6% | 8 |
| eval-and-compile | 306 | 259 | 25 | 22 | 84.6% | 8 |
| files | 87 | 37 | 10 | 40 | 42.5% | 8 |
| hash-tables | 157 | 145 | 6 | 6 | 92.4% | 10 |
| iteration | 843 | 777 | 44 | 22 | 92.2% | 8 |
| misc | 740 | 734 | 6 | 0 | 99.2% | 8 |
| numbers | 1,444 | 1,255 | 100 | 89 | 86.9% | 11 |
| objects | 846 | 609 | 122 | 115 | 72.0% | 19 |
| packages | 500 | 444 | 32 | 24 | 88.8% | 8 |
| pathnames | 215 | 144 | 27 | 44 | 67.0% | 8 |
| printer | 2,436 | 1,682 | 515 | 239 | 69.0% | 12 |
| rctest | 0 | 0 | 0 | 0 | 0.0% | 8 |
| reader | 669 | 574 | 56 | 39 | 85.8% | 10 |
| sequences | 3,287 | 3,179 | 36 | 72 | 96.7% | 8 |
| streams | 801 | 703 | 41 | 57 | 87.8% | 8 |
| strings | 509 | 458 | 47 | 4 | 90.0% | 9 |
| structures | 1,394 | 1,140 | 57 | 197 | 81.8% | 8 |
| symbols | 1,145 | 1,095 | 22 | 28 | 95.6% | 8 |
| system-construction | 77 | 28 | 1 | 48 | 36.4% | 8 |
| types-and-classes | 625 | 405 | 132 | 88 | 64.8% | 9 |
| **total** | **21,889** | **19,034** | **1,450** | **1,405** | **87.0%** | **224** |

## Most frequent failure reasons

| count | reason |
|---:|---|
| 277 | `The variable *MINI-UNIVERSE* is unbound` |
| 241 | `The variable *UNIVERSE* is unbound` |
| 50 | `LispEvalException: X cannot redefine the standard operator X` |
| 50 | `The variable *METHODS* is unbound` |
| 32 | `The function CLASS-PRECEDENCE-LIST-FOO is undefined` |
| 28 | `The function PPRINT-TABULAR is undefined` |
| 25 | `LispEvalException: There is no method on #<function X with qualifiers X and specializers (#X :X X :X X :X X :X` |
| 25 | `LispEvalException: X: unknown specializer X (a class must be defined by defclass before the method)` |
| 25 | `The variable *CLASSES* is unbound` |
| 22 | `No applicable method: X on X` |
| 21 | `The assertion (X V 'X) failed.` |
| 21 | `The function WITH-CONDITION-RESTARTS is undefined` |
| 20 | `compile-file is not supported (no file compiler: a program is compiled whole)` |
| 19 | `Tail is X, length should be 1` |
| 19 | `The function PPRINT-FILL is undefined` |
| 18 | `The function PPRINT-LINEAR is undefined` |
| 17 | `compile-file-pathname is not supported (no file compiler: nothing names its output)` |
| 14 | `The function DISASSEMBLE is undefined` |
| 14 | `The function UNTRACE is undefined` |
| 13 | `X: there is no class named X` |
| 12 | `Function expects 1 argument, got 3` |
| 12 | `Tail is (X), length should be 0` |
| 12 | `UnsupportedOperationException: setf does not support place: X` |
| 12 | `X: no package named X` |
| 12 | `format: not enough arguments for directive ~a` |
| 11 | `X: unsupported option :X` |
| 11 | `make-sequence: unsupported result type #X :X X :X X :X X :X X :X X` |
| 10 | `The function COMPILE-AND-LOAD is undefined` |
| 10 | `X: no clause matches 1` |
| 9 | `The function FILE-AUTHOR is undefined` |
| 9 | `The function MAKE-SBT-16 is undefined` |
| 8 | `<: The value X is not of type X` |
| 8 | `Can't get random element of type X` |
| 8 | `The function CL-TEST::PPRINT-LINEAR is undefined` |
| 8 | `The function MAKE-STRUCT-TEST-31 is undefined` |
| 8 | `The function MAKE-STRUCT-TEST-65 is undefined` |
| 8 | `The function MAKE-STRUCT-TEST-66 is undefined` |
| 8 | `X: The value #<function X is not of type X` |
| 8 | `format: not enough arguments for directive ~v` |
| 7 | `The function CL-TEST::PPRINT-TABULAR is undefined` |

