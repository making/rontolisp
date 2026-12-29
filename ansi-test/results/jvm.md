# ANSI test suite -- JVM

Each chapter compiled as one program (`-o chapter.jar`) and run with `java -jar chapter.jar`; `ansi-test/README.md` says how.

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**20,746 / 21,933 tests pass (94.6%)** -- 764 fail, 423 signal an error, 0 were refused by the compiler, 0 ended the run.

0 top-level forms could not be read, 18 could not be compiled or ended the run, 3 did not terminate; every test those forms would have defined is missing from the counts above.

A further 0 forms of the auxiliary files every chapter loads were lost; each chapter meets the same ones, so they are counted once, in their own row and table.

| chapter | tests | pass | fail | error | refused | ended the run | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| arrays | 1,356 | 1,352 | 2 | 2 | 0 | 0 | 99.7% | 0 |
| characters | 259 | 255 | 4 | 0 | 0 | 0 | 98.5% | 0 |
| conditions | 673 | 615 | 21 | 37 | 0 | 0 | 91.4% | 0 |
| cons | 1,882 | 1,876 | 6 | 0 | 0 | 0 | 99.7% | 0 |
| data-and-control-flow | 1,428 | 1,389 | 21 | 18 | 0 | 0 | 97.3% | 0 |
| environment | 210 | 139 | 13 | 58 | 0 | 0 | 66.2% | 0 |
| eval-and-compile | 318 | 298 | 17 | 3 | 0 | 0 | 93.7% | 0 |
| files | 87 | 63 | 10 | 14 | 0 | 0 | 72.4% | 0 |
| hash-tables | 157 | 156 | 1 | 0 | 0 | 0 | 99.4% | 1 |
| iteration | 843 | 834 | 5 | 4 | 0 | 0 | 98.9% | 0 |
| misc | 740 | 732 | 7 | 1 | 0 | 0 | 98.9% | 0 |
| numbers | 1,444 | 1,345 | 95 | 4 | 0 | 0 | 93.1% | 0 |
| objects | 863 | 670 | 72 | 121 | 0 | 0 | 77.6% | 17 |
| packages | 499 | 463 | 21 | 15 | 0 | 0 | 92.8% | 1 |
| pathnames | 215 | 193 | 21 | 1 | 0 | 0 | 89.8% | 0 |
| printer | 2,445 | 2,291 | 135 | 19 | 0 | 0 | 93.7% | 1 |
| rctest | 0 | 0 | 0 | 0 | 0 | 0 | 0.0% | 1 |
| reader | 674 | 558 | 88 | 28 | 0 | 0 | 82.8% | 0 |
| sequences | 3,287 | 3,266 | 2 | 19 | 0 | 0 | 99.4% | 0 |
| streams | 802 | 780 | 10 | 12 | 0 | 0 | 97.3% | 0 |
| strings | 509 | 471 | 16 | 22 | 0 | 0 | 92.5% | 0 |
| structures | 1,394 | 1,344 | 48 | 2 | 0 | 0 | 96.4% | 0 |
| symbols | 1,145 | 1,121 | 22 | 2 | 0 | 0 | 97.9% | 0 |
| system-construction | 77 | 41 | 9 | 27 | 0 | 0 | 53.2% | 0 |
| types-and-classes | 626 | 494 | 118 | 14 | 0 | 0 | 78.9% | 0 |
| shared auxiliary files | | | | | | | | 0 |
| **total** | **21,933** | **20,746** | **764** | **423** | **0** | **0** | **94.6%** | **21** |

## Gap against the interpreter

Passing tests the interpreter has and this backend does not, per chapter, against `results/interpreter.md`.

| chapter | interpreter pass | jvm pass | gap | interpreter rate | jvm rate |
|---|---:|---:|---:|---:|---:|
| reader | 639 | 558 | 81 | 94.8% | 82.8% |
| objects | 731 | 670 | 61 | 86.3% | 77.6% |
| environment | 157 | 139 | 18 | 74.8% | 66.2% |
| data-and-control-flow | 1,392 | 1,389 | 3 | 97.5% | 97.3% |
| arrays | 1,354 | 1,352 | 2 | 99.9% | 99.7% |
| misc | 734 | 732 | 2 | 99.2% | 98.9% |
| system-construction | 43 | 41 | 2 | 55.8% | 53.2% |
| packages | 464 | 463 | 1 | 92.8% | 92.8% |
| streams | 781 | 780 | 1 | 97.4% | 97.3% |
| strings | 472 | 471 | 1 | 92.7% | 92.5% |
| characters | 255 | 255 | 0 | 98.5% | 98.5% |
| conditions | 615 | 615 | 0 | 91.4% | 91.4% |
| cons | 1,876 | 1,876 | 0 | 99.7% | 99.7% |
| files | 63 | 63 | 0 | 72.4% | 72.4% |
| hash-tables | 156 | 156 | 0 | 99.4% | 99.4% |
| pathnames | 193 | 193 | 0 | 89.8% | 89.8% |
| rctest | 0 | 0 | 0 | 0.0% | 0.0% |
| structures | 1,344 | 1,344 | 0 | 96.4% | 96.4% |
| symbols | 1,121 | 1,121 | 0 | 97.9% | 97.9% |
| numbers | 1,344 | 1,345 | -1 | 93.1% | 93.1% |
| sequences | 3,265 | 3,266 | -1 | 99.3% | 99.4% |
| printer | 2,287 | 2,291 | -4 | 93.6% | 93.7% |
| types-and-classes | 489 | 494 | -5 | 78.2% | 78.9% |
| eval-and-compile | 287 | 298 | -11 | 93.8% | 93.7% |
| iteration | 792 | 834 | -42 | 94.0% | 98.9% |
| **total** | **20,854** | **20,746** | **108** | **95.2%** | **94.6%** |

## Most frequent failure reasons

One row per test.

| tests | reason |
|---:|---|
| 51 | `The function DEFGENERIC is undefined` |
| 28 | `Invalid syntax after #` |
| 22 | `X: The value #() is not of type (X X X X)` |
| 21 | `The function CL-TEST::WITH-CONDITION-RESTARTS is undefined` |
| 21 | `compile-file is not supported (no file compiler: a program is compiled whole)` |
| 18 | `compile-file-pathname is not supported (no file compiler: nothing names its output)` |
| 17 | `The function DEFMETHOD is undefined` |
| 14 | `The function CL-TEST::DISASSEMBLE is undefined` |
| 14 | `The function CL-TEST::UNTRACE is undefined` |
| 13 | `The function DEFCLASS is undefined` |
| 13 | `The function DEFTYPE is undefined` |
| 12 | `The function %OBJ-NEW is undefined` |
| 11 | `The function CL-TEST::FILE-AUTHOR is undefined` |
| 11 | `X: no such package: X` |
| 10 | `The value #X :X X :X X :X X :X X :X X is not of type X` |
| 8 | `Can't get random element of type X` |
| 8 | `The function DEFSTRUCT is undefined` |
| 6 | `Cannot invoke "String.length()" because "<localX" is null` |
| 6 | `X: The value #() is not of type X` |
| 6 | `X: The value X is not of type X` |
| 5 | `The function CL-TEST::INVOKE-RESTART-INTERACTIVELY is undefined` |
| 5 | `The function CL-TEST::ROOM is undefined` |
| 5 | `X: no clause matches 1` |
| 4 | `The assertion X::X failed.` |
| 4 | `X: The value 1 is not of type (X 0 (1))` |
| 4 | `X: cannot open file scratch/foo.txt` |
| 4 | `macroexpand: a compiled program cannot expand a macro at run time` |
| 4 | `upgraded-complex-part-type cannot upgrade #X :X X :X X :X X :X X :X X` |
| 3 | `The assertion (X (X X::X) 'X) failed.` |
| 3 | `The function CL-TEST::DMC-GF-04 is undefined` |
| 3 | `X: no clause matches A` |
| 3 | `X: no clause matches X` |
| 2 | `No active restart: X` |
| 2 | `The function CL-TEST::INSPECT is undefined` |
| 2 | `The value (X X X) is not of type X` |
| 2 | `The value X is not of type X` |
| 2 | `The variable CL-TEST::*DMC-TIMES* is unbound` |
| 2 | `X cannot load module X at run time on the compiled backends (modules are spliced at compile time)` |
| 2 | `X: no clause matches T` |
| 1 | `#. read-time evaluation is not supported` |

## Top-level forms lost

One row per top-level form of a chapter's own files; a lost form costs every test it would have defined.

| forms | reason |
|---:|---|
| 11 | `refused: X :method-combination supports the X short forms only (progn/and/orXlist/nconc/append/max/min), got X` |
| 2 | `refused: X :method-combination expects a name and an optional order: (:X X::X 1 2)` |
| 1 | `The function %ANSI-AT is undefined` |
| 1 | `refused: Cannot quote: #<function X::X` |
| 1 | `refused: X :arguments takes required parameters and &rest: (X X::X X ((X::X *)) (:X X::X &X (X::X :X X::X) &X X::X &X (` |
| 1 | `refused: X :method-combination expects a name and an optional order: (:X X::X 1 2 3 4)` |
| 1 | `refused: X :method-combination expects a name and an optional order: (:X X::X 1 :X 3)` |

## Shared auxiliary forms lost

Forms of the auxiliary files every chapter loads, counted once.

| forms | reason |
|---:|---|

