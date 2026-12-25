# Generic functions: types that are no class here, and method changes that take no effect

Difficulty: Medium

Measured 2026-12-25 against SBCL 2.2.9, the interpreter, the JVM and wasm alike unless a row says otherwise.

| what | here | SBCL |
| --- | --- | --- |
| methods on `integer` and then `fixnum`, the second calls `call-next-method`, `(n 1)` | the `integer` method alone (right with `fixnum` written first) | `fixnum`, then `integer` |
| the same with `vector` and `simple-vector` | the `vector` method alone | `simple-vector`, then `vector` |
| the same with `float` and `double-float`, `(n 1d0)`, in either order | `call-next-method: no next method` | `double-float`, then `float` |
| `compute-applicable-methods`, `find-method` on a generic with a `fixnum` method | `simple-error`: `FIND-CLASS: there is no class named FIXNUM` | the method |
| `remove-method`, `add-method` on a generic with a short-form or a long-form method combination | no effect, silently | the method leaves or joins |
| `(add-method #'g made)` where the program names neither `ensure-generic-function`, `find-method` nor `compute-applicable-methods` | JVM, wasm: an error that asks for `ensure-generic-function` | adds it |
| `(make-instance 'standard-method ...)` ahead of any protocol operator | interpreter: the program ends (`generic functions and methods are not run-time objects here`) | an instance |
| the value of `defgeneric` | the name | the generic function (ANSI `add-method.*`, `remove-method.*` rows bind it) |

Causes, where known: `LispMacroExpander.builtInTypeRanks` gives a type and its subtype one rank, so the order written
decides (`fixnum` has the default, `simple-vector` that of `vector`); the run-time arm of a dispatcher (`dynamicArm`)
exists for the standard combination only.

Plan:

1. Failing rows in ci-spec `generic-function-protocol`, the type specializers in a case of their own.
2. A type specializer below another built-in one ranks ahead of it and has the other's method as its next one.
3. A combination's dispatcher takes run-time methods as the standard one does, or `add-method` and `remove-method`
   signal there.
4. The last three rows, each with its size cost: a program outside the protocol stays byte-identical.
