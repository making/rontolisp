# `write-sequence` of a list or a general vector of characters to a Gray stream

Difficulty: Medium

On an instance of a `rontolisp:fundamental-character-output-stream` class with a `stream-write-char` method, all three of
interpreter, JVM and Preview 1 (2026-12-25; the component runs the same Lisp):

- `(write-sequence (list #\a #\b) s)` is a `type-error` out of `aref`; SBCL writes `ab`.
- `(write-sequence (vector #\c #\d) s)` is "No applicable method: RONTOLISP:STREAM-WRITE-BYTE": the default
  `stream-write-sequence` takes a sequence that is no string for bytes.

Strings are right (`gray-stream-bounds-are-checked`). `read-sequence` into a list or a general vector goes by the same
rule in `%gray-default-read-sequence`: measure it too.

Plan: failing rows first (the widest existing Gray case); then `gray.lisp`'s two sequence defaults step a list by its
conses and pick the element generic by the element (write) or the class's element type (read), as SBCL answers. Measure a
Worker carrying the defaults (`httpbin-ningle`): the string path must not grow for it.

Exit: both forms write their characters on all four backends, and the read side answers what SBCL does.
