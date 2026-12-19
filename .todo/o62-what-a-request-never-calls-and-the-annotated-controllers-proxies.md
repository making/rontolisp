# What a request never calls, and the annotated controller's proxies against its resolvers

Difficulty: High

The rest of `o23`'s plan, cut out when `o23` closed (2026-12-19). Goal:
`examples/cloudflare-workers/rest-controller` (`--no-wasi --host-output
--optimize=closed`, Spring Framework's own spring-webmvc 7.1.0) with the fewest raw bytes;
`gzip -9` recorded beside it. The source stays the one a JDK runs and the 15 answers stay the
JDK's (`FetchSpecE2eTest#javaHttpServer`, `-Drontolisp.fetch-spec.profiles=spring`). No lever
that makes the first request slower (node 24, recorded).

Measured 2026-12-19 at `700ed0c5b` (raw / gzip -9 -n -B; `rest-controller` `Application`,
start-up kept): 2,156,950 / 1,055,989; `WebMvcApplication` 1,819,665 / 851,898;
hello-mvcfn-spring 1,779,294 / 879,482 (size 5,122,252 / 1,714,347); lite 258,563 / 113,350;
spring-di 3,564,646 / 1,040,135 (size 1,668,593 / 802,267; component 3,577,001 / 1,045,471;
size component 1,679,826 / 807,445); spring-boot-webmvc Worker (`mvn package`)
5,091,245 / 2,463,613 before this round's merge at `edb47df19`. Everything measured in
`o23`'s rounds is in `.kb/optimize-dead-code-elimination.md` and the notes it links.

1. **Plan 1: what the requests never call.** Body bytes by package are in `o23`'s anatomy
   (2026-12-18, `07301367d`, `-Drontolisp.wasm.debug-func-sizes`): `Application` 2,229,512 B
   had code 1,575,671 (bodies 1,558,757 in 14,398 functions), data 594,387, globals 41,188.
   Bodies outside the reflection tables: SpEL 71,171; web.servlet 69,054; beans.factory
   58,767; java.util 145,412 / 1,747; java.time 64,279 / 602; regex 36,642; java.text 27,519;
   cglib 9,989. The tables (`%jdk-*`/`%class-*` 125,781) and the start-up image's loader
   (`_func_326` 27,856) belong to o06, not here. What a request does not run still needs a
   dynamic call counter per function (node 24): the packages are statically reachable through
   the tables and the start-up.
2. **Plan 3: the annotated controller's own.** Not yet measured split proxies vs resolvers:
   2026-12-18 `Application` bodies 1,558,757 against hello-mvcfn-spring 1,284,713 = 274,044 B
   more; 2026-12-12 `Application` over hello-mvcfn-spring 103,319 / 33,210 with both
   start-ups in the module, 289,901 / 111,800 with both images; java.beans 3,547 B. Split
   what the annotated controller adds (handler mapping and adapter, argument resolvers, the
   annotations' synthesis, proxies) by function bodies and measure each share.

Exit condition: when two consecutive levers each shrink `Application`'s raw size by less than
0.5 % (of its raw bytes at the time), record the numbers and the reason in
`.kb/optimize-dead-code-elimination.md` and close this todo: remove the todo file in one
commit, then add its row to `.todo/history/2026-12.md` in the next.
