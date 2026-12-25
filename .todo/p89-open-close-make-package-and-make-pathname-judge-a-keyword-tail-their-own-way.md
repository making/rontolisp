# `open`, `close`, `make-package` and `make-pathname` judge a keyword tail their own way

Difficulty: Low

An unknown keyword is a `program-error`, and `:allow-other-keys t` admits it (CLHS 3.4.1.4.1). Every operator with a
`macro/BuiltinKeywords` row answers so (`.kb/error-handling.md`, "Argument-shape errors"); these four read their tail
themselves. Against SBCL 2.2.9, 2026-12-25; the interpreter, the JVM and wasm-GC agree unless said:

| form | here | SBCL |
|---|---|---|
| `(open p :junk 1)`, `with-open-file` | `simple-error` | `program-error` |
| `(open p :allow-other-keys t :junk 1)`, `with-open-file` | `simple-error` | opens |
| `(close s :allow-other-keys t :junk 1)`, `(close s :abort nil :abort t)` | `program-error`: 1 or 3 arguments | closes |
| `(make-package n :allow-other-keys t :junk 1)` | interpreter: `program-error` | the package |
| `(make-pathname :name "a" :junk 1)`, `(make-pathname :name)` | a pathname | `program-error` |

Plan:

1. The rows in ci-spec `builtin-function-values-check-their-keyword-tails`, failing first.
2. A `BuiltinKeywords` row each. `make-package`: the interpreter's built-in asks `requireBuiltinKeywords`. `open`: the
   refusals of `OpenModes`, `lowerRuntimeOpenOptions` and `checkOpenPlistKeys`. `close`: `BuiltinCallArity`,
   `NativeCallShapes`, `ShadowedBuiltins` and `WasmSocketsRewrite` each match a call of three arguments.
3. `make-pathname`: a literal tail is judged at compile time and costs nothing.

Exit: the table answers as SBCL on the four backends; a program with good literal tails is byte-identical.
