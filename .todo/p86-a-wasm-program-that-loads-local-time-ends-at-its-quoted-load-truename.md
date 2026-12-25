# A wasm program that loads local-time ends at its quoted `*load-truename*`
Difficulty: Medium
## Measured (2026-12-25, `b3ac65c7f`)
- `ExamplesE2eTest` with `-Drontolisp.examples.only=hello-ningle/check` fails its wasm run, exit 134:
  `Unhandled condition: The value *LOAD-TRUENAME* is not of type (OR STRING PATHNAME SYNONYM-STREAM
  FILE-STREAM)`. The interpreter and the JVM leg pass. The same program compiled before the merge of
  `5391a4f1c` (a symbol is no pathname designator) runs to its end.
- local-time's `*default-timezone-repository-path*` tries the system's directory, then
  `(let ((path #.(or *compile-file-truename* '*load-truename*))) (when path (try (merge-pathnames "../"
  path))))`. The compile-file pair reads nil on every path (`.kb/asdf.md`), so `path` is the symbol. Under
  `wasmtime run --dir .` the first directory is not there, the second arm runs, and its
  `merge-pathnames` stands outside local-time's `ignore-errors`.
- SBCL signals for that call too, and never reaches it: `compile-file` binds `*compile-file-truename*`.
- Any wasm program that loads local-time and does not preopen the library's directory is concerned
  (httpbin-ningle and the mito programs were not run).
## Plan
- Bind the compile-file pair at read time (`#.`) to the file a compile reads, as `compile-file` does, and
  revisit the three reasons `.kb/asdf.md` gives for nil; `(or *compile-file-pathname* *load-truename*)`
  has to answer the same file.
- Decide what the interpreter's `load` answers: SBCL's `load` of a source file leaves the pair nil.
## Acceptance
- The hello-ningle and httpbin-ningle examples pass on wasm; a symbol stays a type-error as a designator.
