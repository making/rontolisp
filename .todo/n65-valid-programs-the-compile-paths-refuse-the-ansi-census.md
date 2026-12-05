# n65. Valid programs the compile paths refuse: the ANSI census

Difficulty: Medium

A refusal costs a user the whole build, where the interpreter runs the program and at worst
signals at run time. The ANSI suite's compile runs (`.todo/715`, "The compile paths"; 2026-12-02,
suite `ca06bd9`) list the refusals a valid program meets. Counts are refused TESTS (`REFUSED`
lines; 194 on wasm, 195 on the JVM) and lost FORMS (`%%%COMPILE`), wasm / JVM. Per family the
fix is a compiler bug fix or a general case compiled to a run-time call, each pinned on all four
backends.

## Compiler crashes (an internal error reported as a refusal)

Closed 2026-12-03, each on all four backends with its pinning ci-spec case: the
`(defparameter *m* (defmethod g ...))` crash (a `defun` in a definer's initform had no global;
`defmethod` now answers its metaobject, `.kb/clos.md`), `handler-case` `:no-error` with several
variables, nested `prog`s with the same tag (a `prog`'s tags read as variables), `do-all-symbols`
in a closure (`.kb/core-representation.md`), `setf.1` (`(setf)`), the JVM `operand-stack model:
underflow` of `misc.143`/`.148` (`.kb/error-handling.md`). A class object as a type specifier
(`typep.9`-`.12` shapes) already answers on all four at `3d70e4fe3`.

Closed 2026-12-04: a free variable no form defines is a run-time `unbound-variable` with a
warning (`.kb/dynamic-special-variables.md`, "A read of a name nothing defines"), and a `defmacro`
below the top level registers at macro time (`.kb/defmacro-backquote.md`, the decision and its
cost). ANSI `environment` + `eval-and-compile`: refused 38 -> 6 on both backends.

Left, measured 2026-12-04 on those two chapters (the rest of the suite not re-measured):

| shape | tests |
|---|---:|
| `(trace (setf f))` reads as a one-argument `setf` (`setf: odd number of arguments`), `trace.5`/`.6`/`.8`; `trace` itself exists on no backend (`.todo/042`) | 3 |
| a macro-time evaluation reads a global the program sets at run time (`The variable *UNIVERSE* is unbound`), `macroexpand.3`, `macroexpand-1.3` | 2 |
| a function object in the source (`Cannot quote: #<function ...>`): `macro-function.7`, `handler-bind.9`'s `#.(symbol-function ...)`; a named global function could compile as `#'name` | 2 |
| `with-condition-restarts` exists on no backend (the interpreter included): a missing operator, `.todo/039` | 1 |
| re-measure the rest of the closure row (54 tests on 2026-12-02; `make-load-form-order`'s `*a*` should be gone) | ? |

## An operator compiled for a subset of its arguments

| shape | tests |
|---|---:|
| `make-list` keywords beyond `:initial-element` (`:allow-other-keys`) -- answers on the interpreter, wasm and the JVM as probed 2026-12-04; re-measure | 10 |
| `reduce` beyond `(reduce fn list [:initial-value v])` | 7 |
| `replace`, `fill`, `make-string` with non-literal keywords | 18 |
| `make-sequence`/`map` result types (`cons`, `null`, `simple-base-string`) | 5 |
| `setf` of `symbol-plist` (9), `mask-field` (4), `schar`/`char` of a non-variable place (2) | 15 |
| `provide` below the top level | 9 |
| `with-open-file` options beyond `:direction`/`:element-type` | 2 |
| `flet`/`labels` naming a function `nil`, `t` or a keyword (an error CLHS leaves to run time) | 6 |

Owned elsewhere: `loop`'s `being` destructuring and hash clauses (14 tests) `.todo/029`;
`restart-case`/`with-simple-restart` clause shapes `.todo/039`; `&whole` `.todo/031`; a long-form
method combination with arguments (`(:method-combination mc-long-02 ...)`, 16 `objects` forms)
`.kb/clos.md` "`define-method-combination`" residuals; a `defpackage` below the top level
`.todo/n64`. A `defstruct` below the top level named by a keyword, or with keyword slot names, is
compiled ahead (`.kb/eval-runtime.md`, "Literal forms compiled ahead").

Rank inside: re-measure every chapter first (the operator rows are from 2026-12-02 and some
have closed since), then the rows by size. A computed `eval` of a user macro form
(`` (eval `(m ...)) ``, `(mapcar #'eval '((m ...)))`, 19 `defmacro` tests) is `.todo/384`'s.
