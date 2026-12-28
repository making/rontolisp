# The program's own dead definitions stay in the module

Difficulty: High

`LibraryDefunPruner` drops no definition of the program itself: what a dead one says -- an error, a warning,
a refusal where the form stands -- only compiling it tells (`.kb/library-defun-pruning.md`, Part 3). The gates
of the front end and the backends read it too, so the module carries what a dead function names.

Measured 2026-12-27, raw / `gzip -9`:

| program | they stay | dropped as a system's are |
| --- | --- | --- |
| deep-learning ch05 `train-neuralnet` | 131,312 / 48,118 | 109,116 / 41,558 |
| ch06 `batch-norm-gradient-check` | 103,257 / 37,091 | 86,737 / 32,720 |
| ch07 `gradient-check` | 124,357 / 46,037 | 95,696 / 34,765 |
| ch08 `train-deepnet` | 168,844 / 57,071 | 143,966 / 52,447 |
| P1, `(defun dead (x) (load x))` beside a `funcall` | 229,117 / 112,496 | 600 / 464 |
| `--no-wasi --optimize=size`, `(defun dead (s) (eval (read-from-string s)))`, `(print (vector 1 2 3))` | 153,855 / 92,608 | 4,151 / 2,216 |

The Workers and `java/spring-di` are the same bytes either way.

The last two on 2026-12-28, now that `_eval` goes where nothing reached evaluates: `(defun nobody (x) (load x))
(defun h (x) x (* x 10)) (print (funcall (car (list 'h)) 3))` 196,220 / 99,975 (1,038 / 691 without NOBODY), the
`--no-wasi` one 130,229 / 83,323 (4,138 / 2,204 without DEAD). What is left there is the printer the front end's gates
bring in for the dead form.

## Plan

1. Compile what is dead for what it says and ship the module without it. Two ways, each to be measured on
   ch08 and the ci-spec cases for compile time: a second compile of the live forms alone, where the pass finds
   something dead; or a mark the gates skip and the backend compiles into nothing.
2. What reachability by name misses stays live: a `defmethod` that refuses, or on a class nothing defines; a
   method on what the metaobject runtime calls (`MetaobjectGenerics`); a function a package walk can
   call; what a front end makes for a splice behind the pass (`C%E-NEW`, `C%E-PARTS`); and all of them where a
   live form makes a name (`eval`, `read`, `intern` of a computed string, an `:s-expr` boundary).
3. The tests that failed without it: `JvmLispCompilerTest`, `WasmLispCompilerIntegrationTest`,
   `StandardFunctionValueCompileTest`, `JvmAsyncCompilerTest`, `JvmFfiInteropCompilerTest`,
   `ClojureProjectNamespacesTest`, `ClojureWitBoundaryTest`, `RontoLispCliStreamsTest`; and the ci-spec cases
   with definitions, each compiled alone: as one program a live `read` keeps everything.
