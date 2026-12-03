# n63. The compiled run-time reader against the ANSI reader chapter

Difficulty: Medium

`read-from-string` and `read` in a compiled program go through the emitted run-time readers (JVM
`JvmReadRuntimeBuilder`, wasm `WasmReadRuntimeBuilder`), not the frontend's `LispReader`. The ANSI
`reader` chapter is where they part from the interpreter: 254 tests on wasm and 259 on the JVM
that the interpreter passes, plus 84 tests lost with their forms on wasm (measured 2026-12-02,
suite `ca06bd9`, a diff of passing names; `.todo/715`, "The compile paths"). By shape, wasm (the
JVM within a few):

| shape | tests |
|---|---:|
| `*read-suppress*` not honored (`read-suppress.*`: `#c`, `#*`, `#(`, `#r`, `#:`, `#p`, `#'`, `#b`/`#o`/`#x`, `#s`, `#a`, ...) | 155 |
| `#x`/`#o`/`#b` digit checks (`Invalid digits after #x/#o/#b` where a valid rational is read; wasm 26, JVM 10) | 26 |
| `#+`/`#-` ("not supported by the compiled runtime reader") | 16 |
| `#nA` rank (`Invalid array rank`) and nested contents | 19 |
| `#n=`/`#n#` labels | 9 |
| `#.` | 6 |
| `#*` with a length (`#10*01`), its errors; `simple-bit-vector-p` of the result | ~20 |
| `#S` of a structure (`not a defined structure type`) | 5 |
| a token's escapes and case (`read-symbol.9`-`.18`), `set-syntax-from-char`, `make-dispatch-macro-character` | ~15 |
| `reader-error` not signalled for `#'`/`#(` errors (`stream-error-stream` NIL) | 7 |

Lost forms (wasm only): `def-syntax-test read-symbol.11`-`.13` and `syntax.lsp` forms 669-673 trap
with `out of bounds array access` (reading `\c` for every standard character); they are
`def-syntax-test`s, which the driver does not recognize as tests, so each costs a form.

Owner boundaries: a non-standard `*readtable*` is `.todo/h77` item 1; `#S` of a structure a form built at
run time defines needs a run-time `defstruct` (a literal one is compiled ahead: `.kb/eval-runtime.md`,
"Literal forms compiled ahead"). The rest is this item. Each shape is one contract on the
interpreter, JVM, P1 and component (ci-spec first); the readers' sizes measured, a program that
does not read at run time byte-identical.
