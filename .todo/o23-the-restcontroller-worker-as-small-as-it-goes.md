# The `@RestController` Worker: the module as small as it goes

Difficulty: High

Goal: `examples/cloudflare-workers/rest-controller` (`--no-wasi --host-output
--optimize=closed`, Spring Framework's own spring-webmvc 7.1.0) with the fewest raw bytes;
`gzip -9` recorded beside it and not what pays. The source stays the one a JDK runs and the
15 answers stay the JDK's (`FetchSpecE2eTest#javaHttpServer`, `-Drontolisp.fetch-spec.profiles=spring`).

Measured 2026-12-10 (raw / gzip -9, B), the tree before the five levers below against the
tree with them:

| module | before | now |
|---|---|---|
| rest-controller `Application`, as the compiler decides | 5,119,628 / 1,562,926 | 4,317,655 / 1,381,352 |
| rest-controller `Application`, as `build.sh` compiles it | | 4,222,989 / 1,387,351 |
| rest-controller `WebMvcApplication` | 6,349,086 / 1,829,046 | 5,092,001 / 1,610,035 |
| hello-mvcfn-spring | 4,646,666 / 1,416,391 | 3,874,039 / 1,272,330 |
| hello-mvcfn-one-source (lite) | 461,400 / 155,353 | 419,178 / 145,911 |
| spring-di (Preview 1, default level) | 4,123,154 / 1,444,858 | 3,772,307 / 1,342,163 |

`Application` as the compiler decides: code 2,713,570 B in 16,590 functions, data
1,535,573 B, globals 51,184 B. Deployed 2026-12-10 (`wrangler deploy` 4,129.76 KiB / gzip
1,373.36 KiB): the 15 answers the JDK's, a request that makes the instance 142-255 ms CPU.

Done, each with its numbers in `.kb`: a Java structure's accessors name nothing where they
fail, an instance's slots made in the fewer bytes, a place's store and a constant's read one
function each at the size levels (`.kb/defstruct.md`, `.kb/quoted-data.md`), the static
initialization's steps once a program (`.kb/java-frontend.md`), the multiple-value channel's
stores with the unreached bodies left out (`.kb/multiple-values.md`: the Worker keeps no
clear). No program is larger for them (`.kb/defstruct.md`, "An instance's construction and
stores").

**The start-up image's guard now declines `Application`** (`.kb/startup-image.md`, "The
image": the size guard): its forms weigh 18,982,700 as they came and 19,027,773 from the heap (+0.24%; it
passed by 0.29% before), since the levers shrank code the fold would have removed. Asked for
(`-Drontolisp.startup-image=true`, which the Worker's `build.sh` passes) the module is
94,666 B smaller and 5,999 B larger compressed, and an instance's first request under node
24 takes 243-282 ms for 310-366. The guard weighs as gzip does and is `.todo/o06`'s: whether
it should weigh raw bytes, which is what this item counts, is to be decided there.

Plan, in order; each lever measured (rest-controller both mains, hello-mvcfn-spring, the lite
Worker, spring-di, the other Java examples, `size-report`'s rows, the ci-spec corpus: none
larger, the answers the same on the four backends), pushed when it is tested, its bytes
recorded in `.kb`:

1. A cast the type fold decided keeps its blocks and its miss (2,736 sites of some 9 B before
   the levers; count again).
2. The annotated controller's own: an annotation's `equals` / `hashCode` / `toString` once
   for every annotation class (`Annotation.annotationType()%v` alone is 10,468 B), the
   proxies, `java.beans` and what of `RequestMappingHandlerAdapter`'s resolvers and handlers
   no request can reach. With both start-ups in the module `Application` is 134,263 /
   33,829 over hello-mvcfn-spring.
3. Instruction patterns counted on `Application`'s module of 2026-12-10: a fixnum constant
   boxed for a call (`local.get; i32.const; ref.i31; call`, 12,984 sites) or for `ref.eq`
   (7,347: a chain of them over one value is a `br_table`), `local.get A` behind the value a
   `local.set B` takes (some 27 KB), an `unreachable` behind a tail call's `end` (5,937).
4. The largest of what the function sizes name outside Spring
   (`-Drontolisp.wasm.debug-func-sizes`), and whether a request of this program reaches it:
   `java.time.format` 47,707 B with `java.text.DecimalFormat` 23,600, `java.time.zone` 14,093
   and `java.time.temporal` 11,782; the regex engine 69,692; `ObjectUtils.arrayEquals` 11,857.
5. Measure again and go on with what is largest.

`.todo/o06`'s, reported and not made here: Spring's `asm` 140,296 B (429 functions),
`expression` 122,340 (656) and `cglib` 48,893 (428) still reached; the tables over the class
objects (`%class-members%placed%rest` 41,743 B, `%jdk-methods` 65,140 in nine functions,
`%equals` 21,264, `%hash` 20,951, `%string` 26,633, `%initialization` 18,324); the global
stores of a table's initialization (`call; global.set` runs, 8,272 pairs); the data, 36% of
the module.

Constraints: provenance rules of `.kb/java-frontend-provenance.md`. `eval/StartupFold`, the
reflection tables' texts, the intern rows and the literals are `.todo/o06`'s: a lever found
there is reported, not made. An output without `closed` changes only where a lever is a pure
size win. No lever that makes the first request slower (node 24, recorded). Redeploy
`rontolisp-rest-controller` only when the module is smaller, then check the 15 requests on
the public URL.
