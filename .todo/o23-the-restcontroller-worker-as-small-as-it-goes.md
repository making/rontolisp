# The `@RestController` Worker: the module as small as it goes

Difficulty: High

Goal: `examples/cloudflare-workers/rest-controller` (`--no-wasi --host-output
--optimize=closed`, Spring Framework's own spring-webmvc 7.1.0) with the fewest raw bytes;
`gzip -9` recorded beside it and not what pays. The source stays the one a JDK runs and the
15 answers stay the JDK's (`FetchSpecE2eTest#javaHttpServer`, `-Drontolisp.fetch-spec.profiles=spring`).

Measured (raw / gzip -9, B): the tree of 2026-12-10 before the first five levers, with
them, and 2026-12-11 with the size level's repeated runs:

| module | before | five levers | repeated runs |
|---|---|---|---|
| rest-controller `Application`, its start-up run where it is compiled (kept by the size rule, asked for by `build.sh`) | | 4,222,989 / 1,387,351 | 3,583,359 / 1,306,100 |
| the same, its start-up left to the module | 5,119,628 / 1,562,926 | 4,317,655 / 1,381,352 | 3,643,183 / 1,299,279 |
| rest-controller `WebMvcApplication` (left to the module) | 6,349,086 / 1,829,046 | 5,092,001 / 1,610,035 | 4,313,863 / 1,512,288 |
| hello-mvcfn-spring | 4,646,666 / 1,416,391 | 3,874,039 / 1,272,330 | 3,293,933 / 1,195,452 |
| hello-mvcfn-one-source (lite) | 461,400 / 155,353 | 419,178 / 145,911 | 336,138 / 135,248 |
| spring-di (Preview 1, default level) | 4,123,154 / 1,444,858 | 3,772,307 / 1,342,163 | 3,772,305 / 1,342,157 (no size level: unchanged) |

`Application` on 2026-12-11: code 1,899,964 B in 17,239 functions (1,940 of them runs), data
1,623,701 B, globals 40,699 B: the data is 45% of the module now. Deployed 2026-12-11
(`wrangler deploy` 3,505.12 KiB / gzip 1,293.68 KiB, the day before 4,129.76 / 1,373.36): the
15 answers the JDK's; hello-mvcfn-spring's Worker the same day, 3,222.48 KiB / gzip
1,184.26 KiB (3,788.99 / 1,255.21).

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
whole.

Plan, in order; each lever measured (rest-controller both mains, hello-mvcfn-spring, the lite
Worker, spring-di, the other Java examples, `size-report`'s rows, the ci-spec corpus: none
larger, the answers the same on the four backends), pushed when it is tested, its bytes
recorded in `.kb`:

1. Count the code again behind the repeated runs
   (`-Drontolisp.wasm.debug-func-sizes`; the numbers below are 2026-12-10's, before them):
   which of the patterns and functions named here still stand.
2. What a run cannot be yet, each by its bytes against the calls a request makes (2.9 M in
   the first request, 47 K in a warm one): two functions the same but for a constant or a
   callee (the constant a parameter: an annotation's `equals` / `hashCode` / `toString` once
   for every annotation class would be this, `Annotation.annotationType()%v` alone was
   10,468 B), a run that writes a local, a run with two results, a run of 5 body bytes.
3. A cast the type fold decided keeps its blocks and its miss (2,736 sites of some 9 B).
4. The annotated controller's own: the proxies, `java.beans` and what of
   `RequestMappingHandlerAdapter`'s resolvers and handlers no request can reach. With both
   start-ups in the module `Application` is 106,867 / 34,911 over hello-mvcfn-spring.
5. Instruction patterns counted on `Application`'s module of 2026-12-10: a fixnum constant
   boxed for a call (`local.get; i32.const; ref.i31; call`, 12,984 sites) or for `ref.eq`
   (7,347: a chain of them over one value is a `br_table`), `local.get A` behind the value a
   `local.set B` takes (some 27 KB), an `unreachable` behind a tail call's `end` (5,937).
6. The largest of what the function sizes name outside Spring, and whether a request of
   this program reaches it: `java.time.format` 47,707 B with `java.text.DecimalFormat`
   23,600, `java.time.zone` 14,093 and `java.time.temporal` 11,782; the regex engine 69,692;
   `ObjectUtils.arrayEquals` 11,857.
7. Measure again and go on with what is largest.

`.todo/o06`'s, reported and not made here: Spring's `asm` 140,296 B (429 functions),
`expression` 122,340 (656) and `cglib` 48,893 (428) still reached; the tables over the class
objects (`%class-members%placed%rest` 41,743 B, `%jdk-methods` 65,140 in nine functions,
`%equals` 21,264, `%hash` 20,951, `%string` 26,633, `%initialization` 18,324); the global
stores of a table's initialization (`call; global.set` runs, 8,272 pairs); the data, 45% of
the module; and the start-up image's decoder, whose arithmetic is the generic helpers'
(some 600 K additions through `FUNC_RAT_ADD` in an instance's first request: typed, it
would be faster and could be outlined as any function is, 11.6 KB).

Constraints: provenance rules of `.kb/java-frontend-provenance.md`. `eval/StartupFold`, the
reflection tables' texts, the intern rows and the literals are `.todo/o06`'s: a lever found
there is reported, not made. An output without `closed` changes only where a lever is a pure
size win. No lever that makes the first request slower (node 24, recorded). Redeploy
`rontolisp-rest-controller` only when the module is smaller, then check the 15 requests on
the public URL.
