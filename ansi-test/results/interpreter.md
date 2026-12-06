# ANSI test suite -- interpreter

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**19,312 / 21,890 tests pass (88.2%)** -- 1,282 fail, 1,296 signal an error.

0 top-level forms could not be read, 19 could not be evaluated, 5 did not terminate; every test those forms would have defined is missing from the counts above.

A further 8 forms of the auxiliary files every chapter loads were lost; each chapter meets the same ones, so they are counted once, in their own row and table.

| chapter | tests | pass | fail | error | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|
| arrays | 1,356 | 1,333 | 3 | 20 | 98.3% | 0 |
| characters | 259 | 233 | 4 | 22 | 90.0% | 0 |
| conditions | 673 | 602 | 29 | 42 | 89.5% | 0 |
| cons | 1,882 | 1,767 | 66 | 49 | 93.9% | 0 |
| data-and-control-flow | 1,428 | 1,316 | 48 | 64 | 92.2% | 0 |
| environment | 210 | 142 | 11 | 57 | 67.6% | 0 |
| eval-and-compile | 306 | 259 | 25 | 22 | 84.6% | 0 |
| files | 87 | 37 | 10 | 40 | 42.5% | 0 |
| hash-tables | 157 | 145 | 6 | 6 | 92.4% | 2 |
| iteration | 843 | 777 | 44 | 22 | 92.2% | 0 |
| misc | 740 | 734 | 6 | 0 | 99.2% | 0 |
| numbers | 1,444 | 1,259 | 99 | 86 | 87.2% | 3 |
| objects | 846 | 610 | 122 | 114 | 72.1% | 11 |
| packages | 499 | 443 | 32 | 24 | 88.8% | 1 |
| pathnames | 215 | 144 | 27 | 44 | 67.0% | 0 |
| printer | 2,437 | 1,914 | 357 | 166 | 78.5% | 4 |
| rctest | 0 | 0 | 0 | 0 | 0.0% | 0 |
| reader | 670 | 574 | 57 | 39 | 85.7% | 1 |
| sequences | 3,287 | 3,187 | 36 | 64 | 97.0% | 0 |
| streams | 801 | 703 | 41 | 57 | 87.8% | 0 |
| strings | 509 | 458 | 47 | 4 | 90.0% | 1 |
| structures | 1,394 | 1,140 | 57 | 197 | 81.8% | 0 |
| symbols | 1,145 | 1,099 | 23 | 23 | 96.0% | 0 |
| system-construction | 77 | 31 | 0 | 46 | 40.3% | 0 |
| types-and-classes | 625 | 405 | 132 | 88 | 64.8% | 1 |
| shared auxiliary files | | | | | | 8 |
| **total** | **21,890** | **19,312** | **1,282** | **1,296** | **88.2%** | **32** |

## Most frequent failure reasons

One row per test.

| tests | reason |
|---:|---|
| 277 | `The variable *MINI-UNIVERSE* is unbound` |
| 214 | `The variable *UNIVERSE* is unbound` |
| 32 | `The function CLASS-PRECEDENCE-LIST-FOO is undefined` |
| 21 | `No applicable method: X on X` |
| 21 | `The assertion (X V 'X) failed.` |
| 21 | `The function WITH-CONDITION-RESTARTS is undefined` |
| 20 | `compile-file is not supported (no file compiler: a program is compiled whole)` |
| 19 | `Tail is X, length should be 1` |
| 17 | `compile-file-pathname is not supported (no file compiler: nothing names its output)` |
| 14 | `The function DISASSEMBLE is undefined` |
| 14 | `The function UNTRACE is undefined` |
| 13 | `X: there is no class named X` |
| 12 | `Function expects 1 argument, got 3` |
| 12 | `Tail is (X), length should be 0` |
| 12 | `X: no package named X` |
| 12 | `format: not enough arguments for directive ~a` |
| 11 | `X: unsupported option :X` |
| 11 | `make-sequence: unsupported result type #X :X X :X X :X X :X X :X X` |
| 10 | `X: no clause matches 1` |
| 9 | `The function FILE-AUTHOR is undefined` |
| 9 | `The function MAKE-SBT-16 is undefined` |
| 8 | `<: The value X is not of type X` |
| 8 | `Can't get random element of type X` |
| 8 | `The function MAKE-STRUCT-TEST-31 is undefined` |
| 8 | `The function MAKE-STRUCT-TEST-65 is undefined` |
| 8 | `The function MAKE-STRUCT-TEST-66 is undefined` |
| 8 | `X: The value #<function X is not of type X` |
| 8 | `format: not enough arguments for directive ~v` |
| 7 | `The function CL-TEST::SBT-09-A is undefined` |
| 7 | `X expects a pathname designator` |
| 7 | `X: The value #<lambda> is not of type X` |
| 7 | `end of file` |
| 6 | `Function expects at least 3 arguments, got 1` |
| 6 | `The assertion (X S X) failed.` |
| 6 | `There is no method on #<function X with qualifiers X and specializers (#X :X T :X X :X X :X X :X X).` |
| 6 | `X: cannot open file file-length.txt` |
| 5 | `The assertion (X V) failed.` |
| 5 | `The function CL-TEST::SBT-14-A is undefined` |
| 5 | `The function NEXT-METHOD-P is undefined` |
| 5 | `The function REGRESSION-TEST::MY-AREF is undefined` |

## Top-level forms lost

One row per top-level form of a chapter's own files; a lost form costs every test it would have defined.

| forms | reason |
|---:|---|
| 10 | `The function COMPILE-AND-LOAD is undefined` |
| 4 | `The function COMPILE-AND-LOAD* is undefined` |
| 2 | `The variable *UNIVERSE* is unbound` |
| 1 | `LispEvalException: X :metaclass expects a class name: (X X (X) X (:X 'X))` |
| 1 | `The variable LOOKUP-TABLE is unbound` |
| 1 | `UnsupportedOperationException: X :method-combination supports the X short forms only (progn/and/orXlist/nconc/` |

## Shared auxiliary forms lost

Forms of the auxiliary files every chapter loads, counted once.

| forms | reason |
|---:|---|
| 2 | `LispEvalException: X cannot redefine the standard operator X` |
| 2 | `The variable *METHODS* is unbound` |
| 1 | `LispEvalException: There is no method on #<function X with qualifiers X and specializers (#X :X X :X X :X X :X` |
| 1 | `LispEvalException: X: unknown specializer X (a class must be defined by defclass before the method)` |
| 1 | `The variable *CLASSES* is unbound` |
| 1 | `The variable *UNIVERSE* is unbound` |

