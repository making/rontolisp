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

Left, re-read 2026-12-03:

| shape | tests | forms |
|---|---:|---:|
| a free variable no form defines is refused (`Cannot compile symbol`), where SBCL warns and signals `unbound-variable` when the read runs. This is what the `trace` rows are (`trace`/`untrace` exist on no backend, the interpreter included, `.todo/042`; their arguments read as variables, `(trace (setf f))` as a one-argument `setf`), and `make-load-form-order`'s `*a*`; probably `DEFSETF.N-ACCESSOR`, `TIMES-5`, `*AUX-DIR*` too (check). The fix: compile the read as the run-time `unbound-variable` signal with a warning, as an undefined function is; wasm must bake the class before `usedLayoutTags` (`readsUnboundGlobal`, `.kb/dynamic-special-variables.md`) | 9+ | 5 / 4 |
| a `defmacro` in a test body (`defmacro.1`-`.19`): a `defmacro` below the top level reaches the compilers as a call (`Cannot find variable for closure: X` from its lambda list). Its macro is used through a literal `eval` (compiled ahead with the compile-time macros) and `macroexpand-1`; `defmacro.3` closes over a run-time `let`, which a compile-time replay cannot. Decide: replay it into the macro-time evaluator and answer the name in place (compile-file would not), or lower it to the run-time `(setf macro-function)` path (`.kb/defmacro-backquote.md`) and teach the compiled `eval` to expand from `%macro-function-writes%` | 19 | -- |
| `with-condition-restarts` exists on no backend (the interpreter included): a missing operator, `.todo/039` | 1 | -- |
| `Cannot compile: #<function HANDLER-BIND.7-HANDLER-FN>`: `handler-bind.9`'s `#.(symbol-function ...)` puts a function object in the source; a named global function could compile as `#'name` | 1 | -- |
| re-measure the rest of the closure row (54 tests on 2026-12-02) after the above: `trace` of a generic, `with-condition-restarts.1` | ? | -- |

## An operator compiled for a subset of its arguments

| shape | tests |
|---|---:|
| `make-list` keywords beyond `:initial-element` (`:allow-other-keys`) | 10 |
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
`.todo/n64`; a `defstruct` below the top level named by a keyword, or with keyword slot names,
`.todo/n71`.

Rank inside: the free-variable refusal first (one general fix behind several rows), then the
`defmacro` decision, then the operator rows by size.
