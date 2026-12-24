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

Plan:

1. Move each block's bounds once the joins are done, by units and then by less, while the bits fall;
   measure both images. A partition by a shortest path over the units is the other candidate.
2. Keep the smallest pass, as the third is not always smaller than the fourth, and weigh one pass more
   against the build's time.
3. Before and after for every Spring module of `examples/java`, raw and `gzip -9 -n`.
