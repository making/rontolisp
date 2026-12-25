# Pathnames and streams: logical pathnames as files, `close` of a composite stream

Difficulty: Medium

What the ANSI `pathnames`, `streams` and `files` chapters still fail (suite `ca06bd9`), probed against
SBCL 2.2.9, which fails 7 of these rows itself. A pathname is a flat namestring here
(`.kb/pathnames.md`), which decides what a row can answer.

Passed, 2026-12-25 (`3318c8bfd`; the component was not measured):

| chapter | interpreter | JVM | Preview 1 |
|---|---|---|---|
| pathnames | 193/215 | 193/215 | 193/215 |
| streams | 781/802 | 780/802 | 780/802 |
| files | 63/87 | 63/87 | 63/87 |

| what | here | CL | rows |
|---|---|---|---|
| a logical pathname where a file is named: `open`, `probe-file`, `rename-file`, `delete-file`, `truename`, `directory` | the namestring as a file name | its translation | `probe-file.4`, `rename-file.5`, `delete-file.3`/`.4`, `truename.5`, `directory.8`, `logical-pathname.1`-`.3`/`.error.1`, `parse-namestring.5` (11) |
| `close` of a two-way, echo, concatenated or broadcast stream | `t`, and the stream stays open | `t`, then every operator but the accessors a `stream-error`, `input-`/`output-stream-p` `NIL`; the components stay open | `make-two-way-stream.2`, `make-echo-stream.10`, `make-concatenated-stream.26`/`.27` |
| a component that is no stream: `(make-broadcast-stream nil)` | `type-error` of `(satisfies output-stream-p)` | of `stream` | `make-broadcast-stream.error.1` |
| a wild pathname where one file is named | the name as it is, `NIL` | `file-error` | `probe-file.error.3`/`.4`, `truename.error.6`, `file-error.1`, `file-write-date.error.3`/`.4`, `ensure-directories-exist.error.1` (7) |
| `:up`/`:back` behind `:absolute` or `:wild-inferiors` in `make-pathname` | the namestring | `file-error` (SBCL accepts two of the five too) | `make-pathname-error-*` (3 attainable) |
| the version, and an `:unspecific` component | not represented | | `merge-pathnames.2`-`.4`/`.6`/`.7`, `make-pathname.8`/`.11`, `wild-pathname-p.23`-`.25`, `pathname-device.7`, `open.error.17` (12) |
| `(pathname-match-p "*/" "")` | `T` | `NIL` | `pathname-match-p.4` |
| `peek-char` under a readtable whose whitespace changed | the standard whitespace | the readtable's | `peek-char.20`/`.21` |
| the compile paths read a file that exists when the program is compiled as a string (`.kb/asdf.md`), seen by a synonym of the `with-open-file` variable | `file-length` a `type-error` | the length | `file-length.6` (compiled only) |

Decided, not to be done: `(write-string (make-array 0 :element-type nil))` (no string here, 4 rows),
`read-line`'s eof-error-p (`read-line.error.2`/`.3`), `nil`/`t` as `read-byte`'s stream
(`read-byte.error.5`), `file-length` of a standard or closed stream (`file-length.error.3`), a computed
non-designator given to a compiled `open`/`load`/`file-write-date` (`.kb/pathnames.md`).
`input-stream-p.4`, `output-stream-p.4` and `open-stream-p.3`/`.5` want a `scratch/` directory the driver
does not make. `file-author` (11 rows) is `.todo/042`.

## Order

1. **Logical pathnames as files.** Only a program that names `logical-pathname-translations` can define a
   host, so the others must stay byte-identical. The prelude's file entries (`probe-file`, `truename`,
   `delete-file`, `rename-file`, `directory`, `ensure-directories-exist`) take a wide form under that gate
   (`LispPreludeLibrary.tellsTheWideForm`), derived by replacing their `(namestring ` with a
   `%physical-namestring` that translates when `%logical-host-entry` knows the host;
   `LispMacroExpander.coercePathArg` is the place for `open`, `load` and `file-write-date`.
2. **`close` of a composite.** It needs a mark: the pushback tail cell of the three input classes could hold
   it, but `%gray-read-char-1` drains that cell and a broadcast stream has none; a slot in
   `fundamental-stream` would shift the slot `gray.lisp` reads as 0 and grow every Gray program. The refusal
   belongs in `%check-stream-runtime`, gated on a program that closes a composite. Measure hello-clack and a
   program with a composite it never closes before keeping it.
3. **A wild name.** Only an exact `*` component may be refused, and the check costs bytes in every program
   with a `probe-file` or an `open`: measure first; the rows alone do not pay for a larger Worker.
