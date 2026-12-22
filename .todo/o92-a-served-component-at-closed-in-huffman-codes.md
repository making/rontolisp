# A served component at `closed`: its memory in Huffman codes too

Difficulty: Low

Filed 2026-12-22 out of o86.

## Why

At the size levels a module's memory is packed by the smaller of LZ4 and
`WasmHuffmanDataPack`, but not a component that serves requests
(`WasmLispCompiler.packsSmallest`): each of its instances decodes its memory, and the rule
was set against the range coder, which decoded in five times LZ4's time. The pack that took
its place decodes under wasmtime in LZ4's time
(`.kb/optimize-dead-code-elimination.md`, "The initial memory, packed: Huffman codes by
block"), and the served component is the larger artifact of a Spring example.

## Measured (2026-12-22, `634961f28` with the pack; `packsSmallest` as
`prefersSizeOverSpeed() && (!serve || closedService())` for the measurement only)

| served component at `closed` | LZ4, raw / gzip -9 | Huffman codes |
| --- | --- | --- |
| `spring-boot-webmvc` | 5,097,550 / 2,480,290 | 4,626,029 / 2,206,125 (-9.2% / -11.1%) |
| `rest-controller` | 2,457,814 / 1,157,417 | 2,267,888 / 1,043,629 (-7.7% / -9.8%) |

`wasmtime serve` 51.0.0, the server's CPU for an instance's first request, launches in turn
at load 50-70 (the o29 artefacts' `serve-first-request.sh`): Boot's 134-143 ms with LZ4
(median 137 of six) and 115-163 in Huffman codes (154); rest-controller's 84-146 (137 of
five) and 103-151 (127). A later request takes 2-3 ms either way: the instance is kept. The
Boot image alone under `wasmtime run`, the whole process: 32 ms either way; under node 24 it
decodes in some 6 ms more than LZ4's 12.

## To do

- The user's decision first: the component's bytes change, and a host that makes an
  instance a request pays the decoding each time (under V8 the 6 ms above).
- The rule, one line, and what pins it; `FetchSpecE2eTest`'s `component-closed` legs with the
  native binary.
- The pages' figures of every served component at `closed` (`doc/*/java/spring-mvc.md`,
  `webmvc-fn.md`, the examples' pages), each measured again with its first request.

## Exit

Done when the rule is changed and the figures follow, or the decision is to keep LZ4 and the
reason is in the knowledge base.
