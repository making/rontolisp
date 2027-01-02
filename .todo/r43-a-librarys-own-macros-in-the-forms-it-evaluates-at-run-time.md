# r43. A library's own macros in the forms it evaluates at run time (compiled output)

Difficulty: High

A compiled program's `eval` and `compile` expand the macros the program defines
(`.kb/eval-runtime.md`, "A macro of the program") and, since 2027-01-02, a spliced
library's macros a live library top-level form evaluates or compiles quoted data
spelling, plus the row table of `macroexpand`/`macroexpand-1` on a computed form and
the pruner's computed `find-symbol` of a literal package. Result on all four backends
(the interpreter already worked):

| library | status |
|---|---|
| fiveam | `(ql:quickload "fiveam")`, define/run a suite: passes on interpreter, JVM, P1, component (`register-test`'s `named-lambda` row) |
| cl-markup | `(defun render (tag text) (cl-markup:markup* (list tag text)))` prints `"<p>hi</p>"` on all four (`markup*`'s `eval` builds `(markup ...)`) |
| djula | `(print (djula:render-template* (djula:compile-string "Hello {{ name }}") nil :name "World"))` prints `"Hello World"` on JVM, P1 and component (arnesi walker's runtime `macroexpand-1`, core-macro rows `%EVAL-MX-ROW-*`, and `find-token-processor`'s computed `find-symbol` kept by the pruner) |
| petalisp | still stops: JVM compile succeeds but running the load-time doc example `(compute (lazy-sort #(1 3 7 5 0 6 4 9 8 2) #'<))` signals `petalisp.native-backend::evaluation-failure` after the macro rows are carried; earlier it failed before the first example. Not diagnosed further. Petalisp is AGPL-3.0 (not read). |

## What remains (2027-01-02)

1. Petalisp: diagnose the load-time example's `evaluation-failure` on JVM (it did not
   fail at the first example any more, so some rows now answer; check whether the
   backend's `compile` of kernels needs `macroexpand` answered for more operators or
   a pruned function). Same probe:
   `(ql:quickload "petalisp") (print (petalisp:compute (petalisp:lazy #'+ #(1 2 3) 1)))`.
2. Size, measured 2027-01-02 (final jar vs the first-lever jar): all 17 Worker rows of the
   size report identical (hello-clack, hello-ningle, httpbin included); 34 of 36 wasm-family
   rows identical; the two `zlib_java_*` rows differ because `origin/integration`
   914235b2f3 (o03 `Cold.java`) was merged, not from r43; `examples/asdf/clack-hello`,
   `str-demo`, the cloudflare-worker examples compiled without flags and `db/postgres-*`
   examples differ (~0.5-1.2% raw and gzip, or 5-7% raw smaller with gzip slightly
   larger) from the merged o03 data pack, not the computed lookup (postgres-hello
   identical with the rule off; the v1 jar predates the merge, so the example rows need a
   re-compare against a jar built at 914235b2f3/abe70c848d alone). cmp2 finished: 48
   SAME, 24 DIFF (2 zlib_java + 22 library examples), 29 SKIP (no artifact in v1).
3. A library macro used only by a library function the program does not keep is not
   carried; a `macroexpand-1` of a macro whose row is not in the table still signals.
   `when`/`unless`/`cond`/`and`/`or`/`lambda`/`setf` rows answer the interpreter's
   single-step expansions on all compiled backends; other core macros (`do*`,
   `dolist`, ...) answer the `%EVAL-ROW-*` expansions, which can differ in spelling
   from the interpreter's own single-step expansion (same semantics, 4 compiled
   backends agree).

## Plan (original)

1. Measure what the quoted data of a LIVE library function names, after `LibraryDefunPruner` has run:
   a macro is carried only where a function that stays evaluates or compiles data that spells it. The
   trap recorded in `.kb/eval-runtime.md` is the other way round: selecting by every quoted symbol of
   every spliced library made 10 example programs grow.
2. Carry those as `MacroRow`s, to the same fixpoint the program's own rows have.
3. A form built by a function the walk cannot read (`(list 'named-lambda ...)` in a helper) is found
   by the spelling in that helper's quoted data, as the program's own is.

No program of the size report may grow: none of them evaluates a form that names a library's macro.
Check `hello-clack` (clack's `eval` keeps every defun in a cell), `hello-ningle`, the `httpbin` Worker.

Test first: ci-spec `eval-and-compile-run-the-macros-of-the-program` has the program's half; a
library's half needs a spliced system (`AsdfLibraryE2eSupport`, a small tree with one macro and one
function that evaluates a call of it), or the existing FiveAM probe below.

Probe: `(ql:quickload "fiveam")`, `(def-suite s) (in-suite s) (test add (is (= 3 (+ 1 2))))`,
`(run! 's)`.
