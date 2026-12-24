# The Huffman pack's size moves with a few octets of its input

Difficulty: Medium

`WasmHuffmanDataPack.compress` on the memory image of `examples/java/spring-boot-webmvc`'s component
(3,155,937 octets, `--optimize=closed`, 2026-12-23): 858,528 octets, and 862,793 for an image of the
same length that differs in 53 octets: an error message of 44 the program no longer has (zeros in
its place) and nine numbers. zlib at level 9 packs the two to 1,041,213 and 1,041,214, `xz -9` to
782,204 and 781,920. The first image with 50 octets near that place changed at random, six times:
858,823 to 864,017. So a change that makes the code smaller can make the module larger: this one was
27 octets less code and 4,264 more data.

More passes do not close the gap, but gain on both images (`PASSES`, 2 now; one compress is some 5 s
of wall time at load 90):

| passes | the one | the other |
| --- | ---: | ---: |
| 1 | 862,711 | 863,457 |
| 2 | 858,528 | 862,793 |
| 3 | 856,637 | 861,912 |
| 4 | 857,374 | 861,959 |
| 6 | 855,621 | 860,089 |
| 8 | 852,624 | 857,571 |

Likely (read, not measured): `blocks` joins units of 512 tokens, the pair that gains most first, so a
token more in front moves every later unit against its content, and the joins end elsewhere.

Smaller units and the smallest pass kept, 2026-12-24 on `b68c7398f` (the encoder alone changed, octets of
the stream):

| image | units of 512, the second pass | units of 256, the smallest of six passes |
| --- | ---: | ---: |
| `examples/java/http/Server.java`'s Worker | 15,171 | 14,962 |
| the same, the table of its functions' names told in 44 octets less | 15,187 | 14,932 |
| hello-servlet's Worker | 19,611 | 19,438 |
| httpbin's (`examples/cloudflare-workers/httpbin`) | 10,656 | 10,568 |
| zlib's row of size-report | 4,935 | 4,935 |
| hello-clack's Worker | 87,266 | 85,639 (of twenty passes 85,443) |

So the image with less in it packs smaller too. As it is now, two octets of the first image changed at random,
40 times, move its stream by -3 to +38, of the second by -30 to +13. Units of 1,024 are worse on the larger
images. One compress: hello-clack's 284 -> 748 ms, the others' 60-310 -> 150-240. Boot's images were not
packed so.

Plan:

1. Move each block's bounds once the joins are done, by units and then by less, while the bits fall;
   measure both images. A partition by a shortest path over the units is the other candidate.
2. Keep the smallest pass, as the third is not always smaller than the fourth, and weigh one pass more
   against the build's time.
3. Before and after for every Spring module of `examples/java`, raw and `gzip -9 -n`.
