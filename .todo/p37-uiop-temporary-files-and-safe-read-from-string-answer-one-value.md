# `uiop` temporary files and `safe-read-from-string` answer the primary value only

Difficulty: Low

Measured 2026-12-25 against SBCL 2.2.9 with uiop 3.3.1. Every other `uiop:with-...` macro answers all the
values of its body on the interpreter and the compile paths.

| form | SBCL | ours |
| --- | --- | --- |
| `(uiop:with-temporary-file (:pathname p) (floor 7 2))`, with `:stream` too | 3, 1 | 3 |
| `(uiop:safe-read-from-string "(1 2) 3")` | (1 2), 6 | (1 2) |
| `(uiop:safe-read-from-string "xx (1 2) 3" :start 3)`, with `:end 8` | (1 2), 9 and 8 | (1 2) |
| `(uiop:safe-read-from-string "1 b")`, with `:preserve-whitespace t` | 1, 2 and 1 | 1 |
| `(uiop:safe-read-from-string "" :eof-error-p nil :eof-value :e)` | :E, 0 | :E |

## Plan

- `safe-read-from-string` (`uiop-stream.lisp`): `read-from-string` with arguments is the prelude's
  `%read-from-string-full`, with every keyword and both values, so the body can be one call of it. The
  notes there and in `.kb/uiop.md` that the compile paths take one argument are out of date.
- `call-with-temporary-file` keeps the thunk's answer in one variable across its `with-open-file`. Three
  bodies that hand every value on answer as SBCL does, and each is larger. Preview 1, raw / gzip -9, of a
  program whose body answers one value, 475,390 / 123,324 today:
  - a second `with-open-file` for a thunk that takes the pathname alone: 475,865 / 123,369;
  - one `open`, closed and deleted by one cleanup: 475,693 / 123,333 (JVM 668,025 -> 669,521);
  - the same with the cleanup in a `flet`: 476,138 / 123,486.

  `close` compiles in line at every site; one out of line may pay for the values. The clack Worker does
  not carry the function.
- With it, `LispMacroExpander.uiopMacroExpansion` no longer needs to leave `with-temporary-file` out, which
  spares a body the bytes of values nobody could read.
