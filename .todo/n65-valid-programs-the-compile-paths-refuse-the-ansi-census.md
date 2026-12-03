# n65. Valid programs the compile paths refuse: the ANSI census

Difficulty: Medium

A refusal costs a user the whole build, where the interpreter runs the program and at worst
signals at run time. The ANSI suite's compile runs (`.todo/715`, "The compile paths"; 2026-12-02,
suite `ca06bd9`) list the refusals a valid program meets. Counts are refused TESTS (`REFUSED`
lines; 194 on wasm, 195 on the JVM) and lost FORMS (`%%%COMPILE`), wasm / JVM. Per family the
fix is a compiler bug fix or a general case compiled to a run-time call, each pinned on all four
backends.

## Compiler crashes (an internal error reported as a refusal)

| shape | tests | forms |
|---|---:|---:|
| `Cannot find variable for closure: X` (JVM: `Cannot capture variable: X`): a `defmacro` in a test body (`defmacro.1`-`.19`), nested `prog`s with the same tag (`prog.10`), `handler-case` `:no-error` with several variables (`.22`/`.26`/`.29`), `do-all-symbols`, `with-condition-restarts.1`, `trace` of a generic; a free variable only a file loaded at run time defines (`make-load-form-order`'s `*a*`) | 54 / 54 | 14 / 14 |
| `(defparameter *m* (defmethod g ...))`: `Cannot compile symbol: %G--m0`; it names no position, so the driver bisects (118 of `objects`' compiles). The interpreter is wrong too (`defmethod` answers the name: `%OBJ-REF expects an instance, got G`); SBCL 2.2.9 `(2 NIL)` for `(list (g 1) (method-qualifiers *m*))` | -- | 13 / 13 |
| `trace`: `Index 2 out of bounds for length 2` (`(trace (setf f))`), `Cannot compile symbol: FUNCTION-TO-TRACE` | 9 / 9 | -- |
| `setf.1`: `Index 1 out of bounds for length 1` | 1 / 1 | -- |
| `Cannot compile symbol: DEFSETF.N-ACCESSOR`, `TIMES-5`, `*AUX-DIR*` | -- | 5 / 4 |
| JVM `operand-stack model: underflow` (`misc.143`, `.148`) | 0 / 2 | -- |
| `Cannot compile: #<function HANDLER-BIND.7-HANDLER-FN>` (a function object in a handler binding) | 1 / 1 | -- |
| a class object as a type specifier (`(typep x (find-class 'symbol))`, `etypecase`, `handler-case`) | 5 / 5 | -- |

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

Rank inside: the crashes first (a crash is never a decision), the `defmethod`-value crash before
the rest for what its bisection costs every `objects` measurement.
