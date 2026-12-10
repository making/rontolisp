# A `@RestController` on Spring Framework, as a Cloudflare Worker

Difficulty: Medium

Depends on: o14 (annotation arrays), o15 (proxies), o17 (`java.beans`). o16 (`-parameters`)
lets the example drop the names in its annotations; without it they stay. Size work beyond
what this item measures depends on o06.

Goal: an example of Spring MVC's annotated controllers on spring-webmvc 7.1.0 itself, compiled
from its sources jars like hello-mvcfn-spring, answering as a JDK does on the interpreter, the
JVM, the component and a `--no-wasi --optimize=closed` Worker module (`wrangler dev`, then
deployed): `@GetMapping` returning a `String`, `@PathVariable`, `@RequestParam` with a default
and a conversion that fails, `@RequestBody` and a JSON answer as tiny-json's `JsonNode` /
`JsonObject` and as a `Map<String, Object>`, an `@ExceptionHandler`, a 404 and a 415. JSON is
tiny-json's (the user's decision, 2026-12-10): no binding of the program's classes by Jackson.

Measured 2026-12-10 (`.kb/webmvc-fn-lite.md`, "Annotated controllers"; the probe's shape is
this example's): with the prerequisites stood in for, the Worker module is 5,344,332 B /
gzip -9 1,557,870 (hello-mvcfn-spring's 5,143,785 / 1,512,472), the first request of an
instance under node 24 318-327 ms (245-257), later ones 2-12 ms; the JVM jar 4,992,073 B.

The bootstrap that worked, no `@EnableWebMvc` (that is o19): a `StaticWebApplicationContext`
holding the controller (`registerBean(.., Controller::new)`), a `RequestMappingHandlerMapping`
under `DispatcherServlet.HANDLER_MAPPING_BEAN_NAME` and a `RequestMappingHandlerAdapter` given
`StringHttpMessageConverter`, `ByteArrayHttpMessageConverter` and the tiny-json converter
(`setMessageConverters`), the servlet registered with servlet-httpserver's builder,
`loadOnStartup(1)`. Its metadata: hello-mvcfn's twelve `reflection` entries and two
`resources`, plus `AbstractHandlerMethodMapping$EmptyHandler`,
`RequestMappingInfoHandlerMapping$HttpOptionsHandler` and `$HttpHeadQueryHandler`, plus o15's
five `proxy` entries (`native-image-agent` on the JDK run lists them).

1. **The converter** (the example's, as mvcfn's `TinyJsonHttpMessageConverter`; tiny-json stays
   free of Spring): `AbstractHttpMessageConverter<Object>` supporting `JsonNode`, `JsonObject`,
   `JsonArray`, `Map` and `List` (not `AbstractJsonHttpMessageConverter`, which claims every
   class). A `Map`/`List` read needs tiny-json's values as plain Java values and back; decide
   whether that bridge belongs in tiny-json (the user's library: a change and a release are
   allowed, the version the examples use bumped) and which numbers it answers (Jackson's untyped
   binding: `Integer`, `Long`, `BigInteger`, `Double`) -- measure what `java.math` costs the
   module first (`.kb/webmvc-fn-lite.md`, "Sizes and where the bytes go": ~80 KB) and record it.
2. **The example**: a Maven project under `examples/java/` (Spring Framework only: no lite
   module has annotated controllers), its metadata in `src/main/resources`, a `README.md`; a
   Worker directory under `examples/cloudflare-workers/` whose `build.sh` compiles it as
   hello-mvcfn-spring's does; `examples/examples.yaml`.
3. **Pinned**: the served corpus (`java-http-server-spec.yaml`) gains the program under the
   `spring` profile, so `FetchSpecE2eTest#javaHttpServer` runs it only where
   `-Drontolisp.fetch-spec.profiles=spring`; run every leg locally and record the times beside
   hello-mvcfn-spring's.
4. **Measure** the Worker module (raw, gzip -9), the first request under node and deployed
   (`wrangler tail` CPU), against hello-mvcfn-spring's; record in `.kb/webmvc-fn-lite.md`.
5. **Docs**: `doc/{en,ja}/java/webmvc-fn.md` or a page of its own for annotated controllers on
   Spring Framework (what to declare in the metadata, the bootstrap, `-parameters`, no
   component scanning: a compiled program has no class files to scan), mirrored.

Constraints: Spring Framework's jars as they are (Apache-2.0, as hello-mvcfn-spring); provenance
rules of `.kb/java-frontend-provenance.md`. Every other example byte-identical unless a
prerequisite says otherwise.
