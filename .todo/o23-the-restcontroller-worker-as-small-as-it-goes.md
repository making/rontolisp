# The `@RestController` Worker: the module as small as it goes

Difficulty: High

Goal: `examples/cloudflare-workers/rest-controller` (`--no-wasi --host-output
--optimize=closed`, Spring Framework's own spring-webmvc 7.1.0) with the fewest raw bytes;
`gzip -9` recorded beside it and not what pays. The source stays the one a JDK runs and the
15 answers stay the JDK's (`FetchSpecE2eTest#javaHttpServer`, `-Drontolisp.fetch-spec.profiles=spring`).

Measured 2026-12-18 (raw / gzip -9 -n, B; the CLI Worker unless named) at `07301367d` with
this round's data-pack match search (`.kb/optimize-dead-code-elimination.md`, "The data
pack's match search"): `Application` and `WebMvcApplication` and hello-mvcfn-spring at
`--optimize=closed`, spring-di Preview 1 at the level named.

| module | raw / gzip -9 -n |
|---|---|
| rest-controller `Application`, start-up kept | 2,211,181 / 1,078,115 |
| the same, start-up left to the module | 2,449,153 / 1,147,526 |
| rest-controller `WebMvcApplication` (start-up left; the rule picks it) | 1,853,338 / 864,947 |
| hello-mvcfn-spring | 1,826,851 / 899,752 (size 5,145,925 / 1,722,800) |
| hello-mvcfn-one-source (lite) | 263,877 / 116,694 |
| spring-di Preview 1 default | 3,609,810 / 1,055,480 |
| spring-di Preview 1 size / component / size component | 1,704,743 / 813,554; 3,622,168 / 1,061,355; 1,715,973 / 820,038 |
| mvcfn-spring / spring-proxies | 1,913,781 / 938,403; 2,128,789 / 1,082,018 |
| spring-boot-webmvc Worker (`mvn package`) | 5,207,828 / 2,488,538 |

Before the data-pack search (same tree): `Application` 2,229,512 / 1,089,081, start-up left
2,467,815 / 1,159,548, `WebMvcApplication` 1,867,840 / 873,396, hello-mvcfn-spring
1,842,514 / 909,958, lite 266,022 / 116,933, spring-di 3,624,015 / 1,064,266, its size
1,711,775 / 819,941, component 3,636,346 / 1,070,306, size component 1,722,968 / 826,207,
mvcfn-spring 1,929,708 / 946,648, spring-proxies 2,164,734 / 1,101,337, spring-boot-webmvc
Worker 5,252,178 / 2,513,986 (the round-9 build at `07301367d`). Java examples 31 default:
9 smaller / 22 same / 0 larger (raw -30,041, gzip -11,130), at size 8 smaller / 23 same / 0
larger (raw -8,067, gzip -6,210); `size-report` 39 rows: 15 smaller / 24 same / 0 larger (raw
-54,115, gzip -26,276). All numbers are in `.kb/optimize-dead-code-elimination.md`.

Anatomy of the modules (2026-12-18, `07301367d`, before the data-pack search;
`-Drontolisp.wasm.debug-func-sizes` final dump): `Application` 2,229,512 B has code
1,575,671 (bodies 1,558,757 in 14,398 functions), data 594,387 (packed image 1,284,500),
globals 41,188 (7,765), function 14,899, type 1,968, element 1,206. hello-mvcfn-spring
1,842,514: code 1,298,340 (bodies 1,284,713 in 11,500), data 496,177 (image 1,089,556),
globals 33,388. lite 266,022: code 210,029 in 1,662, data 49,422 (95,928). spring-di default
3,624,015: code 3,186,766 in 11,033 (the default level has no outliner), data 386,891
(952,152). Bodies by package on `Application` (hello-mvcfn-spring in parentheses where
different): RONTOLISP 101,935 (96,776); SpEL 71,171 (71,270); web.servlet 69,054 (23,648);
beans.factory 58,767 (58,601); `_func_other` 58,473 (53,341, of which `_func_326` 27,856 is
the start-up image's global restore); FUNC_ 50,565 (50,453); `_dispatch` 49,150 (37,680);
am.ik.servlet 35,200 (23,441); java.time.format 33,108 (33,147); `_lambda` 32,249 (26,509);
core.annotation 30,645 (25,303); `_appended` 30,041 (26,284); java.util.concurrent 25,603
(22,036); web.util 24,958 (23,059); `%string` 20,513 (13,308); top-level 20,055 (17,976);
`%FMT` 19,364 (19,312); java.text.DecimalFormat 17,285 (17,286); `%equals` 14,742 (9,397);
`%hash` 13,519 (9,236); tables `%jdk-*` 65,083 (61,851), `%class-*` 60,698 (28,084); regex
`%REGEX-` 36,642 / 189 + java.util.regex 1,377 / 30; `org.springframework.asm` 1,469 / 18 and
cglib 9,989 / 101 (2026-12-12: 91,493 / 394 and 34,267).

Done (numbers and mechanics in `.kb/optimize-dead-code-elimination.md`,
`.kb/wasm-ref-type-fold.md`, `.kb/startup-image.md`, `.kb/java-frontend.md`,
`.kb/defstruct.md`, `.kb/quoted-data.md`, `.kb/multiple-values.md`): the type fold's trap
elision and unreachable blocks; accessors, slots, stores and constant reads at size; the
static initialization's steps; the multiple-value channel's dead stores; the outliner's runs
and its 64 B floor; callee and constant merges; boxed last arguments; I31 constants; local
copies with the dominance walk; the data pack by default (zone tables text) and the
size-level static Huffman pack; the annotation classes' shared `annotationType()`.

Plan, in order; each lever measured (rest-controller both mains, hello-mvcfn-spring, the lite
Worker, spring-di, the other Java examples, `size-report`'s rows, the ci-spec corpus: none
larger, the answers the same on the four backends), pushed when it is tested, its bytes
recorded in `.kb`:

1. What the requests never call. Body bytes by package are in the anatomy above; the largest
   blocks outside the reflection tables are SpEL 71,171, web.servlet 69,054, beans.factory
   58,767, java.util 145,412 / 1,747, java.time 64,279 / 602, regex 36,642, java.text 27,519,
   cglib 9,989. The tables (`%jdk-*`/`%class-*` 125,781) and the start-up image's loader
   (`_func_326` 27,856) are `.todo/o06`'s. What a request does not run still needs a dynamic
   call counter per function (node 24); the packages are statically reachable through the
   tables and the start-up.
2. What a run cannot be yet, each by its bytes against the calls a request makes:
   - Done 2026-12-17: function merges for callees, the outliner priced (64 B floor), I31
     constants, local copies with the dominance walk.
   - Measured 2026-12-18 on `Application` (2,229,512 B before this round's lever): outliner
     windows with two results save 926 B raw, gzip +1,969 B; 5-byte body windows (`MIN_BODY`
     5) save 5,619 B raw, gzip +3,236 B, with more first-request calls -- both declined. A
     run that writes a local not measured (needs writable parameters or extra results).
   - Remaining `ref.i31; call` sites: 697 before the hoist, 181 after it (167 hello-mvcfn-
     spring).
3. The annotated controller's own: not remeasured; 2026-12-12 `Application` over
   hello-mvcfn-spring 103,319 / 33,210 with both start-ups in the module, 289,901 / 111,800
   with both images; java.beans 3,547 B. 2026-12-18 bodies: `Application` 1,558,757 against
   hello-mvcfn-spring 1,284,713 = 274,044 B more, not split proxies vs resolvers.
4. Instruction patterns: a fixnum constant boxed for `ref.eq` 4,567 sites (4,336 in o06's
   tables); the non-table chains are small. Done: I31 constants, local copies.
5. Non-Spring blocks: measured 2026-12-18 in `.kb/startup-image.md`, "What the non-Spring
   blocks cost and what pulls them" (`java.time` 65,256, `java.text` 27,521, regex 36,619 +
   1,314; the tables and dynamic zone callers pull them, o06's; no lever outside the fold).
6. Measure again and go on with what is largest.

Round 10 (2026-12-18): the data pack's match search (Plan 6). `WasmDataPack.compress` and
`WasmHuffmanDataPack.compress` keep the smaller of the greedy search over 32 chain places and
a lazy search over 256 (a literal where the next byte starts a match more than one byte
longer), greedy on a tie; the format and decoder are unchanged (fewer sequences: `Application`
104,431 -> 95,232, hello-mvcfn-spring 89,032 -> 81,030). Sizes as in the table; tests below.
Left out: LEB128 distances (would save 11,459 B on `Application`'s LZ4 image, 8,298 B on
hello-mvcfn-spring's; changes the decoder and adds start-up instructions). Plan 1/2/3 numbers
remeasured above; the next largest non-o06 code named by sizes is the Object dispatchers
`%string`/`%equals`/`%hash` 48,774 B in 3 functions (binary decision trees of JavaLowering's
`structureDispatch`), then the Lisp runtime 101,935 B and SpEL/web.servlet/beans.factory.

Round 11 (2026-12-18): the Object dispatchers' identical-body arms. Anatomy on
rest-controller `Application` (bodies from the `debug-func-sizes` dump, 07301367d plus
o06's StartupFold change): `%string` 20,388 B (clause search 9,675 B: 690 splits, 691
leaves, 549 clauses + 128 null; arm search 10,697 B: 574 internal nodes at 11.07 B each,
575 leaves 4,343 B; 338 distinct leaf forms, 37 duplicate forms covering 274 leaves, 236
distinct callees), `%equals` 14,742 B (clause search 5,379 B + 2,121 B in 30 outlined
helpers, 529 splits; arm search 9,345 B: 453 nodes 10.84 B, 454 leaves 4,434 B; 260 forms,
23 duplicate forms covering 217 leaves, 207 callees), `%hash` 13,573 B (clause search 5,393
B + 2,121 B helpers, 530 splits; arm search 8,164 B: 454 nodes, 455 leaves 3,242 B; 220
forms, 31 duplicate forms covering 266 leaves, 152 callees). 26/22/22 arms are dead after
StartupImage wraps their unmade clauses as `NIL` (o06's; placeholders keep indices), so all
lowering clauses are non-empty and the merge drops none of them.
Lever: `JavaLowering.objectSearch` merges arms whose lowered defun bodies (name excluded)
print alike, sharing one clause (tags owned first-wins in clause order) and one call;
79/81/90 arms merge. Raw / gzip -9 -n: rest-controller `Application` 2,199,972 / 1,070,206
-> 2,196,895 / 1,069,006, `WebMvcApplication` 1,853,338 / 864,947 -> 1,851,380 / 864,153,
hello-mvcfn-spring 1,813,811 / 893,316 -> 1,811,742 / 892,299, lite the same bytes,
spring-di 3,609,810 / 1,055,480 -> 3,605,795 / 1,053,958 (size 1,704,743 / 813,554 ->
1,700,757 / 812,903; component 3,622,168 / 1,061,355 -> 3,618,153 / 1,060,137; size
component 1,715,973 / 820,038 -> 1,711,987 / 818,606; hello-spring-size 5,145,925 /
1,722,800 -> 5,143,739 / 1,722,139, Application start-up left 2,449,153 / 1,147,526 ->
2,446,500 / 1,146,361, mvcfn-spring 1,903,359 / 931,598 -> 1,898,661 / 931,359,
spring-proxies 2,128,789 / 1,082,018 -> 2,126,831 / 1,081,199).
Left: arms whose compiled bodies fold equal while their defun text differs (parameter or
temporary names; 274/217/266 wasm leaf forms are identical vs 79/81/90 merged), the
generic compare per node (`<` of declared integer `%i` calls the operator-register
compare wrapper, 9.07 B of the 11.07 B node), and a table or `br_table` over the arms
(needs a new form or wasm pass).

Round 12 (2026-12-18): the round-11 lanes that were not run, and the next arms. Measured
at the current integration head: spring-boot-webmvc Worker `mvn package` 5,207,828 /
2,488,538 (pre-round-11) -> 5,178,441 / 2,481,133; Java examples 31 default 3 smaller / 28
same / 0 larger (raw -4,913), size 2 smaller / 28 same / 1 larger (Shiori +655); size-report
39 rows 0 smaller / 39 same / 0 larger (raw 0); served corpus closed lane
(`FetchSpecE2eTest#javaHttpServer`, profiles=spring) 1,280 run 0 failures 26 skipped. The
+655 was round 11's clause renumbering breaking `WasmOutliner`'s shared runs between
`%equals` and `%hash` (Shiori merges only 1 and 5 arms of 137/138; the 274/217/266 identical
wasm leaf forms are constants/callee-merged and shared-outlined, not Lisp-name variants).
Fix: `JavaLowering.objectSearch` keeps every clause's place and searches runs of merged arms
when fewer than 10% of arms merge (renumbering above that); the merge key is alpha-normalized
(`normalizedBody`), merging 1 more arm per dispatcher (Hashtable/ConcurrentHashMap
`%tN` temps), rest-controller 80/82/91. Raw / gzip -9 -n versus the integration head:
Shiori default 2,462,843 -> 2,462,876 (+33, 104 under pre-round-11) and size 1,327,270 ->
1,326,509 (-761, 106 under pre-round-11), spin-postgres -6 / -33, spring-di -44 / -53,
size-report 2 smaller / 37 same (raw -33), Workers all smaller (rest-controller `Application`
2,196,895 -> 2,196,006, `WebMvcApplication` 1,851,380 -> 1,851,310, hello-mvcfn-spring
1,811,742 -> 1,810,397, spring-di 3,605,795 -> 3,605,751 and its three others each -44..-70,
mvcfn-spring 1,898,661 -> 1,897,827, spring-proxies 2,126,831 -> 2,126,761; spring-boot-webmvc
Worker `mvn package` 5,178,441 / 2,481,133 -> 5,178,789 / 2,481,244, 348 over round 11 but
29,039 under pre-round-11 5,207,828 / 2,488,538); every measured lane at or under
pre-round-11 `d69c9eeca^`. Rejected, measured: parameterizing immutable
globals in `WasmOutliner` (+3,628 B on Shiori, greedy run fragmentation); alpha-renaming
alone (+575 B). Next: the generic arm-search compare (9.07 B of 11.07 B a node) and a
`br_table` over the arms (needs a new form or wasm pass); then Plan 1's dynamic call counter
and Plan 3's proxies vs resolvers split.

Round 13 (2026-12-18, partial; branch todo/o23 merged origin/integration 4e27d1dae):
the arm search's compare (the round-11/12 next candidate). A declared fixnum binding read only in
comparisons (10 or more, never assigned: `DeclaredIntegerTypes.comparisonOperandUses`,
`WasmLetCompiler.SIZE_DECLARED_COMPARISON_USES`) is an exact raw i64 local at `--optimize=size`
too; a no-bail site of raw-leaf reads drops the snapshot copy, and a negated condition on a direct
raw-local/constant compare emits the complemented i64 opcode (restricted to that shape: folding
computed compares broke a `WasmOutliner` run share, reflection +2 B, logging +12 B). An arm-search
node is `local.get i64; i64.const K; i64.ge_s; if`, 8 B against `local.get; global.get; call
wrapper; i32.const 1; i32.and; i32.eqz; if`, 12 B. Raw / gzip -9 -n: rest-controller `Application`
2,196,006 / 1,068,526 -> 2,193,958 / 1,066,364 (1,315 comparisons direct: 499 + 380 + 372 in
`%string`/`%equals`/`%hash`'s arm searches, 64 in another searched dispatcher), start-up left
2,446,433 -> 2,444,812, `WebMvcApplication` 1,851,310 -> 1,850,033, hello-mvcfn-spring 1,810,397
-> 1,808,995 (size 5,143,649 -> 5,142,255), lite gzip 113,557 -> 113,380 (raw 258,775),
mvcfn-spring 1,897,827 -> 1,896,251, spring-proxies 2,126,761 -> 2,125,484, spring-di 3,605,751 ->
3,590,993 (size 1,700,704 -> 1,699,454; component 3,618,109 -> 3,603,348; size component
1,711,934 -> 1,710,689); 31 Java examples default 30 smaller / 1 same / 0 larger (raw -57,440),
size 4 smaller / 27 same / 0 larger (raw -2,877); ci-spec corpus wasi default 12,820,912 ->
12,820,224, size 5,549,014 -> 5,548,997, no-wasi default 12,324,037 -> 12,323,356, size 5,393,345
-> 5,393,328; size-report 39 rows: 5 smaller / 32 same / 2 larger (the two full tiny-routes rows,
+9/+3: one-character scratch directory paths the module embeds; same-path compiles identical),
five smaller raw -484, gzip -181; spring-boot-webmvc Worker `mvn package` 5,178,789 -> 5,113,395
(raw; includes the merge). Full numbers and WAT in `.kb/optimize-dead-code-elimination.md`.
Left: the `br_table`/table over the arms (o33's table work; a later round), Plan 1's dynamic call
counter, Plan 3's proxies vs resolvers split, Plan 6's next largest after o06's tables.

Constraints: provenance rules of `.kb/java-frontend-provenance.md`. `eval/StartupFold`, the
reflection tables' texts, the intern rows and the literals are `.todo/o06`'s: a lever found
there is reported, not made. An output without `closed` changes only where a lever is a pure
size win. No lever that makes the first request slower (node 24, recorded). Redeploy
`rontolisp-rest-controller` only when the module is smaller, then check the 15 requests on
the public URL.
