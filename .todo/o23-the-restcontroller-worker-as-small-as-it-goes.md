# The `@RestController` Worker: the module as small as it goes

Difficulty: High

Goal: `examples/cloudflare-workers/rest-controller` (`--no-wasi --host-output
--optimize=closed`, Spring Framework's own spring-webmvc 7.1.0) with the fewest raw bytes;
`gzip -9` recorded beside it and not what pays. The source stays the one a JDK runs and the
15 answers stay the JDK's (`FetchSpecE2eTest#javaHttpServer`, `-Drontolisp.fetch-spec.profiles=spring`).

Measured 2026-12-10 on `3aa6ba4cf` (raw / gzip -9, B):

| module | bytes | code (functions) | data | globals |
|---|---|---|---|---|
| rest-controller `Application` | 5,384,146 / 1,580,883 | 3,464,711 (20,214) | 1,824,564 | 73,919 |
| rest-controller `WebMvcApplication` | 6,375,603 / 1,837,417 | 4,088,873 (23,665) | 2,174,361 | 87,965 |
| hello-mvcfn-spring | 5,201,103 / 1,538,607 | 3,317,182 (19,428) | 1,790,936 | 72,819 |
| hello-mvcfn-one-source (lite) | 531,955 / 175,271 | 412,523 (2,090) | 109,469 | 7,249 |
| spring-di (Preview 1, default level) | 4,170,427 / 1,470,936 | | | |

- **Against hello-mvcfn-spring: +183,043 / +42,276** (code +147,529, data +33,628). By
  function name (`-Drontolisp.wasm.debug-func-sizes`): only here 148,702 B -- Spring MVC's
  `web.servlet.mvc` 43,833 (308 functions), `web.bind.annotation` 10,667, the annotation
  instances of `HelloController`'s members 14,183 (64 functions: an `equals` of 933 B and a
  `hashCode` of 577 B each use), `SynthesizedMergedAnnotationInvocationHandler` 9,259,
  `CorsConfiguration` 6,525, `web.servlet.handler` 6,131, `ReentrantReadWriteLock` 5,229,
  tiny-json some 10,000, the five proxy classes some 1,500 each --, the tables over the
  class objects +34,552, WebMvc.fn's own -36,710.
- **hello-mvcfn-spring against the lite one: 9.8x**, which is `.todo/o06`'s (the start-up
  image and its fold, the reflection tables' texts, the intern rows, the literals).
- **What every Java program on a large library pays, measured on `Application`'s module**
  (none of it in `.todo/o06`'s list):
  1. A structure accessor's failure names itself: 3,446 accessor names as strings in the
     data (some 67 B each with their global and row) and 1,092 type symbols, read only by a
     report no Java program shows (a `null` receiver is the `NullPointerException`, whatever
     the name). The 2,964 reader functions (some 45 B) differ by those names alone: one
     failure for all of them and the identical-body fold leaves one a slot index.
  2. A field store through anything but `this` is written in line, 1,909 sites of some 47 B.
  3. A lazy class's static initialization writes JLS 12.4.2's whole procedure in line:
     198 `<clinit>` of 980 B or more around a body of a few bytes (194 KB).
  4. `%obj-new` stores `nil` into an array it made of `nil`: 5,419 stores of 11 B.
  5. Every `throw` builds `#'Throwable.toString` in line: 2,413 sites of 21 B.
  6. A cast the type fold decided keeps its blocks and its miss: 2,736 sites of some 9 B.
  7. The multiple-value channel: 6,022 stores for 186 reads.

Plan, in order; each lever measured (rest-controller both mains, hello-mvcfn-spring, the lite
Worker, spring-di, the other Java examples: none larger, the answers the same on the four
backends), pushed when it is tested, its bytes recorded in `.kb`:

1. The accessors' failure (1 above), then the stores (2).
2. `%obj-new`'s `nil` stores (4) and the fold's leftovers (6).
3. The static initialization as one function of the library and a body a class (3).
4. The `throw` sites (5).
5. The channel's stores at `closed` (7): which reads keep them.
6. The annotated controller's own: an annotation's `equals` / `hashCode` / `toString` once
   for every annotation class, the proxies, `java.beans` (+85 KB measured) and what of
   `RequestMappingHandlerAdapter`'s resolvers and handlers no request can reach.
7. Measure again and go on with what is largest.

Constraints: provenance rules of `.kb/java-frontend-provenance.md`. `eval/StartupFold`, the
reflection tables' texts, the intern rows and the literals are `.todo/o06`'s: a lever found
there is reported, not made. An output without `closed` changes only where a lever is a pure
size win. No lever that makes the first request slower (node 24, recorded). Redeploy
`rontolisp-rest-controller` only when the module is smaller, then check the 15 requests on
the public URL.
