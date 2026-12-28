# A wider search for the Huffman pack of a small image

Difficulty: Low

`HuffmanPackEncoder` keeps 1, 4 and 8 ways a round, cuts every 64 tokens and weighs a block's header at 166 bits, chosen on
Boot's image of 3 MB for its CPU (`.kb/optimize-dead-code-elimination.md`, "The encoder"). A Worker's image is 30 to 95 KB,
where a wider search costs a second or two. Bytes of the stream, 2026-12-28, for httpbin's image (31,538 B) and
hello-clack's (94,394), and the milliseconds of one thread in a cold JVM:

| ways a round | cut every | header | httpbin | hello-clack | ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| 1, 4, 8 (now) | 64 | 166 | 7,236 | 26,452 | 226 / 836 |
| 1, 4, 16 | 64 | 166 | 7,223 | 26,396 | |
| 1, 4, 8, 16, 16, 16 | 64 | 166 | 7,221 | 26,369 | |
| the same | 16 | 166 | 7,183 | 26,318 | |
| the same | 16 | 66 | 7,125 | 26,260 | 566 / 2,432 |

## Plan

1. Choose the search by the size of the image (`SMALL_IMAGE` is one bound), so that Boot's compile takes no longer.
2. Sizes at `--optimize=size` of the Workers, the other programs of `size-report/measure.sh` and spring-di. A stream moves
   by some 50 B either way with a few bytes of its image: count the sum, and name each module that grows.
3. `WasmDataPackTest` pins sizes of streams.
