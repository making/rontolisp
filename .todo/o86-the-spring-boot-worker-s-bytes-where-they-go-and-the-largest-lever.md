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
- **The largest lever, the pack's coding**: `WasmRangeDataPack`, the smallest of three packs
  at the size levels (`.kb/optimize-dead-code-elimination.md`, "The initial memory, packed:
  range coding"). The Worker 5,015,992 / 2,458,911 -> 4,578,374 / 2,222,900 (-8.7% / -9.6%),
  rest-controller's 2,137,532 / 1,059,007 -> 1,951,608 / 959,593, mvcfn-spring's 1,846,305 /
  918,441 -> 1,684,250 / 828,542, hello-mvcfn-spring's 926,035 / 503,181 -> 818,104 / 448,431,
  hello-servlet's 220,172 / 94,753 -> 207,861 / 91,359; the served components the same bytes.
  On the tree merged that day Boot's Worker is 4,524,226 / 2,210,788 (the LZ4 one 4,965,841 /
  2,446,996).
  **Its price is where an instance starts**: Boot's made in 65-99 ms where 12-18 (node 24,
  fresh instances in one process, load 50-75), rest-controller's in 39 where 8; in a fresh
  process at load 95-116, 107-118 ms where 31-35 -- of a first request o87 measures at 233 ms
  (its instance 25) and lists the LZ4 unpack's 17 ms of as a lever.

## Left, each sized (measure again before building)

1. **The decoding time against the bytes** -- the trade to settle first, with o87: the
   range coder took 440 KB (8.9%) off the Worker and gzip 236 KB, and adds 50-80 ms to the
   first request of an instance. A static coding by blocks (tables of codes a block, the
   whole image as the window, the distance before a symbol of its own) is estimated at
   978-1,009 KB for the Boot image where the range coder makes 917,660 B and LZ4 1,356,869,
   and would decode as the Huffman pack does (25 ms against 61 and LZ4's 8-10 for the image
   alone under node 24): some 370 KB off for some 15 ms. If the first request weighs more
   than the 60-90 KB between the two, build it in the range coder's place at `closed`
   (`WasmLispCompiler.packsSmallest` is the one switch); if not, nothing to do.
2. **The range coder's parse and model** (the artefacts' `lab/`, the model's own bits): a
   parse by prices -38.6 KB (8 s of compile, 10% more sequences to decode); four distances
   kept -14 KB, a literal behind a match coded against the byte at the distance -8 KB, the
   literal's tree by three bits of the byte before -6 KB (the last three change the decoder).
3. **The intern rows as lengths**: 88,216 B of memory, 54,886 B of the range-coded stream,
   some 20 KB as lengths made whole where the module starts. The layout records' slot words
   (55,947 B of the stream) are rows of the same shape. o87's first lever gives the same
   rows another order (by hash, searched): one shape for both.
4. **What the image holds that a one-thread module does not read**: monitor records of no
   holder (2,409 instances, 29,678 B of the image as written, and their table's entries), a
   `ConcurrentReferenceHashMap`'s sixteen empty segments each with a manager, a queue and a
   counter (944 of each, 31,887 B), `Method$Found` and `Method` objects (2,781, 47,095 B). A
   rule for each must hold on a JDK and the four backends.
5. **The code the compiler makes for the program** (982,449 B of the bodies): the funcall
   dispatch 206,261 B in 76 functions (4.5% of the module now; its cases' anatomy not
   measured, its shape fixed by `wasm-tail-calls.md`, "Engines"), the reflection tables
   441,942, the Object dispatchers 121,836.

## Exit

Done when 1 is settled and every lever of 2-5 worth more than 1% of the module is made or
measured not worth it. The other Workers (hello-servlet, hello-mvcfn-spring, mvcfn-spring,
rest-controller) are not larger.
