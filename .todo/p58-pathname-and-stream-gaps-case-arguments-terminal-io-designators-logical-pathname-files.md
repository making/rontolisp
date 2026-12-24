# Pathnames and streams: `:case`, the `t` stream designator, logical pathnames as files

Difficulty: Medium

What the ANSI `pathnames` (56 rows), `streams` (48) and `files` (25) chapters still fail (suite
`ca06bd9`, 2026-12-25; the three backends fail the same ones but for a handful), probed against SBCL
2.2.9. A pathname is a flat namestring here (`.kb/pathnames.md`), which decides what the first rows can
answer.

| what | here | CL | rows |
|---|---|---|---|
| **`t` as an input or output designator is standard input/output, never `*terminal-io*`**: `(let ((*terminal-io* (make-two-way-stream in out))) (read-char t))` | reads the console, silently | reads `in` | `read-char.9`, `peek-char.20`-`.22`, `read-line.7`, `read-char-no-hang.9`, `unread-char.5`, `terpri.4`, `fresh-line.6`, `write-line.11` (10) |
| `:case` of `pathname-directory`/`-name`/`-type` | `program-error` | `:local`, `:common` | `pathname-*.2`-`.6` (15) |
| `(make-pathname :directory :wild)` | `simple-error` | `**/` | `make-pathname.5`, `wild-pathname-p.3`-`.6` |
| `(make-pathname :directory '(:absolute :up))` and `:back` behind `:wild-inferiors` | `#P"/../"` | `file-error` (SBCL accepts too) | `make-pathname-error-*` (5) |
| `nil` as a pathname: `NAMESTRING: not a pathname designator: NIL` | `simple-error` | `type-error` | `pathname-host.error.*`, `wild-pathname-p.error.*`, `pathname-match-p.error.*`, `open.error.17` (12) |
| `(pathname-name 0)`, `(pathname-name (make-string-input-stream "x"))` | `NIL` | `type-error` | |
| a logical pathname where a file is named: `open`, `probe-file`, `rename-file`, `delete-file` | the namestring as a file name | its translation | `probe-file.4`, `rename-file.3`/`.5`, `delete-file.3`/`.4`, `truename.5`, `logical-pathname.*` (10) |
| `(file-length s)` of a stream that is no file | `NIL` | `type-error` | `file-length.error.3`-`.12` (8) |
| a two-way or echo stream over a stream of the other direction; `input-stream-p` of a composite over nothing | accepted, `T` | `type-error`, `NIL` | `make-two-way-stream.2`/`.11`, `make-echo-stream.10`/`.11` |
| `concatenated-stream-streams` keeps the parts already read | 2 | 1 | `concatenated-stream-streams.5`, `make-concatenated-stream.26`-`.28`/`.30` |
| `(write-string (make-array 0 :element-type nil))` | `type-error` | decided: no string (`.todo/715`) | 4 |
| `file-author` | undefined | | 11: `.todo/042` |

**`(with-input-from-string (s x) ...)` of an `x` that is no string ends a wasm program** (`cast failure`, no
condition); the interpreter signals a `simple-error`, the JVM a `type-error` for a number and reads a
symbol's name. SBCL a `type-error`; `make-string-input-stream` has the check (`with-input-from-string.10`).

## Order

1. `with-input-from-string`: `make-string-input-stream`'s check, one shared body; measure a program that
   uses the macro.
2. `t`: read and write one variable's stream. A program that rebinds `*terminal-io*` is the only one
   that sees it, so the others must stay byte-identical.
3. The condition types (`nil` as a pathname, `file-length`): one shared check each.
4. `:case`: nothing to store, a computation over the answer; only a call that has the keyword pays.
