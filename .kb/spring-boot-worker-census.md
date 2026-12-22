# The Spring Boot Worker's module: where its bytes are

**What this file holds: one module weighed whole, each table summing to its total, and the
levers sized from it. Measure again before trusting a row: the module moves with every lever.**

`examples/java/spring-boot-webmvc`'s Worker (`--no-wasi --host-output --optimize=closed`,
start-up image `all`), 2026-12-22 at `e59586aca`: 5,015,992 B raw, 2,458,911 `gzip -9 -n`. The
CLI's build of the pom's `worker` execution is `mvn package`'s byte for byte (the source path
is the `sourcePath` lines of `target/rontolisp/worker.wasm.status`). **The tables are of that
module; the pack of Huffman codes by block made since takes its image's stream from 1,356,869
to 877,180 B**, every other row as it stands (the module is 4,486,570 / 2,170,039 at
`6be824aa8`, whose image decoder and character tables moved the code too).

Tools: `.todo/artefacts/o86-the-spring-boot-worker-s-bytes-where-they-go-and-the-largest-lever/`
(`tools/wasmsec.py` the sections; `origin.py` the code by origin off
`-Drontolisp.wasm.debug-func-sizes`; `ophist.py` the code by instruction off `wasm-tools
dump`; `datacensus.py` the packed bytes by what they make, off the string table's map that
`census.diff` prints; `census.diff` also the start-up image's bytes by object).

## Sections

| section | bytes | share | |
| --- | ---: | ---: | --- |
| code | 3,515,096 | 70.08% | 31,871 functions; their bodies 3,477,679, the size prefixes 37,409 |
| data | 1,363,951 | 27.19% | the packed memory 1,356,869, the literal table 7,070 |
| global | 94,096 | 1.88% | 17,885: 16,772 `(mut eqref)` of 5 B each, 1,102 `i31` constants |
| function | 32,216 | 0.64% | a type index a function |
| element | 6,838 | 0.14% | the `ref.func` declarations |
| type | 3,590 | 0.07% | 362 |
| export, import, start, memory, tag, data count, header | 205 | 0.00% | |
| total | 5,015,992 | | |

The 16,772 globals of one spelling are 83,860 B (1.7%) the binary format has no shorter
spelling for; gzip takes them whole.

## Code by origin (the bodies, 3,477,679 B)

A lambda is its owner's; a class's `$Annotations` and `$Members` are the tables'.

| origin | functions | bytes | share |
| --- | ---: | ---: | ---: |
| Spring Framework (core 196,378; web 138,249; beans 118,377; webmvc 96,955; SpEL 77,269; context 65,296; ASM 27,903; aop 20,277; CGLIB 10,624; objenesis 2,530) | 8,093 | 753,858 | 21.68% |
| Jackson | 4,973 | 542,663 | 15.60% |
| the Java library subset (`java.*`, `jdk.*`, `rontolisp.internal`) | 5,419 | 539,034 | 15.50% |
| reflection tables (`%class-*`, `%jdk-*`, `$Annotations`, `$Members`) | 3,697 | 441,942 | 12.71% |
| Spring Boot | 3,270 | 227,219 | 6.53% |
| funcall dispatch (`_dispatch_*` 86,306, their 69 pages 119,955) | 76 | 206,261 | 5.93% |
| the run time's Lisp libraries (`%JAVA-*`, regex, format) | 1,120 | 155,188 | 4.46% |
| Object dispatchers (`%string` 46,109, `%equals` 40,122, `%hash` 35,605) | 3 | 121,836 | 3.50% |
| the kernel (`FUNC_*`, unnamed) | 239 | 112,258 | 3.23% |
| top-level chunks and quoted-data builders | 594 | 109,093 | 3.14% |
| the start-up image's decoder and makers | 201 | 58,899 | 1.69% |
| logback | 708 | 57,930 | 1.67% |
| servlet-httpserver and its starter | 338 | 47,182 | 1.36% |
| slf4j, log4j-api, commons-logging | 550 | 44,807 | 1.29% |
| pass-made shared bodies (`_appended_*`) | 2,310 | 44,418 | 1.28% |
| jakarta.servlet 10,274; the program and its AOT output 3,826; micrometer 933; the rest 58 | 280 | 15,091 | 0.43% |
| total | 31,871 | 3,477,679 | |

What the compiler makes for the program rather than of it -- the tables, the dispatch, the
Object dispatchers, the image's decoder, the chunks, the shared bodies -- is 982,449 B, 28% of
the code. Each has its own notes (`java-frontend.md`, "Left on the Spring Boot Worker";
`optimize-dead-code-elimination.md`, "Sparse arity ladders"); the dispatch stays a
`br_table` of direct calls (`wasm-tail-calls.md`, "Engines").

## Code by instruction (the code section, 3,515,091 B)

| instruction | count | bytes | share |
| --- | ---: | ---: | ---: |
| `call` (2 B 219,768; 3 B 148,691; 4 B 18,012 with `return_call`) | 333,884 | 805,317 | 22.91% |
| `local.get` | 367,584 | 735,168 | 20.91% |
| `if`, `else`, `end`, `block`, `loop` | 348,729 | 472,939 | 13.45% |
| `i32.const` | 70,179 | 198,509 | 5.65% |
| `global.get` | 76,951 | 197,853 | 5.63% |
| `local.set`, `local.tee` | 116,796 | 233,592 | 6.65% |
| `return_call` | 52,587 | 152,340 | 4.33% |
| `br_table` | 433 | 95,271 | 2.71% |
| `i64.const` (the ladders' ids) | 17,528 | 72,342 | 2.06% |
| locals' declarations, size prefixes | | 105,482 | 3.00% |
| `ref.null`, `ref.is_null`, `drop`, `i32.eqz`, `global.set` | 154,188 | 217,548 | 6.19% |
| the rest | | 228,730 | 6.51% |

No instruction's spelling is a lever left: the indices are ordered by use, the runs shared.

## Data: the memory image, 3,208,784 B, by what the packed bytes make

The tree shaker zeroes 5,611 B of it: the data does not follow the reach. LZ4 as it was
(1,356,869 B); every packed byte charged to the memory bytes it makes.

| what | memory B | LZ4 B | share |
| --- | ---: | ---: | ---: |
| the start-up image (one packed vector) | 790,883 | 449,572 | 33.13% |
| `%startup-text`, the image's strings' own text | 465,147 | 186,945 | 13.78% |
| the class objects' tables as texts (members 335,676; three more) | 585,801 | 222,703 | 16.41% |
| the intern rows (`buildInternBlob`, a word a string, sorted by offset) | 88,216 | 87,525 | 6.45% |
| structure layouts: the records | 140,620 | 84,532 | 6.23% |
| structure layouts: tags and slot names | 400,256 | 63,320 | 4.67% |
| literals under 4 KB (6,292) | 239,594 | 79,305 | 5.84% |
| zone names and rules (three texts) | 127,398 | 50,767 | 3.74% |
| Unicode and other tables in digits (eleven texts) | 169,551 | 46,120 | 3.40% |
| resources (the table 89,770; `mime.types` 26,977) | 116,747 | 40,592 | 2.99% |
| the function names and symbols | 55,489 | 25,777 | 1.90% |
| case tables, operator tables, padding | 29,082 | 19,711 | 1.45% |
| total | 3,208,784 | 1,356,869 | |

The image, 790,883 B as written, by object: instances' cells 282,808 and their makers 89,333
(32,727 instances: `java.lang.Class` 3,309 / 49,060 B, monitor records 2,409 / 29,678,
`Method$Found` 1,384 / 28,138, `ConcurrentHashMap$Node` 2,111 / 25,994, `Method` 1,397 /
18,957, `RootBeanDefinition` 278 / 16,892, `ResolvableType` 976 / 15,639; a
`ConcurrentReferenceHashMap`'s 16 segments with their managers, queues and counters, 944 of
each, 31,887), strings' makers 149,522 (34,435: joined 16,727, pieces 8,045, parts 6,804,
copies 2,859),
vectors 136,255 (18,192), hash tables' entries 77,024 (the interned strings' 19,277), packed
vectors 30,821, the globals' values 11,914, closures 6,847, the rest 6,359.

## The levers, sized

- **The pack's coding is the largest** (made, -480 KB:
  [optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "The initial
  memory, packed: Huffman codes by block"). The same image: LZ4 1,356,869; the pack 877,180;
  one table of codes over a 64 KB window 1,199,480; an adaptive binary range coder over a
  lazy parse 917,660; `gzip -9` 1,082,420; `zstd -19` 914,627 (1,007,467 at a 64 KB window);
  `xz -9e` 788,936 (854,556 at a 64 KB dictionary, 792,773 with no literal context). What
  pays is the whole image as the window, codes that follow the image by block and the parse
  by prices; probabilities that adapt took less than that parse, and the literals' context
  nothing.
- **Left of the coding**, each measured on that image: a chain of 1,024 places -3.6 KB (half
  as long again to compile); a third parse by prices -0.9 KB; blocks from runs of 256 tokens
  -1.1 KB (more tables to build where the module starts). The blocks' lengths are 17-20 KB of
  the stream, some 200 headers. A table more a block is not paid back, in ideal bits before
  its 8-11 KB of headers: the distances' codes by the length's class -3.7 KB, the literals
  behind a match in a table of their own -7.9 KB, the same against the byte at the distance
  -10.3 KB. `xz`'s 90 KB less is a coder of decisions again, at the
  range coder's decoding time (`xz -d` takes 50-80 ms on that image where `zstd -d` takes
  under 10); what of it a table of codes could keep was not looked into. Of the decoding's
  time, by the instructions counted and not by a run: a match under eight bytes copied as
  eight (the in-place rule seven bytes tighter and the tail's first bytes written again)
  some 10%, a run of literals read behind one refill 5%. Not made.
- **What the stream is made of** (877,180 B, 194 blocks): 402,068 literals 356,704 B (7.1
  bits each), the symbols of 192,158 matches with their distance 109,389 and of 101,693 at
  a distance kept 62,801, the lengths' plain bits 14,992, the distances' codes 131,019 and
  plain bits 182,338 (13 bits a distance), the blocks' lengths 19,585. Two fifths are
  literals; a table for each of the address's low two bits took under 1 KB off them, so
  what is left of them is in the data (the image as written, the rows), not in the tables.
- **What a span costs the stream** (the stream with the span zeroed, less;
  `tools/SpanProbe.java`): the start-up image 324,739 B, `%startup-text` 109,099, the layout
  records 55,239, the intern rows 51,395.
- **The intern rows**: a word `length | offset << 8` a string, sorted by offset, so an offset
  is the one before plus its length; LZ4 kept 87,525 of 88,216 B, the pack 51,395. Made the
  same day, an entry a byte of its length
  ([symbol-runtime-api.md](symbol-runtime-api.md), "`_intern` is a hash table"): the module
  -36 KB.
- **The Object dispatchers' searches**: tables in the data at the size levels, made the same
  day, the module -72 KB ([java-frontend.md](java-frontend.md), "A class's test and a
  dispatch over many classes are one search"); their arms are 51,519 B of the 121,836.
- **The layout records**: 55,239 B of the stream for 5,694 structures; their slot words are
  rows of the same shape.
- **Not levers**: the 16,772 globals' declarations (the format); the instructions'
  spellings; the code no request enters, which the fold's reach decides
  (`java-frontend.md`, "Why those two guards stay undecided").
