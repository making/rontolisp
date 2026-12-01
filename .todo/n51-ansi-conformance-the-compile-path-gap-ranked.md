# n51. ANSI conformance: the compile-path gap (wasm and JVM), ranked

Difficulty: Medium

The READING of `ansi-test/results/wasm.md` and `jvm.md` (as `.todo/715` reads `interpreter.md`):
which compile-path gap is worth closing, in what order, and which todo owns it. Re-measure first
(`ANSI_BACKEND=wasm ansi-test/measure.sh`, about 21 minutes on 64 cores; `ANSI_BACKEND=jvm`, 25
minutes with 8 chapters at a time; `ansi-test/README.md`) and rank from `results/logs/*-wasm.log`,
`*-jvm.log` and the per-chapter `trace.log`, not from the report's reason table, which mixes
per-test and per-form rows (`.todo/739` section 4).

## Baseline (2026-12-01, suite `ca06bd9`)

wasm-GC 16,210 / 21,569 (75.2%) against the interpreter's 18,768 / 21,782 (86.2%): 2,558 tests
the interpreter passes and wasm does not. 194 tests refused by the compiler, 39 ended the run,
320 top-level forms lost. By chapter: structures 909, conditions 382, reader 338, cons 179,
objects 155, packages 147, sequences 88, arrays 77; the rest under 50 each.

## The causes, largest first (test counts from the logs)

1. **Definitions made by run-time `eval`.** The suite's aux macros define through `eval`:
   `defstruct-with-tests` (`(eval '(defstruct ...))`), `define-condition-with-tests`, the
   `objects` generators (`defclass`/`defgeneric`/`defmethod`), and loops that `eval` a
   `deftest` (cons, arrays, reader). The compiled `_eval` defines none of these
   (`doc/en/guides/eval-limitations.md`): 922 `undefined function` errors in structures alone,
   220 `there is no class named`, 296 `The function DEFGENERIC/DEFCLASS/... is undefined`, and
   the tests of 8 lost `eval`-a-`deftest` forms (132 cons tests, 66 arrays tests). Most of the
   gap; deciding whether `_eval` should define structures, conditions and classes is the
   first question.
2. **`signals-error` evaluates its form through `_eval`** (`*compile-tests*` is nil in
   `rt-shim.lisp`, so the macro expands to `(eval ',form)`). A check `_eval`'s apply does not
   make shows as `got (NIL ...) want (T)`: `(make-list 5 :bad t)` signals nothing (cons 37,
   sequences 71 of that shape).
3. **The compiled run-time reader** (reader chapter): `#x`/`#o`/`#b` digit checks, `#+`/`#-`
   ("not supported by the compiled runtime reader"), array rank, `#S`.
4. **Packages made at run time**: `DEFPACKAGE is only supported as a literal top-level form`,
   `No such package` (packages 147).
5. **Compile refusals where the interpreter signals at run time**: `Cannot find variable for
   closure: X` (a free variable a test reads; 57), `make-list` keywords beyond
   `:initial-element`, `setf` of `mask-field`, `with-simple-restart`/`restart-case` clause
   shapes. Each refuses the whole program, so one such form costs a user's entire build.
6. **Compiler crashes**: `Index 2 out of bounds for length 2` (`(trace (setf f))`),
   `Cannot compile symbol: %CAM-GF-01--m0` (long-form `define-method-combination`, 175 of
   the objects chapter's 475 compiles).
7. **Raw traps** (38 `cast failure`, 1 `unreachable`): `vector-push-extend.26`/`.30`
   (displaced `(unsigned-byte n)` vectors), `logical-pathname.error.4`-`.7`, `describe.5`,
   17 in printer. **Stalls** (13): `print.double-float.3`/`.4` and others in printer, reader,
   symbols, packages, hash-tables -- slow or looping where the interpreter finishes.
8. **A `defparameter` nested in a form, whose init signals**, leaves the variable NIL on the
   JVM and wasm and unbound on the interpreter (probe: `(handler-case (defparameter *a*
   (error "boom")) (error () nil))` then read `*a*`). A cross-backend divergence.

## The JVM: the same gap (2026-12-01, suite `ca06bd9`)

JVM 16,228 / 21,574 (75.2%): 2,540 below the interpreter, the same chapters in the same order
(structures 909, conditions 382, reader 339, cons 179, objects 155, packages 147). A diff of test
names against a fresh interpreter run of every chapter (18,764 pass, within 4 of the checked-in
report) puts the 2,605 tests the interpreter passes and the JVM does not into the causes above:
1,242 definitions made by run-time `eval` (cause 1), 315 `signals-error` through `_eval` (2), 291
lost forms (1, the `eval`-a-`deftest` loops), 235 reader-chapter errors and wrong values (3), 76
refused (5; `Cannot capture variable: X` is the JVM's spelling of `Cannot find variable for
closure`), 62 packages (4). Both backends share the frontend and the `_eval` runtime, so one fix
moves both; measure it on both.

What differs: 2 tests end the run, not 39 -- a Java exception in a test is mostly the shim's
`handler-case`'s (an `error`; probed with a `StackOverflowError`), where wasm traps. The two that do:
`make-string.error.4` (`(eval '(make-string 10 :initial-element))` throws a raw
`NullPointerException` past `handler-case`; wasm traps on the same form) and `throw-error` (a
`throw` to no catch is not a `control-error`; the interpreter errors too). 9 stalls; 4 finish on the
interpreter (`print.integers.random.1`, `gentemp.1`/`.2`/`.6`).

Each fix is its own todo; this item owns the ordering. Measure an effect as a diff of
passing test NAMES before and after, per `.todo/715` "How to count".
