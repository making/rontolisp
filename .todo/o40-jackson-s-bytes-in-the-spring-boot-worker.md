# Jackson's bytes in the Spring Boot Worker

Difficulty: High

Filed 2026-12-14 from o34, which made `examples/java/spring-boot-webmvc` keep Jackson (the
starter's default). Re-measured 2026-12-16 (`mvn package` of the example, and of it with
`spring-boot-starter-jackson` excluded; `.kb/servlet-httpserver.md`, "Where Jackson's bytes
go"), then cut by three levers of the start-up image and the wasm backend
(`.kb/startup-image.md`, `.kb/dynamic-special-variables.md`):

| | raw | gzip -9 |
| --- | --- | --- |
| the Worker with Jackson, before | 8,006,868 | 2,730,013 |
| the example without Jackson | 6,216,834 | 2,136,016 |
| Jackson's share | +1,790,034 | +593,997 |
| the Worker with Jackson, after the three | 7,682,129 | 2,619,357 |

Left, each measured before the next:

1. **The fold's reach of Jackson** (46,239 of 53,532 functions; Jackson's own +546,699 B of
   code, `%v` dispatchers +76,322). A request's JSON type is any type: the handler's
   parameter and return types come through `Method` reflection, so
   `DeserializationContextExt.readRootValue` -> `ValueDeserializer.deserialize%v` reaches
   every deserializer (`java.time`'s, `InetAddressValidator`, the primitive arrays'), and
   `UTF32Reader.read` is reached through `FormContentFilter` -> `StreamUtils.copyToString`
   (`-Drontolisp.startup-image.fold.stats=true` with `.fold.reached` and `.fold.edges`
   writes the chains). What would cut it: the heap's `HandlerMethod`s and their
   `MethodParameter`s known to the walk through the mapping registry's lookup, which
   `.kb/startup-image.md`, "The bound, and what holds the reach", finds the same floods
   behind.
2. **The reflection tables of the bean types** (+144,295 B of code beside the texts):
   `process-aot` registers `JsonMapper`, `JsonMapper.Builder`, `JsonFactory` as types, which
   declares them and the classes above them (`MapperBuilder`, `ObjectMapper`,
   `TokenStreamFactory`, `SimpleModule`: some 250,000 characters of their arms' IR). Kept
   because a walk's `getDeclaredMethods` is of any class; a native image answers them too.
3. **The constants a reference comparison of strings interns** (8,641 kept, each a global,
   its `%startup-value` assignment of some 6 B and an entry of `intern()`'s table: some
   10 B each beyond a literal's). With none interned (not a valid build) the base Worker
   was 7,713,920 / 2,652,187. A literal per text where each backend makes one object of a
   text (the wasm literal globals, `ldc`), the table holding the literals, would keep the
   language's identity without the globals.

No Worker may grow; the other Java examples' modules the same or smaller.
