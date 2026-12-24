# Where the interpreter alone answers wrongly: `replace` of a string from a list, a local function's default form

Difficulty: Medium

About 25 tests of the ANSI suite (`ca06bd9`, 2026-12-25) pass compiled to wasm and the JVM and fail on the
interpreter. Each row probed against SBCL 2.2.9, which answers what the compiled program answers.

| form | interpreter | compiled | rows |
|---|---|---|---|
| `(replace (copy-seq "abcdef") '(#\x #\y #\z))`, or from a general vector | `simple-error`, "REPLACE expects a string" | `"xyzdef"` | `replace-string.6`/`.16` |
| `(block f (flet ((f (&optional (x (return-from f :good))) nil)) (f) :bad))`, `labels` and `&key` too: a default form runs inside the function's own block | `:BAD` | `:GOOD` | `flet.4`/`.4a`, `labels.4`/`.4a`/`.6` |
| `(read-from-string "12\\34x")`, `"1#||#2"`: an escape inside a token that begins like a number | the backslash and the bars stay in the name | the symbols `1234X`, `1##2` | `read-symbol.19`/`.20`/`.25`, `syntax.sharp-bar.2` |
| `(labels ((f () x)) (declare (special x)) (f))`, `(symbol-macrolet () (declare (special x)) x)` | the lexical `x` | the special one | `labels.47`, `symbol-macrolet.8` |
| `(handler-case (error "x") (error (*c*) (declare (special *c*)) (f)))` | `*c*` is not bound for `f` | bound | `handler-case.11` |
| `(compile nil '(lambda (a) (f a)))` with a compiler macro on `f` | the macro's function runs at the call | when compiled | `define-compiler-macro.1`/`.2`/`.7` |
| `(fboundp 'declare)` | `T`, and `symbol-function` of it signals | `NIL` | `function.4`, `functionp.4` |

`make-symbol.6` and `copy-symbol.4`/`.5` (an uninterned symbol made twice is `eq`) differ by luck: every
backend has it, `.todo/156`.

On every backend, and worse compiled: **`(logbitp (ash 1 70) 5)`, an index past a fixnum, ends a wasm
program** (`unreachable`, no condition), and is a `type-error` on the JVM and the interpreter; SBCL answers
the sign (`logbitp.3`/`.4` on the interpreter).

Tests: one ci-spec case with the rows' forms; it fails on the interpreter leg only, but for `logbitp`.
