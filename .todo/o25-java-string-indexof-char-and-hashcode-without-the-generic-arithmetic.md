# `String.indexOf(char)` and `String.hashCode` without the generic arithmetic; `indexOf` of a value no character has

Difficulty: Medium

Found 2026-12-11, counting the calls a request of
`examples/cloudflare-workers/rest-controller` makes under node 24 (`--optimize=closed`):

- `String.indexOf(int)` is `rontolisp::%java-index-of-char` (`java.lisp`): `(position
  (code-char code) s :start start)`, the prelude's `position` with its keywords and
  `%POSITION-RUNTIME`'s loop, generic arithmetic a character. An instance's first request
  calls it 2,807 times for 224 K generic additions: half of the 2.9 M calls that request
  makes into the functions the size level's repeated runs made
  (`.kb/optimize-dead-code-elimination.md`, "A run of instructions, once").
  `lastIndexOf(int)` and `replace(char, char)` go through `position` too.
- `String.hashCode` is `rontolisp::%java-string-hash`: `(logand (+ (* 31 h) code)
  4294967295)` a character through the generic helpers, a quarter of the 47 K such calls of a
  warm request.
- The generic integer helpers are about two thirds of the function entries of the first
  request.

Goal: neither calls a generic helper a character; the answers the same on the four
backends; a request's time before and after (node 24, the first request and a warm one, and
`FetchSpecE2eTest#javaHttpServer` with `-Drontolisp.fetch-spec.profiles=spring`); no module
larger (the Java examples, `size-report`).

Candidates, by measurement: `%string-search` with a needle of one character where the
backend decides it (`.kb/string-search-runtime.md`: the interpreter decides two whole
strings only, so a `:start` falls back to `position` there), or a loop of typed operations
(what a Java `int`'s operations compile to: `.kb/wasm-int-fusion.md`).

A bug beside it, first, with its failing case (`java-spec.yaml`,
`a-string-has-its-everyday-surface-and-two-constants-of-a-text-are-one`):
`"Hello".indexOf(-1)` and `"Hello".indexOf(0x110000)` are -1 on a JDK (a probe on JDK
25.0.5 prints -1 for both; `String.indexOf(int)`'s Javadoc: -1 where no such character
occurs) and stop here, on all four backends, with `CODE-CHAR: The value -1 is not of type
(MOD 1114112)`. Probe `lastIndexOf(int)`, `indexOf(int, int)` and `replace(char, char)` the
same way.
