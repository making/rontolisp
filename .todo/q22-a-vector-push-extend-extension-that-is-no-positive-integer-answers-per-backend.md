# A `vector-push-extend` extension that is no positive integer answers per backend

Difficulty: Low

Probed 2026-12-26 against SBCL 2.2.9, a vector of two elements, `(vector-push-extend 7 v ext)`, `ext` a variable's
value. SBCL's type of it is `(or null (integer 1 ...))`.

| `ext` | SBCL | interpreter | JVM | wasm |
|---|---|---|---|---|
| `nil`, with room | pushes, as with none given | `VECTOR-PUSH-EXTEND` type-error, expected `integer` | pushes | pushes |
| `nil`, full | doubles, as with none given | the same type-error | an `error` with the host's null-pointer text | traps (cast failure), no handler sees it |
| a symbol, with room | type-error, datum the symbol | the same type-error | pushes | pushes |
| a symbol, full | the same | the same | a type-error that names no operator | traps |
| `0`, `-1` | type-error | pushes, as with none given | the same as the interpreter | the same |

## Where

- `ArrayGrowth.NO_EXTENSION` = 0 is "none given" on every backend (`.kb/adjustable-arrays.md`, "The growth policy of
  `vector-push-extend`"), so a 0 the program passed cannot be told from it where it is refused.
- wasm: `WasmArrayCompiler.compilePush` puts the vector in the place of a nil extension, `_vec_push`
  (`WasmBulkRuntimeBuilder.buildVectorPush`) unboxes the extension only where it grows. A null one is "none given" there
  already.
- JVM: `_vectorPushExtend` (`JvmArrayRuntimeBuilder`).
- The function values: `BuiltinFunctionWrappers.vectorPushExtendWrapper` passes 0 for a nil third argument.

## Plan

1. Decide `nil`: SBCL's answer (none given) is the one the standard's `extension` leaves open, and on wasm it is less
   code than today's (`compilePush` passes the null through, and `neverNil` goes).
2. Rows in ci-spec `string-stores-and-row-major-subscripts-name-the-operator`, with room and full: `nil`, a symbol, 0.
3. The check of a symbol on both compile paths. In EH mode on wasm it goes behind the test for null, so that a module
   that passes no extension keeps its bytes: hello-clack, hello-ningle and spring-di do not grow.
