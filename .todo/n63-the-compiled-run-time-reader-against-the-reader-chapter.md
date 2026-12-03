# n63. The compiled run-time reader against the ANSI reader chapter

Difficulty: Medium

`read-from-string` and `read` in a compiled program go through the emitted run-time readers (JVM
`JvmReadRuntimeBuilder`, wasm `WasmReadRuntimeBuilder`), not the frontend's `LispReader`.
`*read-suppress*`, `#x`/`#o`/`#b`/`#nR` rationals, `#n*`, dot-only and comma tokens, `#<`/`#)`/`# `
and the typed conditions with a stream are done (`.kb/read-load-streams.md`): the `reader` chapter
went JVM 217 -> 432, wasm 218 -> 433 passing (2026-12-03, suite `ca06bd9`). What the interpreter
passes and the backends do not, 130 JVM / 129 wasm, by shape:

| shape | tests |
|---|---:|
| `set-syntax-from-char` traits built by an `eval`ed user macro (`.todo/384`, not this item) | 80 |
| `#+`/`#-` in the one-argument `read-from-string` ("not supported by the compiled runtime reader") | 16 |
| `read-symbol.9`-`.10`, `.16`-`.18`, `syntax.escaped.1`-`.5`: a token's escapes and case; JVM `index out of bounds` | 11 |
| `#C(re im)` (no arm: `#C` reads as a symbol) | 6 |
| `#n=`/`#n#` labels | 5 |
| `#.` (`*read-eval*` true: SBCL evaluates) | 2 |
| `#\U+0001` character names | 2 |
| `#nA` contents `(typep v 'simple-array)` | 2 |
| `#:a:b` is a `reader-error` | 1 |
| non-standard readtable (`set-syntax-from-char.*`, `make-dispatch-macro-character.1`, `.todo/h77`) | 4 |

Lost forms (wasm only): `read-symbol.11`-`.13` and `syntax.lsp` forms 669-673 trap with `out of bounds
array access`. Cause found: a token `\"` (an escaped double quote) reads as an empty STRING on wasm,
and traps where the program can read under a package (`%read-home`); on the JVM it reads as a value
that prints `|"|` but is no symbol (`symbol-name` refuses it). The interpreter reads the symbol.

A route for `#+`/`#-`, labels and `#.` that keeps the hand-written readers small: the reader records a
"needs the Lisp scanner" failure and the call site's lowering hands the text to a prelude defun; a
splice of the whole `%rd-*` scanner into every reading program is about +60 KB (measured for
`%read-suppressed`), so select it by a surface fact. Each shape is one contract on the interpreter, JVM,
P1 and component (ci-spec first); the readers' sizes measured, a program that does not read at run
time byte-identical.
