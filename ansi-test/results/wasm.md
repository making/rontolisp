# ANSI test suite -- wasm-GC

Each chapter compiled as one program (`-o chapter.wasm`) and run under `wasmtime run --dir .`; `ansi-test/README.md` says how.

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**21,261 / 21,935 tests pass (96.9%)** -- 464 fail, 203 signal an error, 0 were refused by the compiler, 7 ended the run.

0 top-level forms could not be read, 1 could not be compiled or ended the run, 2 did not terminate; every test those forms would have defined is missing from the counts above.

A further 0 forms of the auxiliary files every chapter loads were lost; each chapter meets the same ones, so they are counted once, in their own row and table.

| chapter | tests | pass | fail | error | refused | ended the run | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| arrays | 1,356 | 1,354 | 2 | 0 | 0 | 0 | 99.9% | 0 |
| characters | 259 | 255 | 4 | 0 | 0 | 0 | 98.5% | 0 |
| conditions | 673 | 669 | 2 | 2 | 0 | 0 | 99.4% | 0 |
| cons | 1,882 | 1,882 | 0 | 0 | 0 | 0 | 100.0% | 0 |
| data-and-control-flow | 1,428 | 1,406 | 15 | 7 | 0 | 0 | 98.5% | 0 |
| environment | 210 | 182 | 4 | 24 | 0 | 0 | 86.7% | 0 |
| eval-and-compile | 318 | 313 | 2 | 3 | 0 | 0 | 98.4% | 0 |
| files | 87 | 87 | 0 | 0 | 0 | 0 | 100.0% | 0 |
| hash-tables | 158 | 157 | 1 | 0 | 0 | 0 | 99.4% | 0 |
| iteration | 843 | 834 | 5 | 4 | 0 | 0 | 98.9% | 0 |
| misc | 740 | 731 | 7 | 2 | 0 | 0 | 98.8% | 0 |
| numbers | 1,444 | 1,347 | 97 | 0 | 0 | 0 | 93.3% | 0 |
| objects | 863 | 773 | 28 | 62 | 0 | 0 | 89.6% | 0 |
| packages | 499 | 472 | 14 | 13 | 0 | 0 | 94.6% | 1 |
| pathnames | 215 | 198 | 17 | 0 | 0 | 0 | 92.1% | 0 |
| printer | 2,445 | 2,294 | 135 | 9 | 0 | 7 | 93.8% | 1 |
| rctest | 0 | 0 | 0 | 0 | 0 | 0 | 0.0% | 1 |
| reader | 674 | 662 | 12 | 0 | 0 | 0 | 98.2% | 0 |
| sequences | 3,287 | 3,284 | 2 | 1 | 0 | 0 | 99.9% | 0 |
| streams | 802 | 785 | 6 | 11 | 0 | 0 | 97.9% | 0 |
| strings | 509 | 471 | 16 | 22 | 0 | 0 | 92.5% | 0 |
| structures | 1,394 | 1,344 | 48 | 2 | 0 | 0 | 96.4% | 0 |
| symbols | 1,145 | 1,126 | 17 | 2 | 0 | 0 | 98.3% | 0 |
| system-construction | 77 | 41 | 10 | 26 | 0 | 0 | 53.2% | 0 |
| types-and-classes | 627 | 594 | 20 | 13 | 0 | 0 | 94.7% | 0 |
| shared auxiliary files | | | | | | | | 0 |
| **total** | **21,935** | **21,261** | **464** | **203** | **0** | **7** | **96.9%** | **3** |

## Gap against the interpreter

Passing tests the interpreter has and this backend does not, per chapter, against `results/interpreter.md`.

| chapter | interpreter pass | wasm pass | gap | interpreter rate | wasm rate |
|---|---:|---:|---:|---:|---:|
| objects | 803 | 773 | 30 | 93.0% | 89.6% |
| types-and-classes | 607 | 594 | 13 | 96.8% | 94.7% |
| iteration | 838 | 834 | 4 | 99.4% | 98.9% |
| misc | 734 | 731 | 3 | 99.2% | 98.8% |
| system-construction | 43 | 41 | 2 | 55.8% | 53.2% |
| numbers | 1,348 | 1,347 | 1 | 93.4% | 93.3% |
| printer | 2,295 | 2,294 | 1 | 93.9% | 93.8% |
| streams | 786 | 785 | 1 | 98.0% | 97.9% |
| strings | 472 | 471 | 1 | 92.7% | 92.5% |
| arrays | 1,354 | 1,354 | 0 | 99.9% | 99.9% |
| characters | 255 | 255 | 0 | 98.5% | 98.5% |
| pathnames | 198 | 198 | 0 | 92.1% | 92.1% |
| rctest | 0 | 0 | 0 | 0.0% | 0.0% |
| structures | 1,344 | 1,344 | 0 | 96.4% | 96.4% |
| hash-tables | 156 | 157 | -1 | 99.4% | 99.4% |
| packages | 468 | 472 | -4 | 93.6% | 94.6% |
| cons | 1,877 | 1,882 | -5 | 99.7% | 100.0% |
| symbols | 1,121 | 1,126 | -5 | 97.9% | 98.3% |
| files | 76 | 87 | -11 | 87.4% | 100.0% |
| data-and-control-flow | 1,392 | 1,406 | -14 | 97.5% | 98.5% |
| eval-and-compile | 298 | 313 | -15 | 93.7% | 98.4% |
| sequences | 3,265 | 3,284 | -19 | 99.3% | 99.9% |
| reader | 639 | 662 | -23 | 94.8% | 98.2% |
| environment | 157 | 182 | -25 | 74.8% | 86.7% |
| conditions | 615 | 669 | -54 | 91.4% | 99.4% |
| **total** | **21,141** | **21,261** | **-120** | **96.4%** | **96.9%** |

## Most frequent failure reasons

One row per test.

| tests | reason |
|---:|---|
| 31 | `The function DEFGENERIC is undefined` |
| 22 | `X: The value #() is not of type (X X X X)` |
| 21 | `compile-file is not supported (no file compiler: a program is compiled whole)` |
| 18 | `compile-file-pathname is not supported (no file compiler: nothing names its output)` |
| 15 | `The function DEFMETHOD is undefined` |
| 13 | `The function DEFTYPE is undefined` |
| 11 | `X: no such package: X` |
| 10 | `The function DEFCLASS is undefined` |
| 8 | `The function DEFSTRUCT is undefined` |
| 7 | `ended the run: wasm trap: cast failure` |
| 6 | `X: The value #() is not of type X` |
| 4 | `X: The value 1 is not of type (X 0 (1))` |
| 4 | `X: cannot open file scratch/foo.txt` |
| 4 | `macroexpand: a compiled program cannot expand a macro at run time` |
| 3 | `X: The value X is not of type X` |
| 2 | `The function CL-TEST::INSPECT is undefined` |
| 2 | `The value (X X X) is not of type X` |
| 2 | `X cannot load module X at run time on the compiled backends (modules are spliced at compile time)` |
| 2 | `X: no clause matches X` |
| 1 | `#X cannot be printed readably.` |
| 1 | `No applicable method: #:X on X` |
| 1 | `The assertion (X (X X::C) X::X) failed.` |
| 1 | `The function (X X) is undefined` |
| 1 | `The function CL-TEST::BREAK is undefined` |
| 1 | `The function CL-TEST::DRIBBLE is undefined` |
| 1 | `The function CL-TEST::ED is undefined` |
| 1 | `The function CL-TEST::FUNCTION-KEYWORDS is undefined` |
| 1 | `The function DEFINE-METHOD-COMBINATION is undefined` |
| 1 | `The slot X is unbound in #X :X #X::X` |
| 1 | `The value X is not of type (X X X X X)` |
| 1 | `The variable #:G20 is unbound` |
| 1 | `The variable #:G53 is unbound` |
| 1 | `The variable #:NIL is unbound` |
| 1 | `The variable CL-TEST::F17-4 is unbound` |
| 1 | `The variable CL-TEST::TEST-CLASS is unbound` |
| 1 | `Unknown keyword argument: :X` |
| 1 | `X: The value (X (X T X) (X T 5)) is not of type X` |
| 1 | `X: The value 3 is not of type (X 0 (3))` |
| 1 | `X: The value Xe9 is not of type X` |
| 1 | `X: last argument must be a list` |

## Top-level forms lost

One row per top-level form of a chapter's own files; a lost form costs every test it would have defined.

| forms | reason |
|---:|---|
| 1 | `The function %ANSI-AT is undefined` |

## Shared auxiliary forms lost

Forms of the auxiliary files every chapter loads, counted once.

| forms | reason |
|---:|---|

