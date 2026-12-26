# ANSI test suite -- wasm-GC

Each chapter compiled as one program (`-o chapter.wasm`) and run under `wasmtime run --dir .`; `ansi-test/README.md` says how.

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**20,669 / 21,933 tests pass (94.2%)** -- 820 fail, 436 signal an error, 0 were refused by the compiler, 8 ended the run.

0 top-level forms could not be read, 18 could not be compiled or ended the run, 3 did not terminate; every test those forms would have defined is missing from the counts above.

A further 0 forms of the auxiliary files every chapter loads were lost; each chapter meets the same ones, so they are counted once, in their own row and table.

| chapter | tests | pass | fail | error | refused | ended the run | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| arrays | 1,356 | 1,354 | 2 | 0 | 0 | 0 | 99.9% | 0 |
| characters | 259 | 255 | 4 | 0 | 0 | 0 | 98.5% | 0 |
| conditions | 673 | 615 | 21 | 37 | 0 | 0 | 91.4% | 0 |
| cons | 1,882 | 1,875 | 7 | 0 | 0 | 0 | 99.6% | 0 |
| data-and-control-flow | 1,428 | 1,382 | 25 | 20 | 0 | 1 | 96.8% | 0 |
| environment | 210 | 134 | 15 | 61 | 0 | 0 | 63.8% | 0 |
| eval-and-compile | 318 | 296 | 19 | 3 | 0 | 0 | 93.1% | 0 |
| files | 87 | 63 | 10 | 14 | 0 | 0 | 72.4% | 0 |
| hash-tables | 157 | 156 | 1 | 0 | 0 | 0 | 99.4% | 1 |
| iteration | 843 | 786 | 42 | 15 | 0 | 0 | 93.2% | 0 |
| misc | 740 | 728 | 5 | 7 | 0 | 0 | 98.4% | 0 |
| numbers | 1,444 | 1,340 | 100 | 4 | 0 | 0 | 92.8% | 0 |
| objects | 863 | 670 | 72 | 121 | 0 | 0 | 77.6% | 17 |
| packages | 499 | 462 | 22 | 15 | 0 | 0 | 92.6% | 1 |
| pathnames | 215 | 193 | 21 | 1 | 0 | 0 | 89.8% | 0 |
| printer | 2,445 | 2,283 | 143 | 12 | 0 | 7 | 93.4% | 1 |
| rctest | 0 | 0 | 0 | 0 | 0 | 0 | 0.0% | 1 |
| reader | 674 | 558 | 88 | 28 | 0 | 0 | 82.8% | 0 |
| sequences | 3,287 | 3,266 | 2 | 19 | 0 | 0 | 99.4% | 0 |
| streams | 802 | 780 | 10 | 12 | 0 | 0 | 97.3% | 0 |
| strings | 509 | 471 | 16 | 22 | 0 | 0 | 92.5% | 0 |
| structures | 1,394 | 1,344 | 48 | 2 | 0 | 0 | 96.4% | 0 |
| symbols | 1,145 | 1,124 | 19 | 2 | 0 | 0 | 98.2% | 0 |
| system-construction | 77 | 41 | 9 | 27 | 0 | 0 | 53.2% | 0 |
| types-and-classes | 626 | 493 | 119 | 14 | 0 | 0 | 78.8% | 0 |
| shared auxiliary files | | | | | | | | 0 |
| **total** | **21,933** | **20,669** | **820** | **436** | **0** | **8** | **94.2%** | **21** |

## Gap against the interpreter

Passing tests the interpreter has and this backend does not, per chapter, against `results/interpreter.md`.

| chapter | interpreter pass | wasm pass | gap | interpreter rate | wasm rate |
|---|---:|---:|---:|---:|---:|
| reader | 581 | 558 | 23 | 86.7% | 82.8% |
| environment | 142 | 134 | 8 | 67.6% | 63.8% |
| misc | 734 | 728 | 6 | 99.2% | 98.4% |
| rctest | 0 | 0 | 0 | 0.0% | 0.0% |
| iteration | 777 | 786 | -9 | 92.2% | 93.2% |
| system-construction | 31 | 41 | -10 | 40.3% | 53.2% |
| conditions | 604 | 615 | -11 | 89.7% | 91.4% |
| hash-tables | 145 | 156 | -11 | 92.4% | 99.4% |
| strings | 458 | 471 | -13 | 90.0% | 92.5% |
| packages | 444 | 462 | -18 | 88.8% | 92.6% |
| arrays | 1,333 | 1,354 | -21 | 98.3% | 99.9% |
| characters | 233 | 255 | -22 | 90.0% | 98.5% |
| symbols | 1,102 | 1,124 | -22 | 96.2% | 98.2% |
| types-and-classes | 471 | 493 | -22 | 75.4% | 78.8% |
| files | 37 | 63 | -26 | 42.5% | 72.4% |
| eval-and-compile | 262 | 296 | -34 | 85.6% | 93.1% |
| pathnames | 144 | 193 | -49 | 67.0% | 89.8% |
| objects | 617 | 670 | -53 | 72.9% | 77.6% |
| data-and-control-flow | 1,328 | 1,382 | -54 | 93.0% | 96.8% |
| streams | 709 | 780 | -71 | 88.5% | 97.3% |
| sequences | 3,187 | 3,266 | -79 | 97.0% | 99.4% |
| numbers | 1,259 | 1,340 | -81 | 87.2% | 92.8% |
| cons | 1,767 | 1,875 | -108 | 93.9% | 99.6% |
| structures | 1,140 | 1,344 | -204 | 81.8% | 96.4% |
| printer | 1,926 | 2,283 | -357 | 79.0% | 93.4% |
| **total** | **19,431** | **20,669** | **-1,238** | **88.8%** | **94.2%** |

## Most frequent failure reasons

One row per test.

| tests | reason |
|---:|---|
| 51 | `The function DEFGENERIC is undefined` |
| 28 | `Invalid # syntax` |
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
| 8 | `ended the run: wasm trap: cast failure` |
| 6 | `X: The value #() is not of type X` |
| 6 | `loop: cannot combine always/never/thereis with accumulation (use into)` |
| 5 | `(X X): The value X is not of type X` |
| 5 | `The function CL-TEST::INVOKE-RESTART-INTERACTIVELY is undefined` |
| 5 | `The function CL-TEST::ROOM is undefined` |
| 5 | `X: no clause matches 1` |
| 4 | `The assertion X::X failed.` |
| 4 | `The value X is not of type (X X X X X)` |
| 4 | `X: The value 1 is not of type (X 0 (1))` |
| 4 | `X: The value X is not of type X` |
| 4 | `X: cannot open file scratch/foo.txt` |
| 4 | `X: no clause matches X` |
| 4 | `macroexpand: a compiled program cannot expand a macro at run time` |
| 4 | `upgraded-complex-part-type cannot upgrade #X :X X :X X :X X :X X :X X` |
| 3 | `The assertion (X (X X::X) 'X) failed.` |
| 3 | `The function CL-TEST::DMC-GF-04 is undefined` |
| 3 | `X: no clause matches A` |
| 2 | `No active restart: X` |
| 2 | `The function (X X) is undefined` |
| 2 | `The function CL-TEST::INSPECT is undefined` |
| 2 | `The value (X X X) is not of type X` |
| 2 | `The value X is not of type X` |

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

