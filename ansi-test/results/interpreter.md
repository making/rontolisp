# ANSI test suite -- interpreter

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**21,360 / 21,935 tests pass (97.4%)** -- 459 fail, 116 signal an error.

0 top-level forms could not be read, 0 could not be evaluated, 2 did not terminate; every test those forms would have defined is missing from the counts above.

A further 0 forms of the auxiliary files every chapter loads were lost; each chapter meets the same ones, so they are counted once, in their own row and table.

| chapter | tests | pass | fail | error | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|
| arrays | 1,356 | 1,354 | 2 | 0 | 99.9% | 0 |
| characters | 259 | 255 | 4 | 0 | 98.5% | 0 |
| conditions | 673 | 670 | 1 | 2 | 99.6% | 0 |
| cons | 1,882 | 1,882 | 0 | 0 | 100.0% | 0 |
| data-and-control-flow | 1,428 | 1,414 | 12 | 2 | 99.0% | 0 |
| environment | 210 | 200 | 4 | 6 | 95.2% | 0 |
| eval-and-compile | 318 | 314 | 1 | 3 | 98.7% | 0 |
| files | 87 | 87 | 0 | 0 | 100.0% | 0 |
| hash-tables | 158 | 157 | 1 | 0 | 99.4% | 0 |
| iteration | 843 | 838 | 5 | 0 | 99.4% | 0 |
| misc | 740 | 734 | 6 | 0 | 99.2% | 0 |
| numbers | 1,444 | 1,352 | 92 | 0 | 93.6% | 0 |
| objects | 863 | 803 | 42 | 18 | 93.0% | 0 |
| packages | 500 | 474 | 13 | 13 | 94.8% | 0 |
| pathnames | 215 | 198 | 17 | 0 | 92.1% | 0 |
| printer | 2,444 | 2,302 | 135 | 7 | 94.2% | 2 |
| rctest | 0 | 0 | 0 | 0 | 0.0% | 0 |
| reader | 674 | 667 | 7 | 0 | 99.0% | 0 |
| sequences | 3,287 | 3,284 | 2 | 1 | 99.9% | 0 |
| streams | 802 | 786 | 6 | 10 | 98.0% | 0 |
| strings | 509 | 472 | 15 | 22 | 92.7% | 0 |
| structures | 1,394 | 1,344 | 50 | 0 | 96.4% | 0 |
| symbols | 1,145 | 1,123 | 17 | 5 | 98.1% | 0 |
| system-construction | 77 | 43 | 8 | 26 | 55.8% | 0 |
| types-and-classes | 627 | 607 | 19 | 1 | 96.8% | 0 |
| shared auxiliary files | | | | | | 0 |
| **total** | **21,935** | **21,360** | **459** | **116** | **97.4%** | **2** |

## Most frequent failure reasons

One row per test.

| tests | reason |
|---:|---|
| 22 | `X: The value #() is not of type (X X X X)` |
| 22 | `compile-file is not supported (no file compiler: a program is compiled whole)` |
| 18 | `compile-file-pathname is not supported (no file compiler: nothing names its output)` |
| 11 | `X: no such package: X` |
| 7 | `X: The value #() is not of type X` |
| 4 | `X: The value 1 is not of type (X 0 (1))` |
| 4 | `X: cannot open file scratch/foo.txt` |
| 2 | `The function CL-TEST::INSPECT is undefined` |
| 2 | `The value (X X X) is not of type X` |
| 1 | `#X cannot be printed readably.` |
| 1 | `(setf symbol-function) expects a symbol name, got 0` |
| 1 | `The assertion (X (X X::C) X::X) failed.` |
| 1 | `The function (X X::X) is undefined` |
| 1 | `The function CL-TEST::BREAK is undefined` |
| 1 | `The function CL-TEST::DRIBBLE is undefined` |
| 1 | `The function CL-TEST::ED is undefined` |
| 1 | `The function CL-TEST::FUNCTION-KEYWORDS is undefined` |
| 1 | `The function CL-TEST::S1-W is undefined` |
| 1 | `The slot X is unbound in #X :X #X::X` |
| 1 | `The value X is not of type (X X X X X)` |
| 1 | `The variable #:G12 is unbound` |
| 1 | `The variable #:NIL is unbound` |
| 1 | `Unknown keyword argument: :X` |
| 1 | `X expects a class designator, got #X :X X :X X :X (#X:X :X X::A :X (:A) :X X :X T :X X :X X :X X :X X :X X #X:` |
| 1 | `X expects a string file path, got #P"modulesXlsp"` |
| 1 | `X expects a string file path, got (#P"modules8a.lsp" #P"modules8b.lsp")` |
| 1 | `X prefix must be a string or non-negative integer, got T` |
| 1 | `X prefix must be a string or non-negative integer, got X` |
| 1 | `X: The value (X (X T X) (X T 5)) is not of type X` |
| 1 | `X: The value 3 is not of type (X 0 (3))` |
| 1 | `X: last argument must be a list` |
| 1 | `X: not an allocatable class: X::X` |
| 1 | `end of file` |

## Top-level forms lost

One row per top-level form of a chapter's own files; a lost form costs every test it would have defined.

| forms | reason |
|---:|---|

## Shared auxiliary forms lost

Forms of the auxiliary files every chapter loads, counted once.

| forms | reason |
|---:|---|

