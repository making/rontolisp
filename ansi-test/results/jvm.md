# ANSI test suite -- JVM

Each chapter compiled as one program (`-o chapter.jar`) and run with `java -jar chapter.jar`; `ansi-test/README.md` says how.

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**20,685 / 21,933 tests pass (94.3%)** -- 811 fail, 437 signal an error, 0 were refused by the compiler, 0 ended the run.

0 top-level forms could not be read, 18 could not be compiled or ended the run, 3 did not terminate; every test those forms would have defined is missing from the counts above.

A further 0 forms of the auxiliary files every chapter loads were lost; each chapter meets the same ones, so they are counted once, in their own row and table.

| chapter | tests | pass | fail | error | refused | ended the run | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| arrays | 1,356 | 1,354 | 2 | 0 | 0 | 0 | 99.9% | 0 |
| characters | 259 | 255 | 4 | 0 | 0 | 0 | 98.5% | 0 |
| conditions | 673 | 615 | 21 | 37 | 0 | 0 | 91.4% | 0 |
| cons | 1,882 | 1,875 | 7 | 0 | 0 | 0 | 99.6% | 0 |
| data-and-control-flow | 1,428 | 1,388 | 22 | 18 | 0 | 0 | 97.2% | 0 |
| environment | 210 | 139 | 13 | 58 | 0 | 0 | 66.2% | 0 |
| eval-and-compile | 318 | 297 | 18 | 3 | 0 | 0 | 93.4% | 0 |
| files | 87 | 63 | 10 | 14 | 0 | 0 | 72.4% | 0 |
| hash-tables | 157 | 156 | 1 | 0 | 0 | 0 | 99.4% | 1 |
| iteration | 843 | 786 | 42 | 15 | 0 | 0 | 93.2% | 0 |
| misc | 740 | 729 | 5 | 6 | 0 | 0 | 98.5% | 0 |
| numbers | 1,444 | 1,345 | 95 | 4 | 0 | 0 | 93.1% | 0 |
| objects | 863 | 670 | 72 | 121 | 0 | 0 | 77.6% | 17 |
| packages | 499 | 462 | 22 | 15 | 0 | 0 | 92.6% | 1 |
| pathnames | 215 | 193 | 21 | 1 | 0 | 0 | 89.8% | 0 |
| printer | 2,445 | 2,283 | 143 | 19 | 0 | 0 | 93.4% | 1 |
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
| **total** | **21,933** | **20,685** | **811** | **437** | **0** | **0** | **94.3%** | **21** |

## Gap against the interpreter

Passing tests the interpreter has and this backend does not, per chapter, against `results/interpreter.md`.

| chapter | interpreter pass | jvm pass | gap | interpreter rate | jvm rate |
|---|---:|---:|---:|---:|---:|
| reader | 639 | 558 | 81 | 94.8% | 82.8% |
| objects | 731 | 670 | 61 | 86.3% | 77.6% |
| environment | 157 | 139 | 18 | 74.8% | 66.2% |
| iteration | 792 | 786 | 6 | 94.0% | 93.2% |
| misc | 734 | 729 | 5 | 99.2% | 98.5% |
| data-and-control-flow | 1,392 | 1,388 | 4 | 97.5% | 97.2% |
| packages | 464 | 462 | 2 | 92.8% | 92.6% |
| printer | 2,285 | 2,283 | 2 | 93.5% | 93.4% |
| system-construction | 43 | 41 | 2 | 55.8% | 53.2% |
| streams | 781 | 780 | 1 | 97.4% | 97.3% |
| arrays | 1,354 | 1,354 | 0 | 99.9% | 99.9% |
| characters | 255 | 255 | 0 | 98.5% | 98.5% |
| conditions | 615 | 615 | 0 | 91.4% | 91.4% |
| cons | 1,875 | 1,875 | 0 | 99.6% | 99.6% |
| files | 63 | 63 | 0 | 72.4% | 72.4% |
| hash-tables | 156 | 156 | 0 | 99.4% | 99.4% |
| pathnames | 193 | 193 | 0 | 89.8% | 89.8% |
| rctest | 0 | 0 | 0 | 0.0% | 0.0% |
| strings | 471 | 471 | 0 | 92.5% | 92.5% |
| structures | 1,344 | 1,344 | 0 | 96.4% | 96.4% |
| symbols | 1,121 | 1,121 | 0 | 97.9% | 97.9% |
| numbers | 1,344 | 1,345 | -1 | 93.1% | 93.1% |
| sequences | 3,265 | 3,266 | -1 | 99.3% | 99.4% |
| types-and-classes | 489 | 494 | -5 | 78.2% | 78.9% |
| eval-and-compile | 287 | 297 | -10 | 93.8% | 93.4% |
| **total** | **20,850** | **20,685** | **165** | **95.2%** | **94.3%** |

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
| 6 | `loop: cannot combine always/never/thereis with accumulation (use into)` |
| 5 | `(X X): The value X is not of type X` |
| 5 | `The function CL-TEST::INVOKE-RESTART-INTERACTIVELY is undefined` |
| 5 | `The function CL-TEST::ROOM is undefined` |
| 5 | `X: no clause matches 1` |
| 4 | `The assertion X::X failed.` |
| 4 | `X: The value 1 is not of type (X 0 (1))` |
| 4 | `X: The value X is not of type X` |
| 4 | `X: cannot open file scratch/foo.txt` |
| 4 | `macroexpand: a compiled program cannot expand a macro at run time` |
| 4 | `upgraded-complex-part-type cannot upgrade #X :X X :X X :X X :X X :X X` |
| 3 | `The assertion (X (X X::X) 'X) failed.` |
| 3 | `The function CL-TEST::DMC-GF-04 is undefined` |
| 3 | `X: no clause matches A` |
| 2 | `No active restart: X` |
| 2 | `The function CL-TEST::INSPECT is undefined` |
| 2 | `The value (X X X) is not of type X` |
| 2 | `The value X is not of type X` |
| 2 | `The variable CL-TEST::*DMC-TIMES* is unbound` |
| 2 | `X cannot load module X at run time on the compiled backends (modules are spliced at compile time)` |
| 2 | `X: The value X::X is not of type X` |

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

