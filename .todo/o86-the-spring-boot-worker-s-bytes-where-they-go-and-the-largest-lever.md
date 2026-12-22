# The Spring Boot Worker's bytes: where they go, and the largest lever

Difficulty: High

## Why

`examples/cloudflare-workers/spring-boot-webmvc`'s Worker is the largest deployed module
(`--optimize=closed`, start-up image `all`). The theme is the raw bytes of a Spring program's
Worker, gzip recorded beside them.

## Done (2026-12-22)

- **The census**: `.kb/spring-boot-worker-census.md` (sections, code by origin and by
  instruction, the packed memory by what it holds, the start-up image by object; the tools in
  `.todo/artefacts/o86-the-spring-boot-worker-s-bytes-where-they-go-and-the-largest-lever/`).
  Of 5,015,992 B: code 70.1%, data 27.2%, the globals' declarations 1.9%.
- **The largest lever, the pack's coding**: `WasmHuffmanDataPack`, LZ77 over the whole image
  in Huffman codes that change by block, decoded where the image stands; the smaller of two
  packs at the size levels (`.kb/optimize-dead-code-elimination.md`, "The initial memory,
  packed: Huffman codes by block"). It stands where an adaptive range coder stood for a day:
  the user asked for a coder between that one and LZ4 for the decoding's time, and the one
  built is the smaller too, so the range coder and the one-table Huffman pack are removed.
  Against `6be824aa8` (raw / gzip -9; LZ4, the range coder, this): the Boot Worker 4,959,485
  / 2,444,852, 4,524,226 / 2,210,788, 4,486,570 / 2,170,039 (-9.5% / -11.2% of LZ4's);
  rest-controller's 2,116,215 / 1,053,643, 1,933,852 / 955,127, 1,920,414 / 942,676;
  hello-servlet's 213,354 / 92,250, 205,344 / 90,257, 204,648 / 90,548. An instance's making
  in a fresh node process (thread CPU, median): Boot's 31.8, 109.0, 37.8 ms; rest-controller's
  19.6, 54.8, 23.5.

## Left, each sized (measure again before building)

1. **The layout records' slot words** (55,239 B of the stream for 5,694 structures): words
   `length | offset << 8`, as the intern rows were. Those are a byte of the length since o87
   (`.kb/symbol-runtime-api.md`, "`_intern` is a hash table": the module -36 KB under
   this coder), read where `_intern` first runs and not made whole where the module starts,
   so a record's slot words no longer repeat a row.
2. **What the image holds that a one-thread module does not read**: monitor records of no
   holder (2,409 instances, 29,678 B of the image as written, and their table's entries), a
   `ConcurrentReferenceHashMap`'s sixteen empty segments each with a manager, a queue and a
   counter (944 of each, 31,887 B), `Method$Found` and `Method` objects (2,781, 47,095 B). A
   rule for each must hold on a JDK and the four backends. The image as written is 790,883 B
   and 324,739 B of the stream.
3. **The code the compiler makes for the program** (982,449 B of the bodies): the funcall
   dispatch 206,261 B in 76 functions (4.6% of the module now; its cases' anatomy not
   measured, its shape fixed by `wasm-tail-calls.md`, "Engines"), the reflection tables
   441,942, the Object dispatchers 121,836 (51,519 since o87 made their searches tables in
   the data, the module -72 KB; their arms are o89's).
4. **The coder's rest**, each measured on the Boot image and under 0.1% of the module
   (`.kb/spring-boot-worker-census.md`, "Left of the coding"): a longer chain -3.6 KB for half
   as long again in the pack, a third parse -0.9 KB, shorter runs -1.1 KB; the blocks' headers
   are 17-20 KB. Of the decoding's 6-7 ms over LZ4's on the Boot image: a short match copied
   as eight bytes and literals read behind one refill, some 15% of it by the instructions
   counted. Nothing to do unless one of them is wanted.

## Exit

Done when every lever of 1-3 worth more than 1% of the module is made or measured not worth
it. The other Workers (hello-servlet, hello-mvcfn-spring, mvcfn-spring, rest-controller) are
not larger.
