# A direct call of an internal operator fails the whole compile

Difficulty: Medium

Some `%` operators compile only where the expansions that emit them also turn on the run time
they need. A direct `cl::` call at a count the operator takes fails the whole compile, with no
position:

- `(cl::%read-from-string-end "1 2")` on the JVM: `the generated class calls own methods it does
  not declare: [_readFromString ...]` (the reader gate in `JvmLispCompiler` scans for
  `read`/`read-from-string`/`load`, not this name).
- `(cl::%setf-function-symbol 'foo)` on wasm: `no layout was baked for instance type
  %class-PACKAGE-ERROR` (`LispMacroExpander.PACKAGE_ERROR_SITES` lacks the name, while
  `usesIntern` counts it).

Measured 2026-12-06 with counts 0..6 of the 217 interpreter-native internals: these two are the
ones left after the arity table (`compiler/InternalCallShapes`); the count is not what decides.

## Plan

- Find every such gate miss (a probe compiling each internal at each admitted count, nil
  arguments, on JVM, wasm and component, listing failures without a position).
- Widen the gate to the name, or refuse at the call's position; check a program without the
  call compiles byte-identically.
- Pin in `BuiltinCallArityCompileTest` (it compiles every admitted count; make a positionless
  failure of a single call reachable there).
