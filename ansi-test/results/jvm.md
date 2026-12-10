# ANSI test suite -- JVM

Each chapter compiled as one program (`-o chapter.jar`) and run with `java -jar chapter.jar`; `ansi-test/README.md` says how.

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**19,272 / 21,921 tests pass (87.9%)** -- 1,242 fail, 1,383 signal an error, 24 were refused by the compiler, 0 ended the run.

0 top-level forms could not be read, 214 could not be compiled or ended the run, 2 did not terminate; every test those forms would have defined is missing from the counts above.

A further 0 forms of the auxiliary files every chapter loads were lost; each chapter meets the same ones, so they are counted once, in their own row and table.

| chapter | tests | pass | fail | error | refused | ended the run | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| arrays | 1,356 | 1,334 | 2 | 20 | 0 | 0 | 98.4% | 7 |
| characters | 259 | 233 | 4 | 22 | 0 | 0 | 90.0% | 7 |
| conditions | 673 | 607 | 25 | 39 | 2 | 0 | 90.2% | 7 |
| cons | 1,882 | 1,794 | 41 | 47 | 0 | 0 | 95.3% | 7 |
| data-and-control-flow | 1,428 | 1,312 | 39 | 75 | 2 | 0 | 91.9% | 7 |
| environment | 210 | 111 | 12 | 84 | 3 | 0 | 52.9% | 7 |
| eval-and-compile | 318 | 243 | 18 | 55 | 2 | 0 | 76.4% | 7 |
| files | 87 | 37 | 10 | 40 | 0 | 0 | 42.5% | 7 |
| hash-tables | 157 | 145 | 6 | 6 | 0 | 0 | 92.4% | 9 |
| iteration | 843 | 768 | 41 | 20 | 14 | 0 | 91.1% | 7 |
| misc | 740 | 728 | 6 | 6 | 0 | 0 | 98.4% | 7 |
| numbers | 1,444 | 1,259 | 99 | 86 | 0 | 0 | 87.2% | 10 |
| objects | 862 | 575 | 90 | 196 | 1 | 0 | 66.7% | 37 |
| packages | 500 | 444 | 36 | 20 | 0 | 0 | 88.8% | 7 |
| pathnames | 215 | 144 | 27 | 44 | 0 | 0 | 67.0% | 7 |
| printer | 2,438 | 1,933 | 337 | 168 | 0 | 0 | 79.3% | 10 |
| rctest | 0 | 0 | 0 | 0 | 0 | 0 | 0.0% | 7 |
| reader | 670 | 511 | 118 | 41 | 0 | 0 | 76.3% | 8 |
| sequences | 3,287 | 3,187 | 38 | 62 | 0 | 0 | 97.0% | 7 |
| streams | 801 | 709 | 41 | 51 | 0 | 0 | 88.5% | 7 |
| strings | 509 | 457 | 48 | 4 | 0 | 0 | 89.8% | 8 |
| structures | 1,394 | 1,138 | 55 | 201 | 0 | 0 | 81.6% | 8 |
| symbols | 1,145 | 1,098 | 24 | 23 | 0 | 0 | 95.9% | 7 |
| system-construction | 77 | 29 | 2 | 46 | 0 | 0 | 37.7% | 7 |
| types-and-classes | 626 | 476 | 123 | 27 | 0 | 0 | 76.0% | 7 |
| shared auxiliary files | | | | | | | | 0 |
| **total** | **21,921** | **19,272** | **1,242** | **1,383** | **24** | **0** | **87.9%** | **216** |

## Gap against the interpreter

Passing tests the interpreter has and this backend does not, per chapter, against `results/interpreter.md`.

| chapter | interpreter pass | jvm pass | gap | interpreter rate | jvm rate |
|---|---:|---:|---:|---:|---:|
| reader | 574 | 511 | 63 | 85.7% | 76.3% |
| objects | 610 | 575 | 35 | 72.1% | 66.7% |
| environment | 142 | 111 | 31 | 67.6% | 52.9% |
| eval-and-compile | 262 | 243 | 19 | 85.6% | 76.4% |
| data-and-control-flow | 1,328 | 1,312 | 16 | 93.0% | 91.9% |
| iteration | 777 | 768 | 9 | 92.2% | 91.1% |
| misc | 734 | 728 | 6 | 99.2% | 98.4% |
| structures | 1,140 | 1,138 | 2 | 81.8% | 81.6% |
| system-construction | 31 | 29 | 2 | 40.3% | 37.7% |
| symbols | 1,099 | 1,098 | 1 | 96.0% | 95.9% |
| characters | 233 | 233 | 0 | 90.0% | 90.0% |
| files | 37 | 37 | 0 | 42.5% | 42.5% |
| hash-tables | 145 | 145 | 0 | 92.4% | 92.4% |
| numbers | 1,259 | 1,259 | 0 | 87.2% | 87.2% |
| packages | 444 | 444 | 0 | 88.8% | 88.8% |
| pathnames | 144 | 144 | 0 | 67.0% | 67.0% |
| rctest | 0 | 0 | 0 | 0.0% | 0.0% |
| sequences | 3,187 | 3,187 | 0 | 97.0% | 97.0% |
| strings | 457 | 457 | 0 | 89.8% | 89.8% |
| arrays | 1,333 | 1,334 | -1 | 98.3% | 98.4% |
| conditions | 603 | 607 | -4 | 89.6% | 90.2% |
| streams | 705 | 709 | -4 | 88.0% | 88.5% |
| printer | 1,927 | 1,933 | -6 | 79.1% | 79.3% |
| cons | 1,767 | 1,794 | -27 | 93.9% | 95.3% |
| types-and-classes | 405 | 476 | -71 | 64.8% | 76.0% |
| **total** | **19,343** | **19,272** | **71** | **88.4%** | **87.9%** |

## Most frequent failure reasons

One row per test.

| tests | reason |
|---:|---|
| 277 | `The variable *MINI-UNIVERSE* is unbound` |
| 212 | `The variable *UNIVERSE* is unbound` |
| 51 | `The function DEFGENERIC is undefined` |
| 28 | `Invalid syntax after #` |
| 21 | `The function WITH-CONDITION-RESTARTS is undefined` |
| 21 | `compile-file is not supported (no file compiler: a program is compiled whole)` |
| 19 | `Tail is X, length should be 1` |
| 17 | `The function DEFMETHOD is undefined` |
| 17 | `compile-file-pathname is not supported (no file compiler: nothing names its output)` |
| 15 | `The function DEFCLASS is undefined` |
| 14 | `The function DISASSEMBLE is undefined` |
| 14 | `X: no package named X` |
| 13 | `No applicable method: X on X` |
| 13 | `The function DEFTYPE is undefined` |
| 13 | `format: not enough arguments for directive ~a` |
| 12 | `Function expects 1 argument, got 3` |
| 12 | `Tail is (X), length should be 0` |
| 12 | `The function %OBJ-NEW is undefined` |
| 12 | `X: cannot open file compile-file-test-file.lsp` |
| 11 | `The function DEFINE-COMPILER-MACRO is undefined` |
| 11 | `The function DEFMACRO is undefined` |
| 11 | `The function UNTRACE is undefined` |
| 11 | `make-sequence: unsupported result type #X :X X :X X :X X :X X :X X` |
| 10 | `X: no clause matches 1` |
| 9 | `The function FILE-AUTHOR is undefined` |
| 9 | `The function MAKE-SBT-16 is undefined` |
| 9 | `X: there is no class named X` |
| 8 | `<: The value X is not of type X` |
| 8 | `Can't get random element of type X` |
| 8 | `The function DEFSTRUCT is undefined` |
| 8 | `The function MAKE-STRUCT-TEST-31 is undefined` |
| 8 | `The function MAKE-STRUCT-TEST-65 is undefined` |
| 8 | `The function MAKE-STRUCT-TEST-66 is undefined` |
| 8 | `X: The value #<function X is not of type X` |
| 8 | `format: not enough arguments for directive ~v` |
| 7 | `The function CL-TEST::SBT-09-A is undefined` |
| 7 | `X: The value #<lambda> is not of type X` |
| 7 | `X: unknown class X` |
| 7 | `end of file` |
| 7 | `the value is not of the expected type` |

## Top-level forms lost

One row per top-level form of a chapter's own files; a lost form costs every test it would have defined.

| forms | reason |
|---:|---|
| 50 | `The variable *METHODS* is unbound` |
| 50 | `refused: X cannot redefine the standard operator X` |
| 27 | `The variable *UNIVERSE* is unbound` |
| 25 | `The variable *CLASSES* is unbound` |
| 25 | `Unhandled condition: There is no method on #<function X with qualifiers X and specializers (#X :X X :X X :X X ` |
| 12 | `refused: X :method-combination supports the X short forms only (progn/and/orXlist/nconc/append/max/min), got X` |
| 10 | `The function COMPILE-AND-LOAD is undefined` |
| 4 | `The function COMPILE-AND-LOAD* is undefined` |
| 4 | `refused: X X: a class defined below the top level refers in an initform to X, which a form around it binds; the compile` |
| 2 | `refused: X :method-combination expects a name and an optional order: (:X X 1 2)` |
| 1 | `refused: The variable LOOKUP-TABLE is unbound` |
| 1 | `refused: X :metaclass expects a class name: (X X (X) X (:X 'X))` |
| 1 | `refused: X :method-combination expects a name and an optional order: (:X X 1 2 3 4)` |
| 1 | `refused: X :method-combination expects a name and an optional order: (:X X 1 :X 3)` |
| 1 | `refused: X X: a structure defined below the top level refers in an initform to X, which a form around it binds; the com` |

## Shared auxiliary forms lost

Forms of the auxiliary files every chapter loads, counted once.

| forms | reason |
|---:|---|

