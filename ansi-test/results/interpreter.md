# ANSI test suite -- interpreter

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**18,859 / 21,781 tests pass (86.6%)** -- 1,505 fail, 1,417 signal an error.

0 top-level forms could not be read, 228 could not be evaluated, 6 did not terminate; every test those forms would have defined is missing from the counts above.

| chapter | tests | pass | fail | error | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|
| arrays | 1,356 | 1,328 | 8 | 20 | 97.9% | 8 |
| characters | 259 | 233 | 4 | 22 | 90.0% | 8 |
| conditions | 673 | 600 | 29 | 44 | 89.2% | 8 |
| cons | 1,882 | 1,760 | 73 | 49 | 93.5% | 8 |
| data-and-control-flow | 1,428 | 1,277 | 60 | 91 | 89.4% | 8 |
| environment | 210 | 142 | 11 | 57 | 67.6% | 8 |
| eval-and-compile | 306 | 259 | 25 | 22 | 84.6% | 8 |
| files | 87 | 37 | 10 | 40 | 42.5% | 8 |
| hash-tables | 157 | 144 | 7 | 6 | 91.7% | 10 |
| iteration | 843 | 777 | 44 | 22 | 92.2% | 8 |
| misc | 740 | 734 | 6 | 0 | 99.2% | 8 |
| numbers | 1,444 | 1,255 | 100 | 89 | 86.9% | 11 |
| objects | 846 | 599 | 128 | 119 | 70.8% | 19 |
| packages | 500 | 444 | 32 | 24 | 88.8% | 8 |
| pathnames | 215 | 144 | 27 | 44 | 67.0% | 8 |
| printer | 2,436 | 1,677 | 520 | 239 | 68.8% | 12 |
| rctest | 0 | 0 | 0 | 0 | 0.0% | 8 |
| reader | 668 | 555 | 71 | 42 | 83.1% | 11 |
| sequences | 3,287 | 3,184 | 36 | 67 | 96.9% | 8 |
| streams | 801 | 702 | 42 | 57 | 87.6% | 8 |
| strings | 509 | 458 | 47 | 4 | 90.0% | 9 |
| structures | 1,287 | 1,022 | 70 | 195 | 79.4% | 17 |
| symbols | 1,145 | 1,095 | 22 | 28 | 95.6% | 8 |
| system-construction | 77 | 28 | 1 | 48 | 36.4% | 8 |
| types-and-classes | 625 | 405 | 132 | 88 | 64.8% | 9 |
| **total** | **21,781** | **18,859** | **1,505** | **1,417** | **86.6%** | **234** |

## Most frequent failure reasons

| count | reason |
|---:|---|
| 277 | `The variable *MINI-UNIVERSE* is unbound` |
| 237 | `The variable *UNIVERSE* is unbound` |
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
| 20 | `The function PPRINT-FILL is undefined` |
| 20 | `compile-file is not supported (no file compiler: a program is compiled whole)` |
| 19 | `Tail is X, length should be 1` |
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
| 10 | `end of file` |
| 9 | `The function FILE-AUTHOR is undefined` |
| 9 | `The function MAKE-SBT-16 is undefined` |
| 8 | `<: The value X is not of type X` |
| 8 | `Can't get random element of type X` |
| 8 | `The function CL-TEST::PPRINT-LINEAR is undefined` |
| 8 | `The function MAKE-STRUCT-TEST-31 is undefined` |
| 8 | `The function MAKE-STRUCT-TEST-63 is undefined` |
| 8 | `The function MAKE-STRUCT-TEST-64 is undefined` |
| 8 | `The function MAKE-STRUCT-TEST-65 is undefined` |
| 8 | `The function MAKE-STRUCT-TEST-66 is undefined` |

