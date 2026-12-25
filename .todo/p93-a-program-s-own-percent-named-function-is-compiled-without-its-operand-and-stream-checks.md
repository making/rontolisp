# A program's own `%`-named function is compiled without its operand and stream checks

Difficulty: Low

`StreamOperandChecks` and `OperandArgumentChecks` leave every top-level `defun` whose name starts with `%` alone, as
one of the bundled Lisp's. A program's or a library's own is skipped with them (`yason::%parse-array`,
`local-time::%construct-timestring`), and so is `%EVAL-AHEAD-id`, the function a literal lambda handed to `compile`
becomes. In `(defun %f (x) ...)`, or `(funcall (compile nil '(lambda (x) ...)) ..)`, 2026-12-25, wasmtime 51.0.0:

| form | interpreter, SBCL | JVM | wasm |
|---|---|---|---|
| `(princ 1 x)`, a closed stream | `stream-error` | `simple-error`, a null reference | **traps** |
| `(princ 1 x)`, `3` | `type-error` | prints `1` | prints `1` |
| `(symbol-name x)`, `3` | `type-error` | `"3"` | `"3"` |
| `(input-stream-p x)`, `3` | `type-error` | `NIL` | `NIL` |
| `(read-line x)`, `3` | `type-error` | `simple-error`, a null reference | `NIL` |
| `(write-string x)`, `(intern x)`, `(read-from-string x)`, `3` | `type-error` | `type-error`, datum and type `NIL` | **traps** |

## Plan

1. The rows in `WrongTypeArgumentFixture`, failing first.
2. Both passes ask one `ImplementationNames.isInternalDefun(form)` in the place of their own: a bare `%` name
   `ImplementationNames.contains` knows, or a `%` member of a package `PackageRegistry.isBuiltinPackageName` knows. Tried:
   every row is right on the four backends, and `WasmTreeShakerCorpusTest`, `JvmDeadMethodEliminationCorpusTest` and the
   stream tests of the three suites pass. `.kb/error-handling.md` states the skip twice.
3. **What decides it is a Worker's size.** Raw / gzip -9: hello-ningle 847,166 / 380,004 -> 847,321 / 379,960, from
   19 stream checks in five functions of `local-time` and one of `yason` and two symbol checks in `alexandria`.
   Byte-identical: httpbin, hello-clack, `ring-hello`, HelloServlet, `Hello.java`, word-frequency, `collatz.scm`,
   `evaluator.scm`'s class, `collections.clj`. Eleven of the checks read the variable `with-output-to-string` binds in
   `%construct-timestring`, which only writers take: a stream that cannot be closed yet needs no check, in any
   function, and that lever may pay for the rest.

`codegen/wasm/WasmAwaitNormalizer.isStrictCallHead` reads the `%` of a program's own function the same way (an
`await` among its arguments); not measured.
