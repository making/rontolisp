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

## 2026-12-27: implemented on todo/q22, measured, not pushed

Steps 1 and 2 are done in the local branch `todo/q22` (unpushed: every Worker grew). All four backends
agree, checked by CLI probes of the fixture rows (interpreter, JVM, wasm default / `--optimize=size` /
`--simd` / `--component` print byte-identical output; a program without a catching form traps on wasm
outside EH mode as before, and interpreter/JVM signal the type-error). Fixture methods of
`LispEvaluatorTest`, `JvmLispCompilerTest` and `WasmLispCompilerIntegrationTest` pass (3 tests).
`CiSpecE2eTest` ran on the before binary: the new rows fail on INTERPRETER, INTERPRETER --simd, JVM,
JVM --simd and both wasm legs (trap); not yet re-run with a fixed native binary.

Answers: nil is none given (as omitted; SBCL 2.2.9 compiled with a LITERAL nil argument answers its
type-error, with a variable holding nil it pushes); a symbol / 0 / -1 is `VECTOR-PUSH-EXTEND`'s
type-error, datum the value, expected `(OR NULL (INTEGER 1))`, with room or full, after the vector check
and before the character check (SBCL's order). Interpreter `Environment.extensionArgument`; JVM
`_vectorPushExtend` at entry; wasm `_vec_push`; `BuiltinFunctionWrappers.vectorPushExtendWrapper` passes
`c` as it stands; `neverNil` and the vector substitution in `compilePush` are gone; the growth `select`
is gone. ci-spec rows, `FillPointerVectorFixture` rows, doc/{en,ja} and `.kb` updated.

Premise overturned: step 3 assumed hello-clack / hello-ningle / spring-di pass no extension. The check
in `_vec_push` is behind the null and sentinel tests, but these modules keep the dynamic
`#'vector-push-extend` wrapper (a dead library defun spelling `read`/`eval` makes `anyNameResolvable`
true and every wrapper stays), and its `c` is any value, so the type-test fold keeps the check.
`--optimize=size`, raw / gzip -9, before -> after: hello-clack 343,648 / 174,641 -> 343,691 / 174,656
(+43 / +15), hello-ningle 714,228 / 348,017 -> 714,325 / 348,107 (+97 / +90), httpbin 74,022 / 38,287 ->
74,040 / 38,268 (+18 / -19), spring-di 1,040,077 / 626,728 -> 1,040,137 / 626,896 (+60 / +168). Without
such a wrapper the check folds: `(vector-push-extend 1 v)` at `--optimize=size` 5,177 B both. (A one-push
program plus a dead defun spelling `read`/`eval`: 5,177 -> 340,503 B before, +37 B with the check.)

## Revised plan

1. Let the dynamic gate see the LIVE producers of unresolvable names (today a dead library defun's `read`
   / `eval` keeps every wrapper). If the four then drop the `#'vector-push-extend` wrapper, the check in
   `_vec_push` folds and their bytes stay, or fall. That gate is a size lever of its own -- its own Todo
   if larger than this one.
2. Otherwise look for ~45 B cheaper in the check: most of it is the fail path's `(OR NULL (INTEGER 1))`
   build (3 symbol lookups + 5 conses); a site-side check (only where the extension form is not nil or a
   positive literal) saves the two guard tests, not the build.
3. If neither fits, ask the orchestrator whether these deltas are acceptable for the fix (spring-di's gzip
   +168 is the worst). Do not push while any of the four grows raw or gzip.
