# n27. WIT: `error-context` across a component

Difficulty: Medium

`error-context` parses, maps to `Rep.ERROR_CONTEXT_HANDLE` and crosses the interpreter, the
JVM and Preview 1 as an opaque handle; every component binding refuses a member reaching it
(`.kb/wit.md`, "`error-context` = an opaque handle"). Reason, measured 2026-11-28: wasmtime 51
refuses a component whose types name it unless run with `-W component-model-error-context=y`,
and so does `wasm-tools validate` 1.263 by default.

Start when a host runs it by default (re-measure first), or a WIT a user imports needs it.

- Encoding: the primitive valtype in the component type (`WitComponentTypeEncoder`,
  `WitComponentLevelTypes`), size 4 / align 4 / flat `i32` (`WitCanonicalAbi`), lowered and
  lifted as a stream's end is (`WasmComponentImportCompiler`); drop `errorContextGated`.
- The binding's built-ins, bound when the program names them: `error-context-debug-message`
  (`canon error-context.debug-message` with memory, realloc and UTF-8; the string lifted from
  its return area) and `error-context-drop` (`canon error-context.drop`). On the interpreter
  and the JVM, provider members of those names, as `<resource>-drop` is.
- A test: a provider component making one with `error-context.new`, composed, run under the
  flag.
- Java: a type in `rontolisp-java-api` (`doc/{en,ja}/java/wit.md`, "The types", "Where each
  type crosses", "Limitations"); Clojure (`ClojureWitLowering.unsupported`).
