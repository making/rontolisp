# ANSI test suite -- interpreter

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**20,816 / 21,933 tests pass (94.9%)** -- 772 fail, 345 signal an error.

0 top-level forms could not be read, 1 could not be evaluated, 3 did not terminate; every test those forms would have defined is missing from the counts above.

A further 0 forms of the auxiliary files every chapter loads were lost; each chapter meets the same ones, so they are counted once, in their own row and table.

| chapter | tests | pass | fail | error | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|
| arrays | 1,356 | 1,354 | 2 | 0 | 99.9% | 0 |
| characters | 259 | 255 | 4 | 0 | 98.5% | 0 |
| conditions | 673 | 615 | 21 | 37 | 91.4% | 0 |
| cons | 1,882 | 1,876 | 6 | 0 | 99.7% | 0 |
| data-and-control-flow | 1,428 | 1,392 | 21 | 15 | 97.5% | 0 |
| environment | 210 | 157 | 13 | 40 | 74.8% | 0 |
| eval-and-compile | 318 | 298 | 17 | 3 | 93.7% | 0 |
| files | 87 | 63 | 10 | 14 | 72.4% | 0 |
| hash-tables | 157 | 156 | 1 | 0 | 99.4% | 1 |
| iteration | 843 | 838 | 5 | 0 | 99.4% | 0 |
| misc | 740 | 734 | 6 | 0 | 99.2% | 0 |
| numbers | 1,444 | 1,345 | 95 | 4 | 93.1% | 0 |
| objects | 863 | 625 | 147 | 91 | 72.4% | 1 |
| packages | 500 | 464 | 19 | 17 | 92.8% | 0 |
| pathnames | 215 | 193 | 21 | 1 | 89.8% | 0 |
| printer | 2,444 | 2,296 | 141 | 7 | 93.9% | 2 |
| rctest | 0 | 0 | 0 | 0 | 0.0% | 0 |
| reader | 674 | 639 | 7 | 28 | 94.8% | 0 |
| sequences | 3,287 | 3,265 | 2 | 20 | 99.3% | 0 |
| streams | 802 | 781 | 10 | 11 | 97.4% | 0 |
| strings | 509 | 472 | 15 | 22 | 92.7% | 0 |
| structures | 1,394 | 1,344 | 50 | 0 | 96.4% | 0 |
| symbols | 1,145 | 1,121 | 19 | 5 | 97.9% | 0 |
| system-construction | 77 | 43 | 8 | 26 | 55.8% | 0 |
| types-and-classes | 626 | 490 | 132 | 4 | 78.3% | 0 |
| shared auxiliary files | | | | | | 0 |
| **total** | **21,933** | **20,816** | **772** | **345** | **94.9%** | **4** |

## Most frequent failure reasons

One row per test.

| tests | reason |
|---:|---|
| 31 | `No applicable method: X::X on X` |
| 22 | `X: The value #() is not of type (X X X X)` |
| 22 | `compile-file is not supported (no file compiler: a program is compiled whole)` |
| 21 | `The function CL-TEST::WITH-CONDITION-RESTARTS is undefined` |
| 20 | `Invalid syntax after #: a` |
| 18 | `compile-file-pathname is not supported (no file compiler: nothing names its output)` |
| 14 | `The function CL-TEST::DISASSEMBLE is undefined` |
| 14 | `The function CL-TEST::UNTRACE is undefined` |
| 11 | `The function CL-TEST::FILE-AUTHOR is undefined` |
| 11 | `X: no such package: X` |
| 10 | `The value #X :X X :X X :X X :X X :X X is not of type X` |
| 8 | `Can't get random element of type X` |
| 7 | `No applicable method: #:X on X` |
| 7 | `X: The value #() is not of type X` |
| 6 | `Invalid syntax after #: (` |
| 5 | `The function CL-TEST::ROOM is undefined` |
| 5 | `X: no clause matches 1` |
| 4 | `The assertion X::X failed.` |
| 4 | `The function CL-TEST::INVOKE-RESTART-INTERACTIVELY is undefined` |
| 4 | `X: The value 1 is not of type (X 0 (1))` |
| 4 | `X: cannot open file scratch/foo.txt` |
| 4 | `upgraded-complex-part-type cannot upgrade #X :X X :X X :X X :X X :X X` |
| 3 | `The assertion (X (X X::X) 'X) failed.` |
| 3 | `The methods of X cannot be added or removed at run time under its method combination X::X, which define-method` |
| 3 | `X: no clause matches A` |
| 3 | `X: no clause matches X` |
| 2 | `LispEvalException: X: no enclosing tagbody holds the tag X` |
| 2 | `No active restart: X` |
| 2 | `No applicable method: %setf-#:X on X` |
| 2 | `No applicable method: %setfX::X on X` |
| 2 | `The function CL-TEST::%F is undefined` |
| 2 | `The function CL-TEST::INSPECT is undefined` |
| 2 | `The value (X X X) is not of type X` |
| 2 | `The value X is not of type X` |
| 2 | `UnsupportedOperationException: X qualifier is not supported (only :before/:after/:around/append): X in (X X::X` |
| 2 | `X: no clause matches T` |
| 1 | `#X :X X :X X` |
| 1 | `#X cannot be printed readably.` |
| 1 | `(setf symbol-function) expects a symbol name, got 0` |
| 1 | `Invalid method combination: No method of the required group X::X in the method combination X::X` |

## Top-level forms lost

One row per top-level form of a chapter's own files; a lost form costs every test it would have defined.

| forms | reason |
|---:|---|
| 1 | `UnsupportedOperationException: X :method-combination supports the X short forms only (progn/and/orXlist/nconc/` |

## Shared auxiliary forms lost

Forms of the auxiliary files every chapter loads, counted once.

| forms | reason |
|---:|---|

