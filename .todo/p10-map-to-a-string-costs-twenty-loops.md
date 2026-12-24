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

1. DONE 2026-12-24: the result is built once. `(map 'string ...)` collects its checked characters
   (the `characterp` check and the program-written freshness wrap stay) and calls the new shared
   internal `%reversed-chars-to-string` once (`Environment`, JVM `_revCharsToString`, wasm
   `_rev_chars_to_string`); `joinStringPiecesReversed` deleted. Measured 400,000 elements, medians
   (wasm / component / JVM / interpreter, before -> after): `(map 'string #'code-char v)` 212 -> 77
   / 179 -> 75 / 382 -> 120 / 2610 -> 570; `(map 'string #'identity l)` 167 -> 90 / 214 -> 87 / 415
   -> 78 / 4638 -> 1216; `(coerce l 'string)` 161 -> 87 / 209 -> 85 / 137 -> 70 / 37 -> 40; reference
   `(map 'vector #'code-char v)` 52 / 53 / 156 / 1218. Exit met: within twice `(map 'vector ...)`
   on the compiled backends. Numbers, trap (one shape per process) and pinning tests in
   `.kb/map-family.md`.
2. PARTLY DONE 2026-12-24: wasm raw / `gzip -9 -n`, before -> after: per-program `(map 'string
   #'identity l)` 10749 -> 8443, `(coerce l 'string)` 10421 -> 8388, ci-spec corpus as one module
   11,382,610 -> 11,371,433 (-11,177, gz -1,504), size-report hello_world/pi_approx/dom_reactor
   unchanged. STILL TO DO:
   - Growth (+175 to +399 raw): zlib `--optimize=size` 67,842 -> 68,017 (+175), `--component`
     70,051 -> 70,226; hello-clack 651,387 -> 651,786 (+399); hello-ningle 1,293,752 -> 1,294,051
     (+299). Cause: the body of the `%SEQ-STRING` wrapper (a `concatenate 'string` argument
     normalizer) is `coerceToStringBody`; its old inline join was 184 B of wasm, the new UTF-8
     encoder is 364 B (unrolled first version 486 B: +297/+521/+421) and the inliner puts it
     inline in the single caller; clack/ningle also pay ~100-220 B of call-index LEB growth from
     the one function the bulk block gained. Reduce it if a compact form of the encode (or
     sharing) is found; the interpreter's strings are already mutable, so a JVM/wasm-only
     arrangement is possible.
   - Not measured: the three Spring Workers (hello-mvcfn-spring, spring-boot-webmvc,
     spring-boot-rest-client) and the Java examples -- building the Spring Workers needs the
     Maven plugin and the servlet-starter snapshot modules installed into a private repository
     (not in `~/.m2`), which did not fit in the session's time budget.
