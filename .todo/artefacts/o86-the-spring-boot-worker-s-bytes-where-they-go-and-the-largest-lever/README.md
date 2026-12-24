# The Spring Boot Worker's bytes: the census tools and the coders' labs

What `.kb/spring-boot-worker-census.md` and `.kb/optimize-dead-code-elimination.md` ("The
initial memory, packed: Huffman codes by block") were measured with, 2026-12-22: the census
at `e59586aca`, the coders against `6be824aa8`.

## Where the Huffman pack's parts come from

Nothing here was read off another coder's source; `xz`, `zstd` and `gzip` were run as
programs, for their sizes and times alone.

| Part of `HuffmanPackFormat`, `HuffmanPackEncoder` and `WasmHuffmanDataPack` | Basis |
| --- | --- |
| a code's assignment from its lengths | RFC 1951 section 3.2.2 |
| the lengths written as symbols of a first code, with runs of zeros and of the length before | RFC 1951 section 3.2.7 (its symbols 16, 17 and 18, their counts and plain bits) |
| lengths of the least total under a limit | the package-merge construction (Larmore and Hirschberg, "A fast algorithm for optimal length-limited Huffman codes", 1990) |
| a value as a slot and plain bits | RFC 1951 section 3.2.5's bases and extra bits, here by a rule (four slots an octave) |
| the first parse: the longest match, a literal where the next byte matches longer | RFC 1951 section 4 |
| the matches found in a tree of the places with the same first two bytes | a treap (Seidel and Aragon, "Randomized search trees", 1996) with the places as priorities; that the walk down meets the nearest place of every longer match follows from the order and the priorities, `Matches`' comments |
| a match naming a distance used before | RFC 8878, "Repeat Offsets"; how many, their order and a block starting with none are this pack's, by `lab/Lab6.java` |
| the parse by prices, the blocks' cuts: the cheapest path over the places, over the cuts | a shortest path over an ordered set of places, as any textbook has it; the ways kept to a place, how they are told apart, a block parsed by its own symbols, the starts and the rounds are this pack's, each by a measurement on the images (`.kb/optimize-dead-code-elimination.md`, "The encoder") |
| a symbol's price from its share, a block's weight from its symbols' | the entropy (Shannon, "A Mathematical Theory of Communication", 1948); the header's part a linear fit over the images' blocks |
| the code lengths chosen with their header | the cheapest path over the symbols with a price on the codes' space, turned until Kraft's sum fits: a constraint's Lagrange multiplier found by halving |
| the limits of 11, 9 and 7 bits, every other constant | this pack's, by measurements (`lab/Lab6.java`, the encoder itself on the images) |
| the decoder's reading (56 to 63 bits behind one load of eight bytes) and the rule that lets it decode where the image stands | derived in `HuffmanPackEncoder`'s `written`: the bits read are eight times the bytes passed less the bits held |

The range coder that stood in its place for a day was range coding as G. N. N. Martin
described it (1979) under a model of its own; `lab/Lab.java`, `Lab2`, `Lab4`, `Lab5`,
`tools/PackDrive.java` and `tools/RangeProbe.java` are its measurements and compile against a
tree that has it (`c5e689f36` to `6be824aa8`).

## The module compiled

The CLI's build of the pom's `worker` execution, from a `mvn package` of a copy of
`examples/java/spring-boot-webmvc` (its `target/classes`, `target/spring-aot/main/sources`,
then the sources jar of each dependency: the `sourcePath` lines of
`target/rontolisp/worker.wasm.status`, in that order, joined with `:`):

```bash
SOURCE_DATE_EPOCH=1767225600 java -Drontolisp.startup-image=all \
  -Drontolisp.wasm.debug-func-sizes=true \
  -jar rontolisp-exec.jar src/main/java/com/example/Application.java \
  --java-source-path "$roots" --java-parameters --optimize=closed \
  -o worker.wasm --no-wasi --host-output --emit-worker-entry 2> build.err
```

The same bytes as `mvn package`'s `target/worker/worker.wasm`; `tools/cli-worker2.sh` does it
for each Spring Worker from its status file (checked again for `hello-mvcfn` `-Pspring` and
`rest-controller`).

## The census (`tools/`)

| Tool | Reads | Answers |
| --- | --- | --- |
| `wasmsec.py MODULE` | a module | its sections, a row each, summing to the file; the data segments |
| `origin.py BUILD.ERR [ORIGIN]` | the `[func-size]` lines | the bodies' bytes by origin (a lambda is its owner's); an origin's forty largest functions |
| `ophist.py DUMP [TOP]` | `wasm-tools dump MODULE` | the code section's bytes by instruction; with `OPERANDS=N`, the N commonest whole instructions |
| `datacensus.py MODULE [DATA_MAP [KIND]]` | a module packed by `WasmDataPack` (LZ4), the string table's map | the packed bytes by what they make, every packed byte charged to the memory bytes it makes; a kind's forty largest entries |
| `census.diff` | -- | two measurement switches, never a build: `-Drontolisp.wasm.debug-data-map=FILE` (the string table: kind, address, bytes, who placed it, the text's beginning) and `-Drontolisp.startup-image.debug-bytes=FILE` (the image's bytes by what they are of: an instance's by its class) |

`census.diff` applies to `e59586aca`; the module it compiles is the same bytes.
`datacensus.py` reads an LZ4-packed module: one compiled at the default level.

## The Huffman pack (`lab/`, `tools/`)

- `tools/prepack.diff`: a measurement switch, never a build:
  `-Drontolisp.wasm.debug-prepack=FILE` writes the module as the pack receives it
  (`FILE.<its length>`), so every pack is tried on it in seconds. A final module differs from
  the packed one by the passes behind the pack alone, the same for either pack: the Workers'
  differences are the packed modules' to the byte.
- `tools/ImageOf.java MODULE OUT` (package `am.ik.wasm`, beside the compiled classes): the
  memory image a pack packs, and its first address. `tools/mkmodule.py IMAGE BASE OUT.wasm`: a
  module whose memory starts as the image. `tools/PackDrive2.java MODULE`: it packed by LZ4
  and by the Huffman pack, the pack's thread CPU. `tools/Lz4Check.java MODULE...`: the LZ4
  pack against the file a baseline wrote.
- `lab/Lab6.java IMAGE`: the exact bits of the coder's variants over one lazy parse (the
  codes' limits, the slots' grain, the distances kept, the blocks' size, the lengths'
  coding, a literal's code by its address, a code for a far distance's low bits). Its `main`
  is the last round run; the earlier rounds' tables are in the knowledge base.
  `lab/Stats.java IMAGE`: the parse's matches by length and distance.
- `tools/SpanProbe.java IMAGE [NAME FROM LENGTH]...`: the Huffman stream of an image, and
  what each named span costs it (the stream with the span zeroed, less).
- `tools/EncoderDrive.java IMAGE...` (package `am.ik.wasm`): the encoder alone, its wall and
  CPU, blocks and tokens, the stream decoded in place by the format's documentation.
  `tools/Perturb.java IMAGE AT`: how far the stream moves with 50 octets near AT.
  `tools/PackAll.java OLD NEW OUT|- MODULE...`: modules as the pack receives them, packed by two
  trees' classes: what grew, raw and gzip.
- `tools/time.mjs IMAGE BASE MODULE...`: each module instantiated in turn in one node
  process, its memory checked, the medians and the least (`--liftoff-only`, `--no-liftoff`
  for a tier alone). `tools/fresh.sh ROUNDS IMAGE BASE MODULE...`: the same, a process each.
- `tools/requests.mjs DIR REQUESTS [ROUNDS]`: a Worker (`worker.js`, `worker.wasm`)
  answering a request a line (the o40 artefacts' `boot-requests.txt`), the instance's making
  and the first request timed over fresh instances. `tools/worker-fresh.sh ROUNDS DIR`: a
  Worker's three variants, the instance's making and the first request, a process each.
- `tools/runtime.py CWASM...`: a precompiled module's best of five runs under wasmtime.
- `tools/Fuzz.java OUTDIR COUNT SEED` (package `am.ik.wasm`): images of many shapes (text,
  noise, zeros, records, a few symbols, earlier bytes again, rare bytes at the end), each a
  module packed, a span now and then ending at the memory's last byte; `tools/check.mjs
  OUTDIR` instantiates each and compares its memory, in and around the span. 1,500 modules,
  1,127 of them packed, were equal under node 24 as it runs, `--liftoff-only` and
  `--no-liftoff`; 240 and 178 with the encoder of 2026-12-24. `tools/EncoderFuzz.java IMAGE...`:
  the encoder's streams alone, on such images, rising numbers and pieces of the given ones,
  decoded back, with other numbers of threads, against another tree's: 841, none wrong.

## The levers left, weighed (`tools/`, 2026-12-22 at `b635db6f3` and `9ddbba9b1`)

What `.kb/spring-boot-worker-census.md` ("What the three levers left were worth") and
`.kb/optimize-dead-code-elimination.md` ("A ladder's arms") were measured with.

| Tool | Reads | Answers |
| --- | --- | --- |
| `census2.diff` | -- | `census.diff` and `prepack.diff` as they apply to `9ddbba9b1`, and `FILE.spans` beside the image's bytes map: every object's bytes where it is made and where it is filled (label, first byte, length) |
| `ZeroProbe.java IMAGE SPANS...` (package `am.ik.wasm`) | an image (`ImageOf`), files of spans (a line a span: first byte in the image, length) | what each file's spans cost the Huffman stream together |
| `records.py`, `live.py` | an image, the records' block of the data map, the `i32.const`s of the shaken code or the addresses a `struct.new` of the instance type takes (`wasm-tools print --fold-instructions`) | the PACKED layout records: their parts, the slot words, the records no instance can have |
| `funcwat.py WAT INDEX...` | `wasm-tools print MODULE` | the text of functions by index, a file each |
| `opbytes.py`, `arms.py`, `marms.py FUNC.wat...` | those files | a function's bytes by instruction; a ladder's arms that are an earlier arm's instructions; what the arms' common pushes are (the estimate the ladders' pass was sized by) |
| `selectors.py FUNC.wat...` | the dispatchers' functions | their `br_table` labels by what the arm is (a call, a wrong-count report, a page, the default) and the tables' bytes with the reports the default |
| `first-requests.sh ROUNDS NAME TAG...`, `steady.mjs DIR [N]` | Workers (`worker.js`, `worker.wasm`) | an instance's making and its first request, a node process each in turn (`first-request.mjs` of the o29 artefacts); six requests a round once the engine has optimized them |
| `LadderDrive.java MODULE OUT` (package `am.ik.wasm`) | a module as the pack receives it (`prepack.diff`) | it through `WasmLadderArms`, then the index order and the last pass, for `wasm-tools validate` |

The first cut of the pass answered 500 from every Spring Worker while its modules
validated; it was found by halving the functions the pass may touch on `rest-controller`'s
module as the pack receives it, run under node with its `worker.js` (the index order and
`WasmUntargetedBlocks` behind the pass make a module that runs without the pack).


## The members' rows as lines (`tools/`, 2026-12-23 on `171e2b5d2`)

What `.kb/spring-boot-worker-census.md` ("The members' rows as lines") and
`.kb/java-frontend.md` ("A library's class a member of which reflection runs is a line too")
were measured with. A Worker's IR is its compile with `--dump-ir` (the forms its backend is
handed, the start-up's fold applied).

| Tool | Reads | Answers |
| --- | --- | --- |
| `sexp.py` | -- | the reader of an IR dump's forms the three below share |
| `rows.py IR-LINES` | the lines of an IR beginning `(DEFUN \|%class-members%placed%rest` | the rows the arms make, by maker and by what their last argument is (none, a lambda, a closure the image holds) |
| `lines.py IR-LINES OUT` | the same | the lines those rows would be in the members' text, an estimate of their form, written to OUT |
| `InsertProbe.java IMAGE [AT FILE]...` (package `am.ik.wasm`) | an image (`ImageOf`), a file of bytes | what the bytes cost the Huffman stream where they stand |
| `linecount.py IR...` | IR dumps | the lines of each members' text: the JDK's, a library's with no member run, a library's with a use, and their characters |
| `families.py BUILD.ERR [REGEX]` | the `[func-size]` lines | the reflection tables' functions by family; with REGEX, the functions it names |
| `reach.py REACHED [REGEX]` | a `-Drontolisp.startup-image.fold.reached` file | whether the fold reached each function REGEX names, its contexts, its walks, its first reacher |

The fold's own switches told the rest (`.kb/startup-image.md`, "The fold"): `.debug=true`
(why an image was declined, the fold's joins), `.fold.stats=true` (the most joins, the most
walks), `.fold.why=NAME;NAME` (a function's walks and their arguments: which `Method` a walk
of `Method.invoked` is of), `.fold.budget-joins=N` (a fold past its budget, ended to be
read).
