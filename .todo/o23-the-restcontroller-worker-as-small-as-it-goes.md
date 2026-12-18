# The `@RestController` Worker: the module as small as it goes

Difficulty: High

Goal: `examples/cloudflare-workers/rest-controller` (`--no-wasi --host-output
--optimize=closed`, Spring Framework's own spring-webmvc 7.1.0) with the fewest raw bytes;
`gzip -9` recorded beside it and not what pays. The source stays the one a JDK runs and the
15 answers stay the JDK's (`FetchSpecE2eTest#javaHttpServer`, `-Drontolisp.fetch-spec.profiles=spring`).

Measured (raw / gzip -9, B): the tree of 2026-12-10 before the first five levers, with
them, 2026-12-11 with the size level's repeated runs, and 2026-12-12 with the type fold's
trap, the constants merge, the boxed arguments and the code no path reaches:

| module | before | five levers | repeated runs | 2026-12-12 |
|---|---|---|---|---|
| rest-controller `Application`, its start-up run where it is compiled (kept by the size rule, asked for by `build.sh`) | | 4,222,989 / 1,387,351 | 3,583,359 / 1,306,100 | 3,487,416 / 1,288,278 |
| the same, its start-up left to the module | 5,119,628 / 1,562,926 | 4,317,655 / 1,381,352 | 3,643,183 / 1,299,279 | 3,578,789 / 1,290,352 |
| rest-controller `WebMvcApplication` (left to the module) | 6,349,086 / 1,829,046 | 5,092,001 / 1,610,035 | 4,313,863 / 1,512,288 | 4,229,485 / 1,506,560 |
| hello-mvcfn-spring | 4,646,666 / 1,416,391 | 3,874,039 / 1,272,330 | 3,293,933 / 1,195,452 | 3,197,515 / 1,176,478 |
| hello-mvcfn-one-source (lite) | 461,400 / 155,353 | 419,178 / 145,911 | 336,138 / 135,248 | 310,707 / 126,577 |
| spring-di (Preview 1, default level) | 4,123,154 / 1,444,858 | 3,772,307 / 1,342,163 | 3,772,305 / 1,342,157 | 3,738,410 / 1,339,788 |

`Application` on 2026-12-12: code 1,810,895 B in 15,690 functions, data 1,618,462 B, globals
39,974 B: the data is 46% of the module. On the module before the last pass, 1,168,944 B of
the bodies (11,165 functions) are called by none of the first request and the 213 after it,
646,781 B (4,525) are, 502,240 B (3,200) of them by the first request (a counter per
function, node 24). The first request under node 24: 237 ms, the process's CPU 651 ms
(medians of 20). `@EnableWebMvc`'s compile on a JVM, alone: 115 s, 4.9 GB (the served
corpus's limit 300 s). Deployed 2026-12-12 (`wrangler deploy` 3,411.43 KiB / gzip 1,275.67
KiB, from 3,475.11 / 1,279.43): 14 requests (a path variable, parameters given, defaulted and
failing, JSON bodies, 404, 405, 415) answer as the local module, which `FetchSpecE2eTest`
holds to the JDK's; hello-mvcfn-spring's Worker 3,128.32 / 1,164.96 KiB (from 3,183.01 /
1,167.87).

2026-12-17 after the callee merge priced for the outliner and with its floor at 64 B (raw /
gzip -9 -n, unmerged -> priced): `Application` 2,941,070 / 1,054,206 -> 2,931,796 /
1,055,822, `WebMvcApplication` 2,397,488 / 843,317 -> 2,392,285 / 843,565,
hello-mvcfn-spring 2,448,269 / 887,614 -> 2,443,264 / 888,281, mvcfn-spring 2,527,617 /
914,047 -> 2,522,355 / 913,746, spring-proxies 4,629,298 / 1,131,328 -> 4,624,095 /
1,131,519, spring-di at size 1,799,875 / 838,830 -> 1,793,076 / 839,856, its component
1,810,590 / 844,699 -> 1,803,793 / 844,762, spring-boot-webmvc Worker 7,158,931 /
2,444,686 -> 7,097,922 / 2,445,374; Java examples 17 smaller / 14 same / 0 larger, raw
-21,267, size-report 39 rows 15 smaller / 24 same / 0 larger, raw -6,542; ci-spec corpus
size wasi 5,646,637 -> 5,644,228, nowasi 7,366,127 -> 7,363,564, outputs identical.

Done, each with its numbers in `.kb`: a Java structure's accessors name nothing where they
fail, an instance's slots made in the fewer bytes, a place's store and a constant's read one
function each at the size levels (`.kb/defstruct.md`, `.kb/quoted-data.md`), the static
initialization's steps once a program (`.kb/java-frontend.md`), the multiple-value channel's
stores with the unreached bodies left out (`.kb/multiple-values.md`); and a run of
instructions two functions repeat compiled once, at the size levels
(`am.ik.wasm.WasmOutliner`: `.kb/optimize-dead-code-elimination.md`, "A run of instructions,
once", with what was tried and left out). That one has a price outside the first request: a
call wherever a run stood, a warm request 1.23 -> 1.44 ms under node 24 and wasmtime's
compute loops 5 to 23% slower at size. The first request is the baseline's (252 -> 257.5 ms,
medians of 60; the process's CPU 696 -> 681 ms) with the start-up image's own functions kept
whole. On 2026-12-12: the type fold's trap behind a dead block end only where the frame
around needs it (`.kb/wasm-ref-type-fold.md`); at the size levels functions the same but for
their integer constants one body and a boxed last argument boxed by the callee; at every
optimizing level the code no path reaches and the blocks no branch names
(`.kb/optimize-dead-code-elimination.md`).

Plan, in order; each lever measured (rest-controller both mains, hello-mvcfn-spring, the lite
Worker, spring-di, the other Java examples, `size-report`'s rows, the ci-spec corpus: none
larger, the answers the same on the four backends), pushed when it is tested, its bytes
recorded in `.kb`:

1. What the requests never call (2026-12-12, the module before the boxed arguments; body
   bytes by package): Spring `asm` 91,493 B (394 functions), `java.util` 82,361 (913),
   `expression.spel` 72,882 (491), `beans.factory` 58,838 (526), `web.servlet` 48,799 (598),
   the Lisp runtime 45,603 (308), `util` 29,778, `java.time.*` 55,977 (of 66,517), `beans`
   28,301, `java.text` 28,283 (of 28,779), `am.ik.servlet.httpserver` 25,570, `cglib` 34,267.
   A function stays while a call reaches it; the lever is the call that brings a package
   in (`asm`, `spel`, `cglib` and `beans.factory`, reached through the start-up, are
   `.todo/o06`'s).
2. What a run cannot be yet, each by its bytes against the calls a request makes (2.9 M in
   the first request, 47 K in a warm one):
   - Done 2026-12-17: functions the same but for their callees
     (`am.ik.wasm.WasmCalleeParams`, `.kb/optimize-dead-code-elimination.md`, "Functions
     the same but for their callees, one body"): one body taking each varying callee as a
     `(ref null $type)` parameter through `call_ref` / `return_call_ref`, a declarative
     element segment naming the `ref.func`s, each member a stub or gone, and the shake /
     index order / body folder / outliner / I31 arguments / literal table taught the
     element and `call_ref`; `WasmInliner` counts only calls, not `ref.func`. Remeasured
     first on the 2026-12-17 integration: rest-controller `Application` 532 groups / 2,549
     functions / 61,314 body B (491 / 2,061 / 55,398 with no mixed callee signatures),
     hello-mvcfn-spring 449 / 1,962 / 43,895 (416 / 1,561 / 39,173) -- not the 2026-12-12's
     100 / 321 / 24,622 B. Measured (CLI Worker, raw / gzip -9): `Application`
     2,941,070 / 1,054,218 -> 2,927,239 / 1,057,085; hello-mvcfn-spring 2,448,269 /
     887,626 -> 2,440,744 / 889,367 (raw smaller, gzip larger on both); no
     module larger raw except `hello-blobstore/Uploads.java` +14 B (outliner overlap:
     the pass saved 666 B at the shake, the outliner then saved 678 B less); see the .kb
     section for the full range (Spring Workers, spring-proxies, spring-di, examples,
     corpus, size-report).
   - Done 2026-12-17 (third round): the outliner's runs over the member bodies are priced
     (`WasmOutliner.savingByFunction`, charged twice) and `MIN_SAVING` is 64 B; `Uploads.java`
     is back to 254,107 from 254,121 and `Greeting.java` stays 242,958; Java examples 17
     smaller / 14 same / 0 larger, size-report 15 smaller / 24 same / 0 larger. The served
     corpus closed lane (`FetchSpecE2eTest#javaHttpServer`, spring profile) ran on node
     v24.22.3 and wasmtime 51.0.0: 1,280 tests, 0 failures/errors, 26 skipped (native
     precompile shim absent on linux-x86_64 and the corpus's own skips). First-request
     `call_ref` counts: `Application` 19,424 instructions in 9,427 merged-body invocations
     (207 bodies, 423 static sites; top group 2,802), hello-mvcfn-spring 559 in 348 (343
     bodies, 280 sites; top 78); none reaches 10,000, so no group is unmerged on call
     count. Gzip loss recorded (declarative element and DEFLATE stream matches; raw is
     the minimized number). See `.kb/optimize-dead-code-elimination.md` for the numbers.
   - a run that writes a local, a run with two results, a run of 5 body bytes (13.9 KB for
     1.0 M calls more in the first request).
3. The annotated controller's own: the proxies and what of
   `RequestMappingHandlerAdapter`'s resolvers and handlers no request can reach (`java.beans`
   is 3,547 B now). `Application` over hello-mvcfn-spring (2026-12-12): 103,319 / 33,210 with
   both start-ups in the module, 289,901 / 111,800 with both images.
4. Instruction patterns (measured 2026-12-17, rest-controller `Application` 2,952,891 B /
   hello-mvcfn-spring 2,458,084 B, the tree after 2026-12-15/17's levers):
   - a fixnum constant boxed for `ref.eq`: 4,567 sites (`i32.const K; ref.i31; ref.eq`) in
     156 functions, 4,336 sites in 119 functions of o06's `%jdk-*`/`%class-*` tables and
     231 in 37 others (`Response.reason`, spel, time formatters, tiny-json). The tables'
     constants are mostly distinct per arm (sparse over thousands), so a `br_table` over
     one value does not pay there and they are o06's; the non-table chains (`(or (eql x
     K)...)`) are small (the largest 38 sites).
   - Done 2026-12-17: a repeated `i32.const K; ref.i31` pair is one immutable `(ref i31)`
     global and `global.get`s (`am.ik.wasm.WasmI31Constants`, `.kb/optimize-dead-code-
     elimination.md`, "A boxed constant once"): `Application` 2,952,891 / 1,054,754 ->
     2,943,216 / 1,054,316 (573 globals), hello-mvcfn-spring 2,458,084 / 887,263 ->
     2,450,182 / 887,565 (387 globals). A box directly before a `call` of a callee with
     parameters is left to `WasmI31Arguments` (hoisting it too: +105 B).
   - Done 2026-12-17: the top-level `local.get A; local.set B` copies (`am.ik.wasm.
     WasmLocalCopies`, same file, "A copy the forward propagation takes"): of 4,328 copies,
     121 qualify (484 B) on `Application`, 109 (436 B) on hello-mvcfn-spring; `Application`
     2,943,216 / 1,054,316 -> 2,941,070 / 1,054,218, hello-mvcfn-spring 2,450,182 / 887,565
     -> 2,448,269 / 887,626. Copies inside a block need a dominance walk: 255 copies /
     1,020 B on `Application`, 220 / 880 B on hello-mvcfn-spring at most.
   - Done 2026-12-18: the dominance walk over a function's flow graph in `WasmLocalCopies`
     (a copy at any depth whose every read of B it dominates, a `try_table` body's calls
     and throws to its catch labels; `WasmLocalCopiesTest` 3 tests, wasmtime 51.0.0 and
     wasm-tools 1.263.0 validate, `WasmTreeShakerCorpusTest` 2 tests): rest-controller
     Worker 2,930,516 / 1,055,543 -> 2,927,042 / 1,052,799 (-3,474 / -2,744),
     hello-mvcfn-spring Worker 2,419,231 / 876,838 -> 2,415,996 / 875,364 (-3,235 /
     -1,474), spring-proxies Worker 3,845,071 / 1,362,697 -> 3,840,010 / 1,359,908 (-5,061
     / -2,789), spring-boot-webmvc Worker the same bytes (7,080,371 / 2,442,430); the 31
     Java examples at default and size 0 grew (spring-di default -4,299 / -2,949, size
     -3,305 / -1,570); size-report's 39 rows 23 smaller, 16 same, 0 grew. The saving past
     the 1,020 B counted ahead (the copies of the earlier count) has its cause unmeasured.
   - Remaining `ref.i31; call` sites: 697 on `Application` before the hoist (912 on
     2026-12-12), 181 after it (167 hello-mvcfn-spring); the rest are callees called with
     both boxed and unboxed last arguments or runtime callees, where a copy does not pay
     and a stub before the runtime costs the first request.
5. The largest of what the function sizes name outside Spring, and why a request of this
   program reaches it. Measured 2026-12-18 on integration `5eb717508` with `.fold.reached`,
   `.fold.edges`, `.fold.stats=true` and `-Drontolisp.wasm.debug-func-sizes=true`
   (`.kb/startup-image.md`, "What the non-Spring blocks cost and what pulls them"): the
   Worker builds of that tree are `rest-controller` `Application` (start-up kept) 2,922,950 /
   1,052,056 B (code 1,567,780 B in 14,169 functions) and `hello-mvcfn-spring` (size rule,
   start-up kept) 2,411,019 / 873,362 B (code 1,284,416 B in 11,499 functions). In
   `Application`: `java.time` 65,256 B / 615 functions (previous note 69,165 / 640),
   `java.text` 27,521 / 133 (`DecimalFormat` 18,646 / 64, `MessageFormat` 5,228 / 22),
   regex engine 36,619 / 189 + `java.util.regex` 1,314 / 30, `Annotation.annotationType()%v`
   8,782 / 1; `hello-mvcfn-spring`'s kept module 64,481 / 609, 27,529 / 134, 37,515 / 191 +
   1,350 / 33 and 2,627 / 1. What pulls each block (entry edges from outside the region):
   - `java.time` and `java.text`: the reflection tables (`%jdk-methods%3..%9`,
     `%jdk-tests`, `%class-*`) enter 16,619 B and 8,502 B of entry functions; `java.text`
     is 99.9% reachable through them alone. These are `.todo/o06`'s, not touched here.
     Direct entries: `HttpHeaders.<clinit>%run` -> `DateTimeFormatter.patterned`/`withZone`,
     `ZoneId.ofId`, `DecimalFormatSymbols.new`; `java.util.Conversions.Accessor` (`%t`, gated
     by `namesConversion('t')`) -> `DateTimeFormatter.format`, `TemporalAccessor.getLong`/
     `query`; `TimeZone.region`/`host`/`getTimeZone(ZoneId)` ->
     `RegionZone`/`ZoneChanges`; `MessageFormat.format(String,Object[])` from
     `jakarta.servlet` and SpEL's `SpelMessage.formatMessage` -> `DecimalFormat`/
     `ChoiceFormat`.
   - Whole tz data (`zone-rules.txt` 51,178 B + `zone-names.txt` 174,391 B) is embedded
     through `everyRegion`, set not only by `namesHostZone()` but also by dynamic
     `ZoneIdEditor.setAsText`/`TimeZoneEditor.setAsText`/`ZoneId.of(String)`; one trigger
     removed does not turn it off.
   - Regex: Spring's `RegexPathElement`/`AntPathMatcher`/`CaptureVariablePathElement`/
     `StringUtils.parseLocaleString`/`InternalSpelExpressionParser` static init/
     `LogFormatUtils`/`ContentDisposition`/`DataSize`/`UriComponents` and
     `%JAVA-CHAR-COMBO` enter it directly; 7,624 B also reachable through the tables.
   - `Annotation.annotationType()%v`: a `JavaLowering`-generated virtual dispatcher over 267
     `.annotationType()` bodies (222 `...A$NNNN` annotation classes), 23 direct callers + `%jdk-methods`.
   No lever outside the fold in the Java library or runtime Lisp was found in this round:
   the large dependencies are either the o06 reflection tables / tz `everyRegion` data or
   genuine uses of the JDK libraries the same source runs on a JDK. Remaining work: a lever
   through o06's tables (or a smaller `everyRegion` when no dynamic zone call can reach a
   request), or splitting the regex engine's unused paths; measure again after o06's changes.
6. Measure again and go on with what is largest.

Round 5 (2026-12-18): lever 1(b) done, tables carried packed. A reactor module (`--no-wasi`,
whose data segments `WasmDataPack` leaves as written) carries a zone table packed where it
saves over 2,048 B (`ZoneTables.pack`: LZ77 sequences as `WasmDataPack`'s, bits seven to a
char, the byte count in three chars ahead; `rontolisp.internal.ZoneText.decode` reads it,
1,223 B of wasm); `ZoneText.rulesPacked()`/`writtenPacked()`/`readPacked()` are answered
questions so a smaller table stays text. All regions raw: written 53,901 -> 20,434, read
26,831 -> 11,605, rules 46,660 -> 29,616 (127,392 -> 61,655). Workers raw / gzip -9:
rest-controller `Application` 2,922,950 / 1,052,055 -> 2,858,746 / 1,063,573;
hello-mvcfn-spring 2,411,015 / 873,358 -> 2,346,614 / 886,595; rest-controller
`WebMvcApplication` 2,387,663 / 842,994 -> 2,337,748 / 852,187; mvcfn-spring 2,514,643 /
910,186 -> 2,450,196 / 923,544; spring-proxies 4,619,974 / 1,130,879 -> 4,570,059 /
1,140,852; hello-lite and spring-di's four kinds the same bytes (not packed: spring-di's
Preview 1 data would grow 6,348 B raw); 31 Java examples at default and size the same
bytes; size-report's 39 rows the same raw elsewhere. Gzip grows 1-2% on packed Workers
(the packed bytes compress little); raw is the Todo's target. 1(a)/(c): `Step.ZoneText.print`/
`read` are reached (HttpHeaders' `zzz` patterns) so the names tables stay; the dynamic
callers (`ZoneIdEditor.setAsText`, `TimeZone.getDefault`, `TimeZoneEditor.setAsText`) are
statically reached so `everyRegion` stays. Tests: JavaZoneRulesTest, JavaSpecE2eTest,
FetchSpecE2eTest#javaHttpServer (profiles=spring). Remaining: lever 2
(`Annotation.annotationType()%v`, 8,782 B / 267 arms, not attempted); lever 3
(`HttpHeaders.<clinit>%run`, `java.util.Conversions.Accessor` `%t`, `MessageFormat.format`,
not attempted); spring-boot-webmvc Worker not measured this round (needs snapshot install
and two 8-minute package builds).

`.todo/o06`'s, reported and not made here (2026-12-12): a `%class-object` call with a
constant class id, a global's read instead (some 14 KB); the dispatchers' `br_table` arms
that repeat (262 arms, 4.8 KB). 2026-12-11: Spring's `asm` 100,834 B (508
functions), `expression` 81,880 (647) and `cglib` 38,561 (444) still reached; the tables over
the class objects (`%class-members%placed%rest` 34,196 B, `%jdk-methods` 53,258 in nine
functions, `%string` 23,388, `%equals` 18,418, `%hash` 17,997); the global stores of a
table's initialization (`call; global.set` runs, 8,272 pairs on 2026-12-10); the data, 45%
of the module; and the start-up image's decoder, whose arithmetic is the generic helpers'
(some 600 K additions through `FUNC_RAT_ADD` in an instance's first request: typed, it
would be faster and could be outlined as any function is, 11.6 KB).

Constraints: provenance rules of `.kb/java-frontend-provenance.md`. `eval/StartupFold`, the
reflection tables' texts, the intern rows and the literals are `.todo/o06`'s: a lever found
there is reported, not made. An output without `closed` changes only where a lever is a pure
size win. No lever that makes the first request slower (node 24, recorded). Redeploy
`rontolisp-rest-controller` only when the module is smaller, then check the 15 requests on
the public URL.

Round 6 (2026-12-18): Plan 5's levers 2 and 3, the spring-boot-webmvc number, and the
packed tables' gzip measured.
- 0. spring-boot-webmvc Worker (`mvn package`, `target/worker/worker.wasm`, raw / gzip -9)
  around 494f23780: 38a0da76b 7,071,975 / 2,438,086 -> 494f23780 7,056,266 / 2,472,719
  (raw -15,709, gzip +34,633). In `.kb/java-frontend.md`, "A table carried packed".
- 2 (item 1 here). Done: annotation classes of many annotations share one `annotationType()`
  (`.kb/java-frontend.md`, "Annotation classes of many annotations share one
  `annotationType()`"). The dispatcher was `structureDispatch`'s two searches, not the
  bodies (class-value arms grew the 143-arm probe +187 B). A program writing 64 or more
  annotation classes (JavaClasses.ANNOTATIONS_BASE) is lowered again: the generated classes
  extend `Annotations.Base` whose constructor stores the annotation type's class literal
  and whose `annotationType()` reads it; the dispatcher is gone (probe 4,112 -> 112 B).
  Below 64 unchanged (unconditional base grew guestbook size +173, uploads default +175).
  Workers raw / gzip -9: rc-app-image 2,858,746 / 1,063,573 -> 2,852,540 / 1,059,926,
  rc-webmvc -3,417 / -2,341, spring-proxies -3,418 / -2,471, spring-di 3,637,182 /
  1,072,159 -> 3,624,015 / 1,064,278 (size 1,794,496 / 842,472 -> 1,782,460 / 835,259,
  component -13,355 / -6,463, size component -12,121 / -6,828); hello-mvcfn-spring,
  mvcfn-spring, hello-lite same (below 64); Java examples 31 at default and size only
  spring-di smaller (-6,819 / -3,256; -7,051 / -2,999), 0 larger; size-report 39 rows same;
  spring-boot-webmvc Worker (`mvn package`) 7,056,266 / 2,472,719 -> 7,048,307 / 2,456,950. Tests: JavaLoweringTest 16, JavaSpecE2eTest 986, FetchSpecE2eTest#javaHttpServer
  (profiles=spring), JavaZoneRulesTest 2, PathCitationTest 10, SourceLanguageSeamTest 3,
  JavadocLinkTest 1, PackageCycleTest 3.
- 3 (item 2 here). Not done, measured: the edges of `5eb717508` show direct-only bytes
  828 B / 5 functions of `java.time` (tables reach 50,103 of 64,303) and 0 of `java.text`
  (tables 4,235 of 27,521) for `HttpHeaders.<clinit>%run`, `Conversions.Accessor`,
  `MessageFormat.format`; no worthwhile cut outside o06's tables
  (`.kb/startup-image.md`).
- Zone packing gzip: the packed stream is at its byte entropy (all-regions text 127,323 B,
  gzip 39,559 -> packed 57,507 chars, entropy 6.55 bits/B, lower bound 47,097, gzip 47,224);
  DEFLATE cannot shrink it in this encoding. An entropy-coded LZ77 (static Huffman tokens)
  would take raw to ~40 KB and gzip back to ~40 KB; not attempted.

Round 7 (2026-12-18): the Worker data pack measured for the decision; no default output
changed, nothing of the prototype is in the product. Artefacts:
`.todo/artefacts/o23-worker-data-pack-and-huffman/` (`HuffmanPack.java`, the local
`force-data-pack.patch`). Table and conditions: `.kb/optimize-dead-code-elimination.md`,
"The initial memory, packed".
- Existing `WasmDataPack` in the compiler pipeline for `--no-wasi` (also WIDE layouts, wide
  intern rows), raw / gzip -9 -n: rest-controller `Application` 2,852,540 / 1,059,915 ->
  2,244,411 / 1,106,931; hello-mvcfn-spring 2,346,614 / 886,583 -> 1,867,327 / 931,820;
  mvcfn-spring 2,450,196 / 923,532 -> 1,955,537 / 972,479; spring-proxies 4,566,641 /
  1,138,369 -> 2,186,927 / 1,120,845; spring-boot-webmvc Worker 7,048,481 / 2,457,756 ->
  5,327,948 / 2,590,453. Raw -20.2..-52.1%; gzip +4.4..+5.4% on four, -1.5% on
  spring-proxies. First-request CPU (node 24.22.3, 15 fresh processes, rotated, load
  average 55-128 from parallel work) paired median +5..+13 ms. spring-boot-webmvc `mvn
  package` 654 -> 820 s.
- Static-Huffman LZ77 prototype over the whole data image (same greedy LZ77, RFC 1951-style
  length/distance codes, canonical per-module Huffman, 468 B header, bit-at-a-time wasm
  decoder; not zone-table-only): raw 2,156,602 / 1,107,716; 1,791,247 / 932,647;
  1,875,010 / 971,225; 2,074,485 / 1,136,038; 5,132,791 / 2,615,227. Further raw
  -76..-195 KB (-3.7..-5.1% of the LZ4 module); gzip -1.3..+24.8 KB from LZ4; decoder wasm
  1,004 / 1,006 B against 297 / 300 B; first-request CPU +36..+58 ms paired median on the
  four (hello 432.3 vs 369.7; rc 680.9 vs 644.7; mvcfn 592.4 vs 547.0; proxies
  263.1 vs 205.4), +146 ms spring-boot-webmvc (1,399.6 vs 1,255.3). The bit-at-a-time
  decoder is the prototype's cost; a table-driven decoder was not attempted.
- Caveat: the spring-proxies Worker measured is the CLI build without the AOT initializer;
  every variant answers 500 after start-up.
- Judgement pending: whether to enable data packing for `--no-wasi` (raw down by 20-55%,
  gzip limit on Workers, first-request CPU and package time), and whether the existing LZ4
  at +5..13 ms first-request CPU suffices or a table-driven Huffman could win further raw.
  No code in integration; prototype tests were not run on the product paths.

Round 8 (2026-12-18): item 1 done and pushed; item 2 measured (no waste); item 3 table-driven
Huffman prototype measured, judgement pending.
- 1. `packsData()` is `!serve`: every `--no-wasi` module packs its initial memory with
  `WasmDataPack`, and keeps PACKED layout records and intern rows (WIDE grew the modules under
  `MIN_SAVING`: hello-java +183 B, Calc +181, httpbin +2,767, httpbin component core +2,612, and
  was 4,997 B larger on rc-app-image even packed: 2,234,510 against 2,229,513). Zone-table packing
  removed (`ZoneTables`, `ZoneText`, `packsZone`): `WasmDataPack`'s LZ4 of the text is smaller
  than pre-packed chars packed again (all regions 55,393 against 61,445 B) and needs no decoder.
  Workers raw / gzip -9 -n: rc-app-image 2,852,540 / 1,059,914 -> 2,229,513 / 1,089,083;
  rc-webmvc 2,334,331 / 849,834 -> 1,867,840 / 873,396; hello-mvcfn-spring 2,346,614 / 886,583 ->
  1,842,501 / 909,959 (size 5,780,123 / 1,711,087 -> 5,231,091 / 1,734,827); lite 303,082 /
  117,266 -> 266,022 / 116,933; mvcfn-spring 2,450,196 / 923,532 -> 1,929,708 / 946,648;
  spring-proxies 4,566,641 / 1,138,369 -> 2,164,734 / 1,101,337; spring-di 4 kinds unchanged;
  spring-boot-webmvc Worker (`mvn package`) 7,048,481 / 2,457,756 -> 5,252,178 / 2,513,986;
  31 Java examples default and size 1 smaller / 30 same / 0 larger (raw -40,479 each);
  size-report 39 rows 16 smaller / 23 same / 0 larger (raw -9,657,540, gzip -280,846). Tests:
  WasmDataPackTest 1, WasmExportCompilerTest 61, JavaZoneRulesTest 2, JavaLoweringTest 16,
  WasmImportCompilerTest 43, WasmReactorResponseBodyE2eTest 1, WasmHostFetchBodyE2eTest 1,
  WasmTreeShakerCorpusTest 2, JavaSpecE2eTest 986, FetchSpecE2eTest#javaHttpServer
  (profiles=spring) 1,280 (26 skipped), DocExamplesTest 4,731 (1 skipped), PathCitationTest 10;
  7,134 tests in all, 0 failures/errors.
- 2. `mvn package` 654 -> 820 s (2026-12-17, load average 55-128): the logs put the delta in the
  worker wasm compile (4m43s -> 7m16s; component 6m05s -> 6m19s). `WasmDataPack.pack` alone on the
  7,048,481 B module takes 0.16-0.48 s. Same worker compile standalone (`/usr/bin/time -v`):
  before 956.34 user + 41.00 sys = 997.34 s CPU, wall 5:15.78; after 947.05 + 33.53 = 980.58 s
  CPU, wall 5:21.54 (load 24.5); after plugin package 1,885.87 s CPU, wall 10:28.69 (bare round 7
  10:51). spring-boot-webmvc sets `startupImage=true` (one compile, no size-rule double compile);
  Workers without it compile two programs on two threads, each packing once (0.2-0.5 s). No
  duplicated work to remove; the wall difference was contention.
- 3. Table-driven Huffman (`HuffmanTablePack.java`, artefacts): one 15-bit direct table per tree
  built at start-up into an `i32` GC array; same bitstream as round 7; decoder 1,288 / 1,293 B
  (bit-at-a-time 1,004 / 1,006, LZ4 297 / 300). Raw / gzip -9 -n LZ4 -> table: rc-app-image
  2,229,513 / 1,089,083 -> 2,145,314 / 1,093,644; hello-mvcfn-spring 1,842,501 / 909,959 ->
  1,770,707 / 910,984; mvcfn-spring 1,929,708 / 946,648 -> 1,853,915 / 948,026; spring-proxies
  2,164,734 / 1,101,337 -> 2,057,982 / 1,118,454; spring-boot-webmvc 5,252,178 / 2,513,986 ->
  5,075,462 / 2,548,764. Raw -3.4..-4.9%, gzip +1.0..+34.8 KB, decoder +991 B. First-request CPU
  (node 24.22.3, 15 fresh processes rotated, load 4.4-6.6, median LZ4 / table): 587.5 / 598.6,
  302.3 / 313.7, 408.1 / 444.8, 179.6 / 201.8, 1,089.6 / 1,145.1 ms (+11.1..+55.6 ms; the
  bit-at-a-time decoder was +36..+146 ms). Judgement pending (not in product); numbers also in
  `.kb/optimize-dead-code-elimination.md`.
