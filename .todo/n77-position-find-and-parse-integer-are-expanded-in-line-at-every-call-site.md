# n77. `position`, `find` and `parse-integer` are expanded in line at every call site

Difficulty: Medium

Measured 2026-12-03 (wasmtime 51, the default level; a defun holding the one call,
`-Drontolisp.wasm.debug-func-sizes`; `sizes/scans.lisp` and `sizes/calls.lisp` of the k95
artefacts):

| call | wasm, B |
|---|---|
| `(position #\E text)` | 474 |
| `(position #\E text :start k)` | 359 |
| `(find #\E text)` | 558 |
| `(parse-integer text)` | 2,175 |
| `(parse-integer text :start k)` | 2,186 |
| `(count #\a text)` | 220 |
| `(remove x list)` | 161 |
| `(member x list)`, `(search a text)`, `(string= a b)`, `(reverse list)` | 74 to 83 |

Inside a larger function a `position` was 0.9 to 1.3 KB (`%java-format-to`,
`%java-double-string`), and on the JVM 2.8 KB of class a site (133 instructions for the
defun above, `parse-integer` 914). `WasmExprCompiler` compiles the three through
`LispMacroExpander.expandPosition` and its kin (`compileExpansion`): the scan of any
sequence, bounds and all, at each site, where `count`, `search` and `remove` are calls of
one function.

What it cost one library: `java.lisp` tested a format's flags by `position` at 19 sites and
read three numbers by `parse-integer`; with a helper for each, a program of one
`String.format` went 154,336 -> 122,295 B of wasm, the double conversions' move included
(`.kb/java-frontend.md`, "What k82 left"). The run-time libraries still hold: `clojure.lisp`
51 `position`, 36 `find` and 8 `parse-integer`; `uri.lisp` 7 and 3; `starlark.lisp` 4, 4 and
1; `http-server.lisp` 3 and 2; `java.lisp` 5 (a character's `indexOf` and its kin).

Leads:

- The expansion as a call of one function a shape (an item and a sequence; with `:start` /
  `:end`; `:from-end`), a `:test` or a `:key` staying in line, as `count` is. Measure the
  call against the scan in line on a loop over short strings (the three are used on tokens
  and flags), on the four backends, and the modules of the examples.
- Or the libraries alone: a helper where a site scans a string for a character
  (`%java-find-char` is `java.lisp`'s), which changes no backend and leaves a program's own
  `position` as it is. Which Clojure programs reach how many of the 95 sites is not measured.
- `%string-search` is no drop-in: it answers -1 for a miss and nil for "not decided" (any
  bound, on the interpreter).
