# n63. The compiled run-time reader against the ANSI reader chapter

Difficulty: Medium

`read-from-string` and `read` in a compiled program go through the emitted run-time readers (JVM
`JvmReadRuntimeBuilder`, wasm `WasmReadRuntimeBuilder`), not the frontend's `LispReader`.
`*read-suppress*`, radix rationals, `#n*`, dot-only and comma tokens, `#<`/`#)`/`# `, typed
conditions with a stream, `#+`/`#-` in the one-argument `read-from-string` (prelude
`%read-guarded`), `cl-user` names starting with `"`, `#0A<datum>`, `#\U+hex` and `#:a:b` are done
(`.kb/read-load-streams.md`): the `reader` chapter went JVM 217 -> 461, wasm 218 -> 461 passing
(2026-12-03, suite `ca06bd9`). What the interpreter passes and the backends do not, 101 on the JVM and on
wasm, by shape:

| shape | tests |
|---|---:|
| `set-syntax-from-char` traits built by an `eval`ed user macro (`.todo/384`, not this item) | 80 |
| `#C(re im)` (no arm: `#C` reads as a symbol) | 6 |
| `#n=`/`#n#` labels (`syntax.sharp-circle.3` is `#12345=` read as an array rank) | 5 |
| `read-symbol.9`, `.9a`, `.9b`, `.10`: an uninterned name starting with `:` | 4 |
| `read-symbol.16`-`.18`, `make-dispatch-macro-character.1`: a non-standard readtable (`.todo/h77`) | 4 |
| `#.` (`*read-eval*` true: SBCL evaluates) | 2 |

- **Uninterned `:x`**: `(symbol-name (make-symbol ":x"))` is `"x"` on JVM and wasm (`":x"` on the
  interpreter): `symbol-name` is the princ display, which drops `#:` and then a keyword's colon. A
  printer fix, not a reader one; the reader already reads `#:|:x|` to that same symbol.
- **Labels and `#.`**: route them like the guards -- the reader records a failure and the call site
  hands the text to a prelude defun. Labels: the scanner (`%rd-sharp`) can rewrite `#n=`/`#n#` into
  placeholders the emitted reader reads, and a walk patches them (conses, vectors, arrays, structs;
  circular). `#.` needs `eval` at run time, so only where the program has the eval runtime.
- **`#C`**: the reader builds a complex only in a complex-capable program (`.kb/jvm-complex.md`); a
  recorded failure and a prelude `(complex re im)` keeps every other program as it is.

Each shape is one contract on the interpreter, JVM, P1 and component (ci-spec first); the readers'
sizes measured, a program that does not read at run time byte-identical.
