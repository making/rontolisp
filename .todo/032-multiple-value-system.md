# Multiple value system: what is left

Difficulty: Medium

**Status (2026-12-24):** `values`, its consumers, `(setf (values ...) ...)` and the operators that
answer several values work on the interpreter, the JVM, Preview 1 and the component, line for line
with SBCL 2.2.9 (`.kb/multiple-values.md`). A `values` in a non-tail position leaks nothing,
`#'values` answers every argument, and a built-in's function value takes the arguments the call takes.

## Remaining

- **`--no-gc`** — a consumer whose producer is a literal `(values ...)` or a floor-family call works;
  one over a user function that answers several values is refused with an internal name
  (`--no-gc: setq target '%MV-SPILL' in function 'F' is not a parameter, a let binding or a global
  variable`). The scalar backend has no reference globals to carry a list of extra values; typed
  scalar globals, or a multi-value wasm result, would. The least worth doing is a message that names
  the operator.
- The operators that still answer their primary value only:
  `[[214-cl-builtins-with-secondary-values-that-we-return-single-valued]]`.

### Related

- `[[031-lambda-list-extensions]]` (`&whole` + multiple values is a common pattern)
