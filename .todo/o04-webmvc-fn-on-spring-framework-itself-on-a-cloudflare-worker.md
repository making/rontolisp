# WebMvc.fn on Spring Framework itself, on a Cloudflare Worker

Difficulty: High

Goal: `examples/java/hello-mvcfn` and then `examples/java/mvcfn` compiled against Spring
Framework's own `spring-webmvc` 7.1.0 (from its sources jars, as `examples/java/spring-di`
compiles `spring-context`), not `webmvc-fn-lite`, deployable as a Cloudflare Worker: `--no-wasi
--host-output --optimize=size --emit-worker-entry`, as
`examples/cloudflare-workers/hello-mvcfn-one-source/build.sh` builds the lite one. The bundle
limit is 3 MB gzip on the Free plan (`size-report/results/cloudflare-workers.md`); a Worker's
start-up has its own limit, measured under `wrangler dev`.

Measured 2026-12-07 on develop `2d6398133`: `HelloMvcfn.java` with `--java-source-path
servlet-httpserver/src/main/java --java-source-dep jakarta.servlet:jakarta.servlet-api:6.1.0
--java-source-dep org.springframework:spring-webmvc:7.1.0` and the flags above stops at the first
error after 5 s:
`spring-web-7.1.0-sources.jar!/org/springframework/http/ReadOnlyHttpHeaders.java:177`,
"inference variable R has incompatible bounds" --
`stream().map(SimpleImmutableEntry::new).collect(Collectors.collectingAndThen(Collectors.toCollection(LinkedHashSet::new), Collections::unmodifiableSet))`,
reached from `DefaultServerResponseBuilder.body(Object)`. On 2026-11-22 the same application's
reach was 282 refusals in 5,565 methods and at least 11.6 MB (`.kb/webmvc-fn-lite.md`, "Spring
Framework measured"); spring-di (`spring-context`) has compiled since 2026-11-30, at 5.5 MB with
`--optimize=size`.

1. **A census**: every error and refusal the two programs meet, not the first one (the census
   tools of `.kb/java-frontend.md`, "A census of a library"); classed as the front end's
   (inference, a language shape), the Java library's (a JDK class or member the subset lacks),
   or a host's (what a Worker does not give: `examples/cloudflare-workers/hello-servlet-one-source`).
2. **Fix the front end's and the library's** in the order of what they unblock, each a JDK's
   answer pinned in the java-spec cases, the four backends alike. What a JDK names and the
   program never runs stays a warning, as spring-di's.
3. **Run**: `hello-mvcfn` on the interpreter, the JVM, a component under `wasmtime serve`, and a
   Worker under `wrangler dev` (`FetchSpecE2eTest`), answering what the JDK
   answers on `-Pspring`; then `mvcfn`'s routes (JSON by tiny-json, path variables, the error
   handler).
4. **Size**: raw and gzip of the Worker module against the 3 MB limit; what the program reaches
   of Spring by kind, and what keeps the largest alive; the levers shared with spring-di's
   (`.todo/o03-spring-di-the-wasm-as-small-as-it-goes.md`).
5. **The example**: a Worker example on Spring Framework itself beside
   `hello-mvcfn-one-source` (its `build.sh` with the Spring dependency), `doc/{en,ja}` saying
   what it is, its size and limits.
6. **Deploy**: `npx wrangler deploy` from the example's directory (wrangler 4 is logged in on
   this host with Workers write access, checked 2026-12-07) and the routes answered by the
   deployed Worker's URL, as under `wrangler dev`. Record the start-up the platform reports.
   Never put the account's e-mail or id in the tree.
