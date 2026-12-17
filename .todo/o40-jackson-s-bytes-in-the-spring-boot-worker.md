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
| with the class-based AOP proxies (o52, 2026-12-16) | 7,201,562 | 2,453,306 |
| after their lookups by a name in the last arm (2026-12-16) | 7,190,622 | 2,450,202 |
| after a read of a field of a structure no run makes as null (2026-12-16) | 7,178,073 | 2,444,239 |

Left, measured 2026-12-16 (item 1 on the 7,190,915 tree, items 2 and 3 on the 7,190,622
tree's IR and module):

1. **The fold's reach of Jackson** (unchanged since the 7,454,537 tree: 46,334 of 53,593
   functions, Jackson's 8,629 of 10,715). A request's JSON type is any type: the handler's
   parameter and return types come through `Method` reflection, so
   `DeserializationContextExt.readRootValue` -> `ValueDeserializer.deserialize%v` reaches
   every deserializer, and the error page's map serializes values of any class (the first
   reachers, `.fold.reached`: `RequestResponseBodyMethodProcessor.resolveArgument` ->
   `readWithMessageConverters` -> `AbstractJacksonHttpMessageConverter.readJavaType` ->
   `ObjectMapper.readerFor(JavaType)` -> `ObjectReader._prefetchRootDeserializer` ->
   `DeserializerCache.findValueDeserializer` -> `_createAndCache2` ->
   `BeanDeserializerFactory.createBeanDeserializer`; the writing side `handleReturnValue` ->
   `ObjectWriter.forType(JavaType)` -> `SerializationContext.findTypedValueSerializer` ->
   `ValueSerializer.createContextual%v`). The bound on the call graph `.fold.edges` writes,
   what only the dispatcher reaches held unreached (`tools/dominated.py`):
   `ValueDeserializer.deserialize%v` 1,351 functions, 161,396 B of code;
   `ValueSerializer.serialize%v` 588, 76,666 B; the two `createContextual%v` 257 and 183,
   12,618 and 13,250 B; the three-argument `deserialize%v` 52, 12,202 B; the five 2,460,
   267,683 B. 118 functions call `deserialize%v` alone, each over a receiver the factories
   make for any `JavaType`: what would cut it is that type known, from the heap's
   `HandlerMethod`s and their `MethodParameter`s found through the mapping registry
   (`.kb/startup-image.md`, "The bound, and what holds the reach": what a heap container
   holds while no reached code writes it, a lookup by a known key), then the factories'
   tests of the raw class and the reflection the bean introspection asks (`%class-members`'
   lines read by `Method.linedAll`, texts the walk does not parse) decided over it. Not
   tried.
2. **What is left of the library's classes as lines** (395 classes;
   `.kb/java-frontend.md`, "A library's class none of whose members runs is a line too"),
   re-measured 2026-12-17 on integration 2dbc738f7 (`tools/owned.py`, `tools/arms.py` of the
   artefacts; the Spring Boot Worker 7,098,004 / 2,445,352 before this item's work):
   - Done 2026-12-17: the annotations of `%class-annotations` (120 classes) and
     `%class-annotation` (212 arms) are a line (field 9 of the members line, read by
     `%java-jdk-annotations` with `%own-annotation`: 386 holder calls), `%class-members` kind 5,
     `%class-annotation`'s last arm through `Annotations.ofType`; records and a class
     inheriting an annotation it does not override keep their arms; enabled only at 160
     annotations counted before any holder is made. Spring Boot Worker 7,098,004 / 2,445,352
     -> 7,088,694 / 2,444,821 (-9,310 / -531), its twelve answers the same; rest-controller,
     hello-mvcfn-spring and spring-di Workers byte-identical. Confirmed 2026-12-18 on
     23eafaa77 against its own tree with this commit's source reverted (o06's fold merges
     included in both): `FetchSpecE2eTest#javaHttpServer` with
     `-Drontolisp.fetch-spec.profiles=spring` 1,280 tests, 0 failures, 26 skipped, 1,235 s;
     `JavaSpecE2eTest` 981 tests, 0 failures, 0 skipped; spring-proxies Worker (CLI, closed,
     start-up image) 3,845,071 / 1,362,697 both trees; the 31 Java examples at default and
     size all byte-identical; size-report's 39 rows all byte-identical. Raw grew nowhere.
   - Done 2026-12-18: `%class-constructor%placed%make`'s 157 arms of theirs are a use
     number (`uN`) in the constructor line, made by `Constructor.linedOwned` through
     `%jdk-methods`; on only at 64 such constructors. Spring Boot Worker 7,084,548 /
     2,443,937 -> 7,083,991 / 2,443,156 (-557 / -781), its twelve answers the same;
     rest-controller, hello-mvcfn-spring and spring-proxies Workers, the 31 Java examples
     at default and size and size-report's 39 rows byte-identical. The estimate of some
     2.5 KB was of IR characters, not wasm: an arm saves its kind test (~5 B) against the
     line's `uN` (~4 B), the creator call stays its `%jdk-methods` arm.
   - Done 2026-12-18: the declared classes of own-lined classes are field 10 of their
     members line (`%class-members` kind 6, `%java-placed-objects`), and their members'
     kept parameters field 11 (`%java-own-parameters`); thresholds 32 arms and 64 classes.
     Spring Boot Worker 7,083,991 / 2,443,156 -> 7,083,055 / 2,442,893 (-936 / -263; 68
     arms, 148 classes) -> 7,079,731 / 2,442,383 (-3,324 / -510 more; 214 classes), its
     twelve answers the same. Final Spring Boot Worker 7,083,991 / 2,443,156 ->
     7,080,371 / 2,442,430 (-3,620 / -726); rest-controller, hello-mvcfn-spring and
     spring-proxies Workers, the 31 Java examples at default and size and size-report's
     39 rows byte-identical. Pinned by java-spec
     `a-program-uses-a-library-whose-own-lined-members-are-fields-of-its-lines` (64
     own-lined records with nested classes, generic and empty records; the five legs
     pass 2026-12-18); JavaLoweringTest 16 tests 0 failures, JavaSpecE2eTest 986 tests
     0 failures; FetchSpecE2eTest javaHttpServer profiles=spring: full run 1,269 tests
     with 25 failures (all spring-boot-webmvc jvm/component/reactor) before the
     line-padding fix, then only=spring-boot-webmvc 85 tests 0 failures 1 skipped.
   - Left: `%class-components` (8 arms): tried as a line field 2026-12-18; a 64-record
     program saved 947 B of wasm but the Spring Boot Worker grew 7,079,731 / 2,442,383
     -> 7,084,178 / 2,442,864 (+4,447 / +481), cause not found; code removed
     (`.kb/java-frontend.md`). If revisited, measure why before keeping it.
3. **Functions no run calls kept whole** -- re-measured 2026-12-18 on integration
   fc6df91bd (Spring Boot Worker 7,080,371 / 2,442,430, its `--dump-ir` of 83,307 forms,
   `.fold.reached` and the build's `[func-size]` dump through the artefact's
   `tools/kept_whole.py`): 40 functions, 9,471 B of code (the 7,454,537 tree's 40 /
   9,540). 8,688 functions are unreached in `.fold.reached`, 8,648 of them not in the
   module. Of the 40:
   - 20, 2,919 B are named by reached code's forms and must stay whole (a request runs
     them): 6 the fold models in place without marking them reached (SEARCH 1,108,
     INTEGER-DECODE-FLOAT 431, DIGIT-CHAR 351, LIST-LENGTH 178, LOGCOUNT 132, BIT 51),
     the 12 `%JAVA-MONITOR-*` / `%JAVA-CARRIER-*` struct accessors (504),
     `Plain.getAnnotatedOwnerType()%v` (135) and
     `MethodValidationResult.getAllErrors()%v` (29). Their names stand 233 times in code
     position and 46 in quoted data (`(FUNCALL #'(SETF accessor) ..)`, `'BIT`) of reached
     forms; none is named only by quoted data.
   - 20, 6,552 B no reached form names, and these are the ones a run does not call: 6,
     936 B are held only by function values of the run-time heap, no form spelling them
     (`%PRINT-CASE-FOLD` 312, `%PRINT-CASED` 236, `%MAKE-HASH-TABLE-BY-TEST` 159,
     `%DECIMAL-TEXT` 106, `%PRINT-RADIXED` 77, `%CHARACTER-STREAM-P` 46); 14, 5,616 B
     are named only by unreached run-time defuns (`%PC-WALK` 2,158, `EQUALP` 1,195,
     `%EQUALP-HASH-TABLES` 500, `%PC-INSTANCE` 428, `FLOAT-PRECISION` 269,
     `%PRINT-IN-BASE` 197, `%PC-INSTANCE-TEXT` 190, `%PC-TEXT` 166, `%PC-UNQUALIFIED`
     161, `%PC-CHAIN-STOP` 141, `Plain.getAnnotatedOwnerType()` 78,
     `Parameterized.getAnnotatedOwnerType()` 65, `%PC-ON-PATH` 59, `%PC-PUT` 9).
   - The code to change is `StartupImage.Image.fold` (`names()` counts quoted data and
     every kept form, `heap()` every kept global's function values) -- o06's step 4, so
     not touched here. Plan for o06: trap the body of an unreached function no reached
     form's executable code names (at most this 6,552 B of code, less the traps' bytes)
     and keep the 20; where the program builds symbols from text
     (`RuntimeNameProducers`), keep only the names that text can build. The old note
     "named by quoted data of reached code and by the run time's functions" is refined
     above: quoted data adds no function of its own, and the run-time heap's function
     values hold the 6.
   The structures no run makes that an accessor named are left out now
   (`.kb/startup-image.md`, "A read or a write of a field of one").

The tools of `.todo/artefacts/o40-jackson-s-bytes-in-the-spring-boot-worker/tools/` read the
module's diagnostics (`README.md` there). No Worker may grow; the other Java examples' modules
the same or smaller.
