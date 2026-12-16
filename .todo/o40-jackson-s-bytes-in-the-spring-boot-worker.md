# Jackson's bytes in the Spring Boot Worker

Difficulty: High

Filed 2026-12-14 from o34, which made `examples/java/spring-boot-webmvc` keep Jackson (the
starter's default). Measured by the CLI of the pom's `worker` execution (the bytes `mvn
package` gives), each lead switched off alone in a build that is no valid one
(`.kb/servlet-httpserver.md`, "Where Jackson's bytes go"):

| | raw | gzip -9 |
| --- | --- | --- |
| the Worker with Jackson, 2026-12-14 | 8,006,868 | 2,730,013 |
| the same, 2026-12-16 (three levers of the image, thread groups, two lowering passes) | 7,691,044 | 2,623,752 |
| the example without Jackson, that tree | 6,212,831 | 2,134,585 |
| Jackson's share | +1,478,213 | +489,167 |
| the Worker after the image's encoding and its unnamed structures | 7,551,177 | 2,537,127 |
| after the calls and the structures no run makes (2026-12-16) | 7,454,537 | 2,506,995 |
| after the library's classes none of whose members runs as lines (2026-12-16) | 7,190,915 | 2,450,550 |

Left, measured 2026-12-16 (items 1 and 3 on the 7,454,537 tree, item 2 on the last row's):

1. **The fold's reach of Jackson** (46,334 of 53,593 functions, Jackson's 8,629 of 10,715;
   Jackson's own 521,221 B of code, `%v` dispatchers 307,729 in all). A request's JSON type
   is any type: the handler's parameter and return types come through `Method` reflection,
   so `DeserializationContextExt.readRootValue` -> `ValueDeserializer.deserialize%v` reaches
   every deserializer (`java.time`'s, `InetAddressValidator`, the primitive arrays'), and
   the error page's map serializes values of any class. The first reachers `.fold.reached`
   writes: `RequestResponseBodyMethodProcessor.resolveArgument` ->
   `readWithMessageConverters` -> `AbstractJacksonHttpMessageConverter.readJavaType` ->
   `ObjectMapper.readerFor(JavaType)` -> `ObjectReader._prefetchRootDeserializer` ->
   `DeserializerCache.findValueDeserializer` -> `_createAndCache2` ->
   `BeanDeserializerFactory.createBeanDeserializer` -> `buildThrowableDeserializer` (the
   type may be any, a `Throwable` too) and `ValueDeserializer.resolve%v` ->
   `createContextual%v` (every deserializer's, `java.time`'s `InstantDeserializer` among
   them); the writing side `handleReturnValue` -> `ObjectWriter.forType(JavaType)` ->
   `SerializationContext.findTypedValueSerializer` -> `ValueSerializer.createContextual%v`;
   and a closure of `%class-constructor%placed` makes `InstantSerializer` (a reflective
   constructor of any class). Of Jackson's 8,629 reached functions the first reacher is
   Jackson's own for 5,370, a `%v` dispatcher for 1,710, the reflection tables for 569
   (`%class-annotations` 295, `%class-constructor` 274), `%string`, `%equals` or `%hash` of
   any object for 533, a closure of `%class-method%placed` (a reflective call) for 105. On
   the call graph `.fold.edges` writes (2026-12-16, the 7,551,177 tree), what only one
   dispatcher reaches, held unreached: `ValueDeserializer.deserialize%v` 1,351 functions,
   165,183 B of code; `ValueSerializer.serialize%v` 588, 77,102 B; the two
   `createContextual%v` 257 and 183, 12,690 and 13,317 B; the four 2,460, 272,064 B -- a
   bound of what knowing the deserializers and serializers that exist would take, the rest
   of the walk as it was. What would cut it is the fact `.kb/startup-image.md`, "The bound,
   and what holds the reach", names -- what a heap container holds exactly while no reached
   code writes THAT container, a lookup by a known key -- with the heap's `HandlerMethod`s
   and their `MethodParameter`s known through the mapping registry's lookup, and
   `getClass()` of an instance answering its class's object (it does where the instance is
   known; `%obj-tag` of what was handed out is any tag).
   `-Drontolisp.startup-image.fold.stats=true` with `.fold.reached` and `.fold.edges` writes
   the chains, and the scripts of
   `.todo/artefacts/o40-jackson-s-bytes-in-the-spring-boot-worker/tools/` read them (the
   bound: `dominated.py`; item 3's structures: `exist.py`, `keepers.py`).
2. **The library classes above a declared one, described whole**: their members, lookups by
   a name and generic signatures are lines of the texts (`.kb/java-frontend.md`, "A library's
   class none of whose members runs is a line too"; 395 classes, -263,529 / -56,286). Left
   of those classes, in IR characters of the 7,190,915 tree: their arms of
   `%class-annotations` (84,122) and `%class-annotation` (29,932) -- an annotation is made by
   a holder's method, so a line would name a number of a function making it, as a JDK
   class's `;place=n` entries name `%jdk-annotation`'s --; the one arm of `%class-method` and
   of `%class-field` answering all of them (`Method.named`) still tests their 395 kinds
   (21,708 each, some 5 KB of wasm each: a `~` line of the named texts would hand them to the
   last arm, the dispatch by a text costing more there: 7,430 places); their arms of
   `%class-constructor` (15,589), `%class-declared-classes` (4,848), `%class-components`
   (3,562) and `%class-parameters` (3,543). Each with the same answers, the JDK's.
3. **Structures no run can make, named by an accessor** (77 of 5,702, some 125 B of layout
   each): reached code applies their accessors to what is never their instance (an
   `equals(Object)` reading the other's fields), and on `null` that call is the
   `NullPointerException` the host's type error becomes, so it is no trap. The call as that
   exception (its operand, then `%java-npe`) would drop them, resting on the lowering never
   applying an accessor to another class's instance (generic heap pollution). Beside them,
   40 functions no run calls are kept whole (9,540 B of code; 315 and 41,071 B before the
   calls no run makes named nothing), named by quoted data of reached code and by the run
   time's functions.

No Worker may grow; the other Java examples' modules the same or smaller.
