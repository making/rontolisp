# `(map 'string f v)` costs 5 to 20 times the loop that fills a string

Difficulty: Medium

Measured 2026-12-24 (load 75), 400,000 octets, in ms; each is linear or `n log n` from 50,000 on:

| | wasm | JVM | interpreter |
| --- | --- | --- | --- |
| `(map 'string #'code-char v)` | 891 | 523 | 2,849 |
| `(map 'string #'identity l)`, `l` a list of characters | 236 | 492 | 3,416 |
| `(coerce l 'string)` | 154 | 149 | 17 |
| `(map 'vector #'code-char v)` | 28 | 70 | 1,179 |
| `(map 'list #'code-char v)` | 19 | 45 | 754 |
| `make-string` and `(setf (char s i) ...)` | 45 | 74 | 340 |

`expandMap` makes a string of each element and joins them pairwise (`joinStringPiecesReversed`,
`.kb/map-family.md`): 1,200,000 octets took 4.0 s and most of 420 MB. Every literal
`(coerce x 'string)` runs the same expansion on its list.

Plan:

1. The result built once: a string output stream, or a character vector of the counted length.
   Whichever, the element check (`.kb/copy-list-runtime.md`, "`map 'string` element check") and the
   freshness of a program's own `(map 'string ...)` stay.
2. No module larger: the join is inline at each site, so a shared helper may pay; the corpus
   (`size-report`, the Workers, ci-spec) before and after.

Exit: `(map 'string f v)` within twice `(map 'vector f v)` on the compiled backends, the numbers in
`.kb/map-family.md`.
