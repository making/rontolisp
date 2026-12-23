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

**Weighed again 2026-12-22 at `b635db6f3`** (4,381,187 / 2,111,787; 1% of it 43.8 KB): the
last section, "What the three levers left were worth". The ladders' pass made since takes
it to 4,266,019 / 2,105,019 on `9ddbba9b1`
([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A ladder's arms"),
and the Object dispatchers' arms through a table of functions to 4,263,301 / 2,103,322 on
`b69d500d2` (the same file, "The arms of a dispatch, a table of functions"). The members'
rows as lines take it to 4,035,870 / 2,048,890 on `171e2b5d2` ("The members' rows as
lines"). **Weighed a third time 2026-12-23 at `3e04cf0ab`** (3,991,630 / 2,044,102): the
last section, "The third census".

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

## What the three levers left were worth (2026-12-22, at `b635db6f3`)

The module: code 3,387,182 B (77.3%; bodies 3,349,913 in 31,771 functions), data 863,310
(19.7%; the Huffman stream 856,224 of an image of 3,167,965 B), globals 87,900 (2.0%).
A span's cost is the stream with the span zeroed, less (`tools/ZeroProbe.java`: several
spans a file).

- **The layout records** (5,684 records, 18,060 slot words, 140,448 B of memory): 57,594 B
  of the stream, 1.31% of the module. Their headers 33,661 -- the tag's and the name's
  offsets 22,630 (9,175 and 10,135 alone), kind, lengths and slot count 10,621 --, the slot
  words 18,782 (1.04 B a word: a class's slots behind its parent's are one match; 4,174
  distinct words). No part reaches 1%; an offset a record need not hold (its tag written in
  it, the name the tag's tail) would be the 22.6 KB. Not made.
- **The records no instance can have** (no `struct.new` of the address in the shaken code,
  none in the start-up decoder's table): 908 of the 5,684, 28,564 B of memory, 6,775 B of
  the stream. Their addresses stay what the classes' searches compare; their tags are the
  class names' text. Not made.
- **The image's objects** (783,180 B as written on `9ddbba9b1`, 322 KB of the stream; an
  object's bytes zeroed where it is made and filled, `census2.diff` of the artefacts): the
  monitor records of no holder 29,573 B as written, 7,577 B of the stream (their table's
  entries some 6 KB more of the 30,483 the seven tables' entries cost); a
  `ConcurrentReferenceHashMap`'s segments, managers and queues 28,088 -> 3,637 (2,832
  objects of one shape: the pack has them); `Method$Found` 27,219 -> 7,537 and `Method`
  19,047 -> 6,463. For scale: every instance 365,907 -> 134,214, the strings' makers
  149,307 -> 89,321, the vectors 168,901 -> 44,984, `java.lang.Class` 48,949 -> 21,241.
  None reaches 1%; the three together 0.7%. A monitor nothing holds and nothing waits in
  may leave the table where the image is written (java.lisp's own rule where the table
  grows large), some 14 KB; what `Method` objects a cache of Spring's holds is the program's
  state. Not made.
- **The funcall dispatch** (204,639 B in 77 functions, 7,296 arms): `br_table` 58,314,
  `local.get` 41,490, `return_call` 20,228, `call` 18,064 (the environment's read, outlined),
  `block` 15,058, `ref.func` 11,045 (the callees a merged body takes), `end` 7,973,
  `struct.get` and `ref.cast` 12,943. 4,594 arms began with the environment and the
  arguments in order (43 KB of pushes), 971 were the instructions of an earlier arm (18 KB):
  the ladders' pass, which took the Object dispatchers' and the tables' arms with them.
- **The reflection tables** (421,773 B by name): `%class-members%placed%rest` 87,565 in 240
  functions, `%jdk-methods` 70,241 in 13, `%class-annotated%placed` 43,091, the methods' arms
  36,410 in 231, the constructors' makers 33,087 in 11, `$Annotations` 27,789 in 1,776,
  the fields' arms 24,147, `%class-annotation%placed` 17,286, the generics' 13,182,
  `$Members` 11,526 in 555. By instruction, with the ladders' pass (on `9ddbba9b1`):
  `%class-members%placed%rest` 86,096 B is `global.get` 26,289 (11,330 of them), `call`
  23,321 (11,453) and `i32.const` 21,766 (7,281) -- lists made an element at a time, some
  7.5 B an element --; `%jdk-methods` 64,480 is `call` 13,530, `br_table` 10,786 in ten
  tables, `local.get` 10,130, `return_call` 6,790, `block` 4,998 -- ladders whose arms
  unbox and call. The first is one ladder over a class's number and a function a class (or
  a few) making its members one after another: 2,168 rows (`Method.plain` 879,
  `Method.found` 541, `Field.found` 622, `Constructor.found` 126), 40 B each with what
  holds them (a row: the class's number, the name's literal, the type's number, three
  globals of flags, a use number, two calls); what the rows are as lines of a text, as the
  JDK's classes' are, is not measured.
- **The dispatchers' selectors** (with the ladders' pass, 154,238 B of dispatch): 56,966 B
  of `br_table`s, 33,132 of their 52,578 labels a wrong-count report; with the reports the
  default 29,563 B less, 0.69%
  ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md), "A ladder's
  arms"). Not made.

## The members' rows as lines (2026-12-23, on `171e2b5d2`)

**Weighed first** (`tools/rows.py`, `lines.py` and `InsertProbe.java` of the artefacts, off
the Worker's `--dump-ir`): `%class-members%placed%rest`'s arms made 2,192 rows in 241
classes -- `Method.plain` 887, `Method.found` 545, `Field.found` 630, `Constructor.found`
130; 1,345 with a lambda of their own, 405 with a closure the image holds, 442 with none --,
84,668 B of code. The same rows as entries of the members' text: 60,998 characters in 238
lines, **11,059 B of the packed memory** where they stand behind that text (5.0 B a row;
18,295 alone under `gzip -9`). With the rows went the lookups' arms by a name
(`%class-method%placed` 36,410 B in 231 functions, `%class-field%placed` 24,153 in 101),
which made each member again, and the rows' lambdas (537 functions, 18.8 KB, each an arm
of the funcall dispatch).

**Made** ([java-frontend.md](java-frontend.md), "A library's class a member of which
reflection runs is a line too"): 4,263,456 / 2,103,493 -> 4,035,870 / 2,048,890 B (-227,586,
5.34%; gzip -54,603).

| section | before | after |
| --- | ---: | ---: |
| code (32,795 -> 31,161 functions) | 3,255,016 | 3,031,410 |
| data | 863,810 | 873,974 |
| global (16,904 -> 15,166) | 86,395 | 77,005 |
| function | 33,154 | 31,509 |
| element | 21,323 | 18,272 |

The bodies by origin: the reflection tables 409,728 -> 250,365 B (3,676 -> 2,382
functions), the funcall dispatch 154,027 -> 94,627, the top-level chunks and quoted data
109,467 -> 98,715, the kernel 110,482 -> 103,031; the image's makers 11,769 -> 22,183 (a
class's uses the image holds a closure of) and the run time's Lisp 154,539 -> 159,637 (the
readers).

**Left of the tables** (250,365 B): `%jdk-methods` 67,010 in 14 functions, the classes'
uses 36,218 in 190 (`%class-uses`, a closure a class), `%class-annotated%placed` 31,682,
the constructors' makers 31,637 in 11 (0.8% of the module: a body a class of the 2,700 with
a constructor of no parameter), `$Annotations` 25,273 in 1,366, `$Members` 11,815 in 556.


## The third census (2026-12-23, at `3e04cf0ab`)

3,991,630 / 2,044,102 (1% 39.9 KB), the same tools with
`.todo/artefacts/o99-the-spring-boot-worker-s-bytes-a-second-census/` (`datacat.py`: the
string table's entries by what placed them, a span file a kind for `ZeroProbe`).

| section | bytes | share | |
| --- | ---: | ---: | --- |
| code | 2,973,533 | 74.49% | 32,830 functions; bodies 2,935,560, the size prefixes 37,965 |
| data | 873,974 | 21.90% | the Huffman stream 868,850, the literal table 5,112 |
| global | 77,005 | 1.93% | 15,166 |
| function | 33,177 | 0.83% | |
| element | 30,253 | 0.76% | the slots by funcId and the arms', the `ref.func`s |
| type, the rest | 3,688 | 0.09% | 365 types |

**Code by origin** (bodies 2,935,560 B): Spring Framework 750,321 (core 194,442, web 137,881,
beans 117,966, webmvc 96,813, SpEL 77,108, context 64,866, ASM 27,902, aop 20,078, CGLIB
10,741, objenesis 2,524), Jackson 536,364, the Java library subset 522,534, the reflection
tables 250,669, Spring Boot 226,367, the run time's Lisp 159,684, the kernel 102,997, the
top-level chunks and quoted data 97,671, the pass-made bodies 88,348 (4,937 functions),
logback 59,331, slf4j and its kin 49,756, servlet-httpserver 47,045, the image's decoder
and makers 22,608, jakarta.servlet 10,025, the dispatchers 6,592, the program 3,705.

**Code by instruction** (2,973,528 B): `call` 737,265, `local.get` 667,916, `local.set` and
`tee` 232,754, `if`/`else`/`end`/`block`/`loop` 390,191, `i32.const` 139,012, `global.get`
126,607, `return_call` 115,385, the locals' declarations 69,160, `i64.const` 48,853,
`ref.null` 45,725, `global.set` 45,684, `try_table` 26,440 (2,939), `br_table` 26,153.

**The stream by what it makes** (868,850 B of an image of 3,214,573; a kind's cost the stream
with its spans zeroed, less, so the rows overlap):

| what | memory B | stream B | of the module |
| --- | ---: | ---: | ---: |
| the start-up image (and its instances' table, 6,976) | 794,407 | 327,599 | 8.21% |
| -- its strings' makers / instances but the four below / vectors / tables' entries | 548,073 | 237,258 | |
| -- `Class`, `Method` and `Method$Found`, a `ConcurrentReferenceHashMap`'s parts, monitors | 164,967 | 51,631 | |
| `%startup-text` | 478,823 | 111,450 | 2.79% |
| the class objects' texts: the members' lines 400,837 -> 78,923, `Class.made`'s records 90,419 -> 30,650, `%array-of%placed`'s 111,426 -> 23,017, the constructors' lines 48,077 -> 7,228, six more | 791,629 | 151,233 | 3.79% |
| the layout records | 140,476 | 57,183 | 1.43% |
| zone names and rules | 127,398 | 29,727 | 0.74% |
| tags and slot names | 399,923 | 24,587 | 0.62% |
| literals under 256 B (4,441) | 146,923 | 23,167 | 0.58% |
| Unicode's and the regex engine's tables (normalization 21,300 -> 10,067) | 50,621 | 19,249 | 0.48% |
| the function names and symbols | 55,462 | 15,280 | 0.38% |
| the intern rows and four blobs | 28,591 | 15,213 | 0.38% |
| the classes' searches (six run tables) | 28,585 | 12,040 | 0.30% |
| resources (the table 89,770, `mime.types` 26,977) | 116,747 | 8,651 | 0.22% |

**Over 1%, and whose**:

- The start-up image and its text, 439 KB of the stream (11.0%): `StartupImage`'s, Todo o96.
- The class objects' texts, 151 KB (3.8%), and the reflection tables' code, 251 KB (6.3%):
  Todo p03 (their arms); the members' text is what the fold reads.
- The libraries' code as the fold reaches it (Spring 18.8%, Jackson 13.4%, the Java subset
  13.1%): the reach, `java-frontend.md`, "Why those two guards stay undecided".
- The layout records, 57 KB (1.43%): no part reaches 1% ("What the three levers left were
  worth").
- The globals, 77 KB, and their start: the literals' `call; global.set` 21,270 B (4,254), the
  image's values' 41,584 B in three chunks (some 8,300): o03's Left 3, the format's.
- **A `with-mutex` around every Java `volatile` access, 780 of the 2,939 `try_table`s**: the
  `unwind-protect` of a release that does nothing on WASM, some 52 B each. Made, below.

**Made: a `with-mutex` on WASM is its mutex form for effect, then its body**
([mutexes.md](mutexes.md)), and the peepholes once more behind `WasmLocalSink`, which take a
dropped call of a body that is one pure value -- `%java-volatile`'s, once its clear of the
multiple-value channel went ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md),
"The adjacent-instruction peepholes"). Raw / gzip -9, the CLI's build of each execution:

| module | before | after |
| --- | --- | --- |
| spring-boot-webmvc's Worker | 3,991,630 / 2,044,102 | 3,945,943 / 2,035,091 |
| its component | 4,119,345 / 2,081,385 | 4,076,680 / 2,074,117 |
| spring-boot-rest-client's Worker | 4,079,866 / 2,078,520 | 4,034,777 / 2,072,416 |
| rest-controller's Worker | 1,813,072 / 905,203 | 1,782,919 / 899,826 |
| its component | 1,877,552 / 926,981 | 1,848,787 / 922,835 |
| mvcfn `-Pspring`'s Worker | 1,594,629 / 788,406 | 1,565,785 / 783,541 |
| hello-mvcfn `-Pspring`'s Worker | 749,754 / 417,438 | 744,847 / 416,045 |
| its component | 775,621 / 428,304 | 770,943 / 427,459 |
| hello-servlet's Worker | 201,950 / 88,584 | 201,406 / 88,380 |
| hello-clack's Worker | 755,864 / 291,889 | 755,570 / 291,807 |
| hello-ningle's | 1,630,032 / 568,663 | 1,629,677 / 568,677 |
| hello-tiny-routes' | 789,113 / 304,644 | 788,819 / 304,595 |

The Boot Worker: 2,939 -> 2,139 `try_table`s, 32,830 -> 32,759 functions; its first `GET /`
under node 24 compiles 3,164 functions, 277,521 B of body and 2,126,132 B of machine code ->
3,155, 274,475 and 2,103,580; thread CPU, medians of eleven fresh processes in turn at load
68: the first fetch 323.6 -> 318.3 ms, the request alone 160.8 -> 151.0. Every Worker
answers as before (twelve, fifteen, four, three, three, three, six a Lisp Worker), the
three components under `wasmtime serve` too. Of the corpus's 95 modules (the Java examples
at the default level and at `size`, size-report's programs and Workers, the closed Workers
and components) 83 smaller, 12 the same bytes, none larger: raw 44,104,659 -> 43,861,190,
gzip 16,170,233 -> 16,113,387; spring-di Preview 1 3,495,405 -> 3,456,109, at `size`
1,520,865 -> 1,486,977, size-report's hello world at `size` 484 -> 349. gzip larger on four
rows, raw smaller on each: `jdbc` +206 B, the `httpbin-clack` Worker +382, `hello-ningle`'s
+14, `http` Server at `size` +13. The ci-spec corpus as one program: the default level
12,521,283 -> 12,518,536, `size` 5,290,648 -> 5,289,351, the component at `size` 5,558,370 ->
5,557,044, its 3,939 lines the same.

**Made since**: a `handler-case`'s catch of the block-exit tag whose landing only rethrows it (the
depth it restored a write-only global `WasmWriteOnlyGlobals` took), 1,353 landings of
`end; throw 1` in the Boot Worker, some 8 B each with the catch and the block: `WasmUntargetedBlocks`
drops the catch, -10,878 B ([wasm-landing-pad-refresh.md](wasm-landing-pad-refresh.md), "The rethrow").
