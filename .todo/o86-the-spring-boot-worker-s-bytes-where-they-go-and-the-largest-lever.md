# The Spring Boot Worker's bytes: where they go, and the largest lever

Difficulty: High

## Why

`examples/cloudflare-workers/spring-boot-webmvc`'s Worker is the largest deployed module
(`--optimize=closed`, start-up image `all`). The theme is the raw bytes of a Spring program's
Worker, gzip recorded beside them.

## Done (2026-12-22)

- **The census**: `.kb/spring-boot-worker-census.md` (the tools in
  `.todo/artefacts/o86-the-spring-boot-worker-s-bytes-where-they-go-and-the-largest-lever/`).
- **The pack's coding**: `WasmHuffmanDataPack`
  (`.kb/optimize-dead-code-elimination.md`, "The initial memory, packed: Huffman codes by
  block"): the Boot Worker 4,959,485 / 2,444,852 -> 4,486,570 / 2,170,039.
- **The ladders' arms**: `WasmLadderArms` (the same file, "A ladder's arms"), every level:
  what a dispatcher's arms read first read once in front of its blocks, the arms that are
  the same instructions one. Against `9ddbba9b1` (raw / gzip -9): the Boot Worker 4,370,159 /
  2,109,841 -> 4,266,019 / 2,105,019 (-2.38%), its component 4,509,867 / 2,148,365 ->
  4,402,566 / 2,142,375, rest-controller's Worker 1,880,474 / 916,053 -> 1,858,482 / 915,548,
  hello-mvcfn-spring's 777,202 / 420,846 -> 756,287 / 418,480, mvcfn-spring's 1,628,786 /
  794,065 -> 1,614,421 / 792,209, the lite hello-mvcfn's 237,790 / 105,878 -> 234,965 /
  105,496, hello-servlet's 203,096 / 88,936 -> 203,001 / 88,919; of 92 modules 61 smaller,
  none larger; an instance's making and its first request under node 24 the same.
- **Measured and under 1% of the module, not made** (`.kb/spring-boot-worker-census.md`,
  "What the three levers left were worth"; at `b635db6f3`, 1% = 43.8 KB): the layout
  records' slot words 18,782 B of the stream and their two offsets 22,630; the 908 records
  no instance can have 6,775; the image's monitor records of no holder 7,577 (some 14 KB
  with their table's entries), a `ConcurrentReferenceHashMap`'s empty segments 3,637,
  `Method$Found` and `Method` 14,000.

## Left, each sized (measure again before building)

1. **The reflection tables** (421,773 B of the bodies at `b635db6f3`, 420,690 with the
   ladders' pass, 9.9% of the module; by family in the census). The largest, by instruction
   on `9ddbba9b1`: `%class-members%placed%rest` 86,096 B in 240 functions (`global.get`
   26,289 B, 11,330 of them; `call` 23,321; `i32.const` 21,766) -- one ladder over a class's
   number and a function a class (or a few) that makes its members one after another:
   2,168 rows (`Method.plain` 879, `Method.found` 541, `Field.found` 622,
   `Constructor.found` 126), 40 B each with what holds them, a row the class's number
   boxed, the name's literal (a global), the type's number, three globals of flags, a use
   number (the next one each time) and two calls --
   and `%jdk-methods` 64,480 in 13, ladders whose arms unbox and call. The JDK's classes'
   members are lines of one text an arm reads for all of them
   (`JavaLowering.jdkMembersText`, `.kb/java-frontend.md`): what the program's classes'
   rows are as such lines is the measurement to make (an estimate, not a measurement: a
   row's fields are some 20 characters, 10 B of the stream, and its name's literal a global
   of its own today), then the methods' arms 36,410 in 231 functions, the constructors'
   makers 33,087 in 11 and the fields' arms 24,147, which are rows too.
2. **The dispatchers' selectors**, measured under 1% (2026-12-22, `tools/selectors.py` of
   the artefacts over the Boot Worker with the ladders' pass: the funcall dispatch 154,238 B,
   its `br_table`s 56,966): of 52,578 labels 33,132 name a wrong-count report -- each
   per-arity dispatcher tables every function value of the other arities by its shape
   (`missShapes`) --, 13,853 an arm that calls, 5,323 the default. With the reports the
   default the tables are 27,403 B, 29,563 less (0.69% of the module), before whatever tells
   the default arm the shape: nothing new where it conses its arguments and calls the spread
   dispatcher's cases, which hold a `_arity_chk` arm for every callable a route serves (the
   cases apart from the routes, which would hand the list straight back); the ladders are
   built twice, the second time over what the module reaches (`narrowLadders`), so no byte
   of the data may be new there.
3. **The coder's rest**, each under 0.1% (`.kb/spring-boot-worker-census.md`, "Left of the
   coding"). Nothing to do unless one is wanted.

## Exit

Done when the reflection tables' rows (1) are weighed as data and a lever over 1% of the
module is made or measured not worth it. The other Workers (hello-servlet,
hello-mvcfn-spring, mvcfn-spring, rest-controller) are not larger.
