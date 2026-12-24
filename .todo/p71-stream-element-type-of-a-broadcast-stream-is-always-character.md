# `stream-element-type` of a broadcast stream is always `character`

Difficulty: Low

`f` a binary file's stream, 2026-12-25:

| form | SBCL 2.2.9 | all four backends |
| --- | --- | --- |
| `(stream-element-type (make-broadcast-stream f))` | `(unsigned-byte 8)` | `character` |
| `(stream-element-type (make-broadcast-stream *standard-output* f))` | `(unsigned-byte 8)` | `character` |
| `(stream-element-type (make-broadcast-stream))` | `t` | `character` |

The answer is the last component's, `t` with none (CLHS, BROADCAST-STREAM).

Plan: a `rontolisp::%gray-element-type` method on the prelude's `%broadcast-stream`, as the three input composites have
(`.kb/gray-streams.md`), and rows in ci-spec `composite-stream-constructors`. Measure a program with a broadcast stream
that asks for no element type: it should not grow. `doc/{en,ja}/reference/functions/stream-element-type.md` follows.

Exit: the table reads alike on all four backends.
