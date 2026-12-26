# Compiler tests that chain the library passes by hand

Difficulty: Medium

`.kb/architecture.md` ("Package rules") has every test reach the front end through `CompileFrontendAccess` or
`JvmSourceCompiler`. 27 test classes of `codegen/jvm` and `codegen/wasm` still hand a backend a program of a chain of
their own (`LispPreludeLibrary.process`, `LinalgLibrary.process`, `LibraryDefunPruner.prune` ...). When a library
definition starts to call another library's, such a test fails, or prints a warning and passes, while the product is right:
`JvmGeomKernelCompilerTest` spliced no prelude and failed on `%PRINTED-TYPE-NAME` once `98c68e72d` put the type name
`print-unreadable-object` writes there. It and `HttpHandlerJvmTest` take the program from `CompileFrontendAccess.corpus`.

## Measured (2026-12-26)

- Lines that call a library's `process` or `prune`: `WasmLispCompilerIntegrationTest` 84, `JvmLispCompilerTest` 65,
  `WasmLispCompilerTest` 12, one to four in each of the other 24. The classes of `eval/` that call the pass they are the
  test of are not counted.
- A whole `./mvnw test` printed `warning: the function X is undefined` for library functions, by lines:
  `RONTOLISP:STRING-TO-OCTETS` and `RONTOLISP:OCTETS-TO-STRING` 25 each, `%STREAM-TARGET` 17, `STRING<` 10,
  `%MAKE-ARRAY-ET` 4, `RONTOLISP:THREADP` 4, `RONTOLISP:RANDOM-BYTES` 3. Which class prints which was not looked up.

## Plan

- The classes with one helper first: it becomes `CompileFrontendAccess.corpus(source, features, wasm, noWasi)`, or
  `compileCorpus` where the program hands `eval` a definition.
- An assertion on a size, on a method's presence or on a splice's position was written against the unpruned program: keep
  what it is about, not the number.
- The shared helpers compile inside `testsupport/UndefinedWarnings.forbid`, so that a copy that comes back fails.

## Exit

No class of `codegen/` calls a library's `process` or `prune` on the program it compiles, and a whole test run prints no
undefined-function warning about a library function but where the test is about that warning.
