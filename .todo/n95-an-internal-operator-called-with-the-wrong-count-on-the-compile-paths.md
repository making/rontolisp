# An internal operator called with the wrong count on the compile paths

Difficulty: Medium

A direct call of an implementation-internal `%` operator with too few arguments now fails
the JVM and wasm compiles with `%REMF-TAIL expects more arguments, got 1`
(`compiler/InternalOperatorCalls`). Two gaps remain:

- The message names no expected count. The interpreter's `requireArgCount` says
  `%REMF-TAIL expects 2 arguments, got 1`.
- A call with too many arguments compiles, and the lowering drops the extra ones
  silently. The interpreter signals a program error.

Measured 2026-12-06: 83 of 666 internal names, called as `cl::` with 0 and with 6
arguments, crashed JVM or wasm with an index exception. About 30 internal operators
accept any count in the interpreter, so their arity is not one table row each.

## Plan

- Decide one arity source shared by the interpreter and both compilers for the internal
  operators (`compiler/NativeCallShapes` excludes them today), or record why the
  compile paths keep a weaker check.
- Pin both directions (too few, too many) in `NativeCallArityCompileTest`.
