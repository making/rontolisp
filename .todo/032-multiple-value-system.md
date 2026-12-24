# Multiple value system: what is left

Difficulty: Medium

**Status (2026-12-24):** `values`, its consumers, `(setf (values ...) ...)` and the operators that
answer several values work on the interpreter, the JVM, Preview 1 and the component, line for line
with SBCL 2.2.9 (`.kb/multiple-values.md`). A `values` in a non-tail position leaks nothing,
`#'values` answers every argument, and a built-in's function value takes the arguments the call takes.

## Remaining

- **`--no-gc`** — a consumer over a written `(values ...)` or a floor-family call works (measured
  against SBCL); one over any other form, a call of a user function above all, is refused, the
  message saying that a function answers one value there. The scalar backend has no reference globals
  to carry a list of extra values; typed scalar globals, or a multi-value wasm result, would.
  `nth-value` and `multiple-value-list` build a list and are refused too.
- The operators that still answer their primary value only:
  `[[214-cl-builtins-with-secondary-values-that-we-return-single-valued]]`.

### Related

- `[[031-lambda-list-extensions]]` (`&whole` + multiple values is a common pattern)
