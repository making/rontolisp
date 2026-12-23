# A native fetch's octet body crosses as JSON text

Difficulty: Medium

A `--native` program hands the runner a request as one JSON text, the octets of an
`(unsigned-byte 8)` body as a string of one character each (`HostFetchLibrary`, the
request record's `octets`). Measured 2026-12-23 (load 60 to 100):

- 16,000,000 octets of `q` sent to a local origin: 25.7 s, 4.27 GB resident. The same
  length as a string: 1.0 s, 223 MB.
- 1,200,000 octets, `i mod 251` or all 7: `GC heap out of memory: no capacity for
  allocation of 2396560 bytes`. The interpreter, the JVM and a component send them.
- The two halves, 1,000,000 octets: `(map 'string #'code-char v)` 1.0 to 3.8 s (the
  interpreter 13 to 15 s); `json-stringify` of a string of `q` 69 ms, of a string of
  control characters more than 4 GB. 100,000 control characters take 4.3 s and 2.1 GB,
  200,000 run out: the escapes cost the square of their count, in a program's own
  `json-stringify` too.

Plan:

1. A failing test first: an octet body of 1,200,000 in `fetch-spec.yaml` (the case
   `a-large-body-arrives-whole-across-chunks` sends a string for this reason alone), and
   a string of 200,000 control characters through `json-stringify` on the wasm backends.
2. Find what costs the square in `json-stringify` on wasm, and make its escapes linear.
3. Decide how the octets cross: beside the JSON text through linear memory, as the reply's
   chunks do in the other direction (`rlhttp.readResponseBody`), or in the text. A reactor's
   `--host-fetch` takes the same record, so its hosts' glue changes with the first.
