# ANSI test suite -- wasm-GC

Each chapter compiled as one program (`-o chapter.wasm`) and run under `wasmtime run --dir .`; `ansi-test/README.md` says how.

Suite: `ca06bd919661af162c67407c9d994e881870bdb3`

**19,153 / 21,920 tests pass (87.4%)** -- 1,256 fail, 1,464 signal an error, 27 were refused by the compiler, 20 ended the run.

0 top-level forms could not be read, 240 could not be compiled or ended the run, 3 did not terminate; every test those forms would have defined is missing from the counts above.

A further 0 forms of the auxiliary files every chapter loads were lost; each chapter meets the same ones, so they are counted once, in their own row and table.

| chapter | tests | pass | fail | error | refused | ended the run | pass rate | top-level forms lost |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| arrays | 1,356 | 1,334 | 2 | 20 | 0 | 0 | 98.4% | 8 |
| characters | 259 | 233 | 4 | 22 | 0 | 0 | 90.0% | 8 |
| conditions | 673 | 606 | 26 | 39 | 2 | 0 | 90.0% | 8 |
| cons | 1,882 | 1,794 | 41 | 47 | 0 | 0 | 95.3% | 8 |
| data-and-control-flow | 1,428 | 1,307 | 42 | 77 | 2 | 0 | 91.5% | 8 |
| environment | 210 | 108 | 14 | 85 | 3 | 0 | 51.4% | 8 |
| eval-and-compile | 318 | 241 | 19 | 55 | 3 | 0 | 75.8% | 8 |
| files | 87 | 37 | 10 | 40 | 0 | 0 | 42.5% | 8 |
| hash-tables | 157 | 145 | 6 | 6 | 0 | 0 | 92.4% | 10 |
| iteration | 843 | 768 | 41 | 20 | 14 | 0 | 91.1% | 8 |
| misc | 740 | 728 | 6 | 6 | 0 | 0 | 98.4% | 8 |
| numbers | 1,444 | 1,256 | 104 | 84 | 0 | 0 | 87.0% | 11 |
| objects | 862 | 568 | 90 | 201 | 3 | 0 | 65.9% | 38 |
| packages | 499 | 443 | 36 | 20 | 0 | 0 | 88.8% | 9 |
| pathnames | 215 | 140 | 27 | 44 | 0 | 4 | 65.1% | 8 |
| printer | 2,438 | 1,933 | 337 | 162 | 0 | 6 | 79.3% | 11 |
| rctest | 0 | 0 | 0 | 0 | 0 | 0 | 0.0% | 8 |
| reader | 670 | 504 | 126 | 40 | 0 | 0 | 75.2% | 9 |
| sequences | 3,287 | 3,187 | 38 | 61 | 0 | 1 | 97.0% | 8 |
| streams | 801 | 690 | 39 | 71 | 0 | 1 | 86.1% | 8 |
| strings | 509 | 457 | 48 | 4 | 0 | 0 | 89.8% | 9 |
| structures | 1,394 | 1,138 | 55 | 201 | 0 | 0 | 81.6% | 9 |
| symbols | 1,145 | 1,098 | 24 | 22 | 0 | 1 | 95.9% | 8 |
| system-construction | 77 | 29 | 2 | 39 | 0 | 7 | 37.7% | 8 |
| types-and-classes | 626 | 409 | 119 | 98 | 0 | 0 | 65.3% | 9 |
| shared auxiliary files | | | | | | | | 0 |
| **total** | **21,920** | **19,153** | **1,256** | **1,464** | **27** | **20** | **87.4%** | **243** |

## Gap against the interpreter

Passing tests the interpreter has and this backend does not, per chapter, against `results/interpreter.md`.

| chapter | interpreter pass | wasm pass | gap | interpreter rate | wasm rate |
|---|---:|---:|---:|---:|---:|
| reader | 574 | 504 | 70 | 85.7% | 75.2% |
| objects | 610 | 568 | 42 | 72.1% | 65.9% |
| environment | 142 | 108 | 34 | 67.6% | 51.4% |
| eval-and-compile | 259 | 241 | 18 | 84.6% | 75.8% |
| streams | 703 | 690 | 13 | 87.8% | 86.1% |
| data-and-control-flow | 1,316 | 1,307 | 9 | 92.2% | 91.5% |
| iteration | 777 | 768 | 9 | 92.2% | 91.1% |
| misc | 734 | 728 | 6 | 99.2% | 98.4% |
| pathnames | 144 | 140 | 4 | 67.0% | 65.1% |
| numbers | 1,259 | 1,256 | 3 | 87.2% | 87.0% |
| structures | 1,140 | 1,138 | 2 | 81.8% | 81.6% |
| system-construction | 31 | 29 | 2 | 40.3% | 37.7% |
| packages | 444 | 443 | 1 | 88.8% | 88.8% |
| strings | 458 | 457 | 1 | 90.0% | 89.8% |
| symbols | 1,099 | 1,098 | 1 | 96.0% | 95.9% |
| characters | 233 | 233 | 0 | 90.0% | 90.0% |
| files | 37 | 37 | 0 | 42.5% | 42.5% |
| hash-tables | 145 | 145 | 0 | 92.4% | 92.4% |
| rctest | 0 | 0 | 0 | 0.0% | 0.0% |
| sequences | 3,187 | 3,187 | 0 | 97.0% | 97.0% |
| arrays | 1,333 | 1,334 | -1 | 98.3% | 98.4% |
| types-and-classes | 406 | 409 | -3 | 64.9% | 65.3% |
| conditions | 602 | 606 | -4 | 89.5% | 90.0% |
| printer | 1,912 | 1,933 | -21 | 78.4% | 79.3% |
| cons | 1,767 | 1,794 | -27 | 93.9% | 95.3% |
| **total** | **19,312** | **19,153** | **159** | **88.2%** | **87.4%** |

## Most frequent failure reasons

One row per test.

| tests | reason |
|---:|---|
| 277 | `The variable *MINI-UNIVERSE* is unbound` |
| 212 | `The variable *UNIVERSE* is unbound` |
| 71 | `The function CLASS-PRECEDENCE-LIST-FOO is undefined` |
| 51 | `The function DEFGENERIC is undefined` |
| 21 | `The assertion (X V 'X) failed.` |
| 21 | `The function WITH-CONDITION-RESTARTS is undefined` |
| 21 | `compile-file is not supported (no file compiler: a program is compiled whole)` |
| 19 | `Tail is X, length should be 1` |
| 17 | `The function DEFMETHOD is undefined` |
| 17 | `compile-file-pathname is not supported (no file compiler: nothing names its output)` |
| 15 | `The function DEFCLASS is undefined` |
| 14 | `The function DISASSEMBLE is undefined` |
| 14 | `X: no package named X` |
| 14 | `X: there is no class named X` |
| 13 | `No applicable method: X on X` |
| 13 | `The function DEFTYPE is undefined` |
| 13 | `ended the run: wasm trap: cast failure` |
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
| 8 | `<: The value X is not of type X` |
| 8 | `Can't get random element of type X` |
| 8 | `The function DEFSTRUCT is undefined` |
| 8 | `The function MAKE-STRUCT-TEST-31 is undefined` |
| 8 | `The function MAKE-STRUCT-TEST-66 is undefined` |
| 8 | `X: The value #<function X is not of type X` |
| 8 | `end of file` |
| 8 | `format: not enough arguments for directive ~v` |
| 7 | `The function CL-TEST::SBT-09-A is undefined` |
| 7 | `The function MAKE-SBT-16 is undefined` |
| 7 | `X: The value #<lambda> is not of type X` |
| 7 | `X: unknown class X` |

## Top-level forms lost

One row per top-level form of a chapter's own files; a lost form costs every test it would have defined.

| forms | reason |
|---:|---|
| 50 | `The variable *METHODS* is unbound` |
| 50 | `refused: X cannot redefine the standard operator X` |
| 27 | `The variable *UNIVERSE* is unbound` |
| 26 | `refused: X: unknown specializer X (a class must be defined by defclass before the method)` |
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

