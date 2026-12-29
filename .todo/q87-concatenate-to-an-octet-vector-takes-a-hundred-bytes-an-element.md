# concatenate to an octet vector takes a hundred bytes an element

Difficulty: Medium

Doubling a 16-octet vector 20 times with `(concatenate '(vector (unsigned-byte 8)) octets octets)`, to 16,777,216
elements (2026-12-29, seconds and peak RSS):

| | octets | the same doubling of a `'string` |
| --- | --- | --- |
| wasmtime | 6.1 s, 1.62 GB | 0.05 s, 60 MB |
| `--native` | 5.6 s, 1.60 GB | 0.03 s, 34 MB |
| JVM class | 5.9 s, 2.18 GB | 2.8 s, 1.56 GB |
| the binary's interpreter | 2.8 s, 0.97 GB | 0.28 s, 0.26 GB |

The elements go through a list (`.kb/concatenate-result-families.md`). `FetchSpecE2eTest`'s case
`a-large-body-arrives-whole-across-chunks` builds such a body on every leg at once, 8.2 GB together: the largest moment
of CI's `native-image-verify` (`.kb/test-execution.md`, "The binary's memory in a test").

## Plan

1. Where the result type is literal and packed (octets first, then the other widths and `string` on the JVM) and the
   arguments are vectors, allocate the result once and copy each argument: `array.copy` or a store loop on wasm-GC, an
   array copy on the JVM. Every other argument (a list, a general vector, a dotted tail) keeps the list route with its
   type errors.
2. No module grows that does not concatenate to a packed vector (`size-report/programs/`, the Workers); one that does
   pays for the copy alone.
3. Time and peak of the table again, and of that case's legs.
