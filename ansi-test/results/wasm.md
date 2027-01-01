# ANSI test suite -- wasm-GC

Each chapter compiled as one program (`-o chapter.wasm`) and run under `wasmtime run --dir .`; `ansi-test/README.md` says how.

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**19,644 / 20,567 tests pass (95.5%)** -- 581 fail, 335 signal an error, 0 were refused by the compiler, 7 ended the run.

0 top-level forms could not be read, 3 could not be compiled or ended the run, 3 did not terminate; every test those forms would have defined is missing from the counts above.

A further 0 forms of the auxiliary files every chapter loads were lost; each chapter meets the same ones, so they are counted once, in their own row and table.

| chapter | tests | pass | fail | error | refused | ended the run | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| arrays | 1,356 | 1,354 | 2 | 0 | 0 | 0 | 99.9% | 0 |
| characters | 259 | 255 | 4 | 0 | 0 | 0 | 98.5% | 0 |
| conditions | 673 | 615 | 22 | 36 | 0 | 0 | 91.4% | 0 |
| cons | 1,882 | 1,877 | 5 | 0 | 0 | 0 | 99.7% | 0 |
| data-and-control-flow | 1,428 | 1,384 | 24 | 20 | 0 | 0 | 96.9% | 0 |
| environment | 210 | 134 | 15 | 61 | 0 | 0 | 63.8% | 0 |
| eval-and-compile | 318 | 297 | 18 | 3 | 0 | 0 | 93.4% | 0 |
| files | 87 | 76 | 0 | 11 | 0 | 0 | 87.4% | 0 |
| hash-tables | 157 | 156 | 1 | 0 | 0 | 0 | 99.4% | 1 |
| iteration | 843 | 834 | 5 | 4 | 0 | 0 | 98.9% | 0 |
| misc | 0 | 0 | 0 | 0 | 0 | 0 | 0.0% | 1 |
| numbers | 1,444 | 1,343 | 100 | 1 | 0 | 0 | 93.0% | 0 |
| objects | 863 | 773 | 28 | 62 | 0 | 0 | 89.6% | 0 |
| packages | 499 | 467 | 17 | 15 | 0 | 0 | 93.6% | 1 |
| pathnames | 215 | 198 | 17 | 0 | 0 | 0 | 92.1% | 0 |
| printer | 2,445 | 2,292 | 135 | 11 | 0 | 7 | 93.7% | 1 |
| rctest | 0 | 0 | 0 | 0 | 0 | 0 | 0.0% | 1 |
| reader | 674 | 558 | 88 | 28 | 0 | 0 | 82.8% | 0 |
| sequences | 3,287 | 3,266 | 2 | 19 | 0 | 0 | 99.4% | 0 |
| streams | 802 | 785 | 6 | 11 | 0 | 0 | 97.9% | 0 |
| strings | 509 | 471 | 16 | 22 | 0 | 0 | 92.5% | 0 |
| structures | 1,394 | 1,344 | 48 | 2 | 0 | 0 | 96.4% | 0 |
| symbols | 1,145 | 1,124 | 19 | 2 | 0 | 0 | 98.2% | 0 |
| system-construction | 77 | 41 | 9 | 27 | 0 | 0 | 53.2% | 0 |
| types-and-classes | 0 | 0 | 0 | 0 | 0 | 0 | 0.0% | 1 |
| shared auxiliary files | | | | | | | | 0 |
| **total** | **20,567** | **19,644** | **581** | **335** | **0** | **7** | **95.5%** | **6** |

## Gap against the interpreter

Passing tests the interpreter has and this backend does not, per chapter, against `results/interpreter.md`.

| chapter | interpreter pass | wasm pass | gap | interpreter rate | wasm rate |
|---|---:|---:|---:|---:|---:|
| misc | 734 | 0 | 734 | 99.2% | 0.0% |
| types-and-classes | 493 | 0 | 493 | 78.8% | 0.0% |
| reader | 639 | 558 | 81 | 94.8% | 82.8% |
| environment | 157 | 134 | 23 | 74.8% | 63.8% |
| data-and-control-flow | 1,392 | 1,384 | 8 | 97.5% | 96.9% |
| iteration | 838 | 834 | 4 | 99.4% | 98.9% |
| printer | 2,295 | 2,292 | 3 | 93.9% | 93.7% |
| numbers | 1,345 | 1,343 | 2 | 93.1% | 93.0% |
| system-construction | 43 | 41 | 2 | 55.8% | 53.2% |
| eval-and-compile | 298 | 297 | 1 | 93.7% | 93.4% |
| packages | 468 | 467 | 1 | 93.6% | 93.6% |
| streams | 786 | 785 | 1 | 98.0% | 97.9% |
| arrays | 1,354 | 1,354 | 0 | 99.9% | 99.9% |
| characters | 255 | 255 | 0 | 98.5% | 98.5% |
| conditions | 615 | 615 | 0 | 91.4% | 91.4% |
| files | 76 | 76 | 0 | 87.4% | 87.4% |
| hash-tables | 156 | 156 | 0 | 99.4% | 99.4% |
| pathnames | 198 | 198 | 0 | 92.1% | 92.1% |
| rctest | 0 | 0 | 0 | 0.0% | 0.0% |
| strings | 471 | 471 | 0 | 92.5% | 92.5% |
| structures | 1,344 | 1,344 | 0 | 96.4% | 96.4% |
| cons | 1,876 | 1,877 | -1 | 99.7% | 99.7% |
| sequences | 3,265 | 3,266 | -1 | 99.3% | 99.4% |
| symbols | 1,121 | 1,124 | -3 | 97.9% | 98.2% |
| objects | 673 | 773 | -100 | 78.0% | 89.6% |
| **total** | **20,892** | **19,644** | **1,248** | **95.3%** | **95.5%** |

## Most frequent failure reasons

One row per test.

| tests | reason |
|---:|---|
| 31 | `The function DEFGENERIC is undefined` |
| 28 | `Invalid # syntax` |
| 22 | `X: The value #() is not of type (X X X X)` |
| 21 | `The function CL-TEST::WITH-CONDITION-RESTARTS is undefined` |
| 21 | `compile-file is not supported (no file compiler: a program is compiled whole)` |
| 18 | `compile-file-pathname is not supported (no file compiler: nothing names its output)` |
| 15 | `The function DEFMETHOD is undefined` |
| 14 | `The function CL-TEST::DISASSEMBLE is undefined` |
| 14 | `The function CL-TEST::UNTRACE is undefined` |
| 11 | `The function CL-TEST::FILE-AUTHOR is undefined` |
| 11 | `X: no such package: X` |
| 10 | `The function DEFCLASS is undefined` |
| 10 | `The value #X :X X :X X :X X :X X :X X is not of type X` |
| 8 | `Can't get random element of type X` |
| 8 | `The function DEFSTRUCT is undefined` |
| 7 | `ended the run: wasm trap: cast failure` |
| 6 | `X: The value #() is not of type X` |
| 5 | `The function CL-TEST::INVOKE-RESTART-INTERACTIVELY is undefined` |
| 5 | `The function CL-TEST::ROOM is undefined` |
| 5 | `X: no clause matches 1` |
| 4 | `The assertion X::X failed.` |
| 4 | `The value X is not of type (X X X X X)` |
| 4 | `X: The value 1 is not of type (X 0 (1))` |
| 4 | `X: cannot open file scratch/foo.txt` |
| 4 | `X: no clause matches X` |
| 4 | `macroexpand: a compiled program cannot expand a macro at run time` |
| 3 | `X: The value X is not of type X` |
| 3 | `X: no clause matches A` |
| 2 | `No active restart: X` |
| 2 | `The function CL-TEST::INSPECT is undefined` |
| 2 | `The value (X X X) is not of type X` |
| 2 | `The value X is not of type X` |
| 2 | `X cannot load module X at run time on the compiled backends (modules are spliced at compile time)` |
| 2 | `X: no clause matches T` |
| 1 | `#. read-time evaluation is not supported` |
| 1 | `#X :X X :X X` |
| 1 | `#X cannot be printed readably.` |
| 1 | `No applicable method: #:X on X` |
| 1 | `The assertion (X (X X::C) X::X) failed.` |
| 1 | `The function (X X) is undefined` |

## Top-level forms lost

One row per top-level form of a chapter's own files; a lost form costs every test it would have defined.

| forms | reason |
|---:|---|
| 2 | `the run ended before any form: Invalid input WebAssembly code at offset X: type mismatch: values remaining on ` |
| 1 | `The function %ANSI-AT is undefined` |

## Shared auxiliary forms lost

Forms of the auxiliary files every chapter loads, counted once.

| forms | reason |
|---:|---|

