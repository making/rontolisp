# Output to a Gray stream that a compiled program sends through `print-unreadable-object` or `eval`

Difficulty: Medium

Measured 2026-12-24 with an instance of a `rontolisp:fundamental-character-output-stream` subclass
that collects what it is sent (`make-broadcast-stream` is one too). The interpreter sends it every
text below; the JVM and Preview 1 alike do not:

- `(print-unreadable-object (12 s :type t) (princ "b" s))`: the body's `b` arrives, `#<INTEGER ` and
  `>` go to the process's standard output. `GrayStreamsLibrary.process` rewrites the calls the
  source spells, and this macro's `write-string` and `prin1` are written by its expansion, later.
- `(eval '(prin1 5 s))`, and `print`, `write-string`, `write-line`, `write-char`: the text goes to the
  process's standard output, past a rebound `*standard-output*` as well. `princ`, `write`, `terpri`,
  `fresh-line` and `format` reach the stream: their rows call a library function, the others a native.

With a string stream or a rebound `*standard-output*` both are right on every backend.

## Plan

1. A failing ci-spec row first: extend the case that pins the dispatch of the output operators
   (`.kb/gray-streams.md`, "Tests").
2. `print-unreadable-object`: rewrite the form in `GrayStreamsLibrary` as `format`'s is, or let the
   expansion spell the dispatch helpers where the program holds the protocol.
3. `eval`: point the rows of the five natives at the dispatch helpers where the program holds the
   protocol (`.kb/eval-runtime.md`). A program without a Gray class stays byte-identical.
