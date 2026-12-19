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
| on integration 93298a9d0 (2026-12-18) | 7,048,481 | 2,457,756 |
| after o06's dead built-in calls and the entry form out of the fold's names (2026-12-18) | 7,039,072 | 2,452,283 |
| on integration c350e8240, the data packed since (2026-12-20) | 5,052,923 | 2,458,689 |
| the example without Jackson, that tree | 4,044,936 | 2,004,323 |
| Jackson's share | +1,007,987 | +454,366 |
| with a cast's arm refined (2026-12-20) | 5,048,953 | 2,459,404 |

Left (item 1 re-measured 2026-12-20 on integration c350e8240; items 2 and 3 measured
2026-12-16 on the 7,190,622 tree's IR and module):

1. **The fold's reach of Jackson** (2026-12-20: 46,502 of 54,912 functions reached,
   Jackson's 8,417 of 10,715, 548,087 B of the module's 3,511,976 B of code). The bound on
   the call graph `.fold.edges` writes, what only the dispatcher reaches held unreached
   (`tools/dominated.py`): `ValueDeserializer.deserialize%v` 1,343 functions, 157,041 B of
   code; `ValueSerializer.serialize%v` 571, 73,856 B; the two `createContextual%v` 199 and
   177, 10,126 and 12,678 B; the three-argument `deserialize%v` 52, 12,040 B; the five
   2,356, 256,813 B. As a module, the five held with their calls made by no run
   (`-Drontolisp.startup-image.fold.held.dead=true`, a measurement build no JSON request
   answers): 4,716,154 / 2,324,973 (-336,769 / -133,716); held with their calls made the
   module barely moves (5,049,743 / 2,461,732: a held function stays named,
   `.kb/startup-image.md`, "A held function stays named").
   **The plan's premise is overturned** (2026-12-20, `.fold.why` and `.fold.why-handed` on
   Boot's Worker; `.kb/startup-image.md`, "Where a request's JSON type is lost"): the type
   is not lost at the factories but before `RequestResponseBodyMethodProcessor` is given
   its `MethodParameter`, which is what was handed out, as are the `ResolvableType`,
   `TypeFactory._fromClass`'s class and the `JavaType`. `lookupHandlerMethod` answers the
   heap's `HandlerMethod`s; what hands them out is not Jackson's. Done 2026-12-20: a cast's
   arm refined (`.kb/startup-image.md`, "What a cast lets through is nil or its type"),
   the table above, deployed 2026-12-20: `invokeHandlerMethod` is given `{nil, any
   HandlerMethod, handed InvocableHandlerMethod}` for what was handed out (the class is
   handed out whole), the resolvers' `MethodParameter` is still what was handed out.
   Left, in order, each link made exact first by a measurement switch (as o06's round 15),
   a lever kept only where no module grows:
   1. The floods handing out the dispatch objects: `ConcurrentHashMap.Walk.<init>` of a
      new `EntryWalk` joins every heap map's table past what a value keeps (the singletons'
      registry, the handler mappings, the `DispatcherServlet`), `ArrayList.Each.next()`
      hands out the heap's `HandlerMethod`s, `Proxy.equals(Object)` their class whole
      (`new Object[] { other }` handed to any proxy's handler), `InjectionPoint.equals(Object)`
      the `MethodParameter`s. Floods of o06's kind; o06's bound may stop some first.
   2. The parameter a dispatcher joins: `HandlerMethodArgumentResolver.resolveArgument(..)%v`
      is walked once per resolver, every caller's `MethodParameter`.
   3. The type through Jackson: `TypeFactory._fromClass` and the factories walked once per
      receiver, every caller's class (the error page's map writes values of any class); the
      caches (`_typeCache`, `DeserializerCache`) heap maps; `SimpleDeserializers._find`'s
      `ClassKey` looked up by the hash of a class's name the start-up computed (the java.time
      deserializers of `JavaTimeInitializer`).
   4. Then the factories' tests of the raw class and the reflection the bean introspection
      asks (`%class-members`' lines read by `Method.linedAll`), decided over the known type:
      the plan as it was.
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
3. **Functions no run calls kept whole**: settled 2026-12-18 by o06 (`.kb/startup-image.md`,
   "Unreached functions kept whole are none of the fold's to trap" and "What only the entry
   names is no kept code's"). The six held "by the run-time heap" are no heap values but
   `LibraryDefunPruner.SYNTHESIZED_ENTRIES` the backend's expansion calls (in the module the
   reached `%GRAY-READ-SEQUENCE-DISPATCH` calls `%CHARACTER-STREAM-P`), so they and the 14
   they name may run: no trap. The Java ones were named after an argument of a built-in's
   call that never returns: gone with those calls (the Boot Worker 7,048,481 / 2,457,756 ->
   7,046,473 / 2,456,434). What kept unreached functions at the bound was the entry form,
   now out of the fold's names (-> 7,039,072 / 2,452,283).
   The structures no run makes that an accessor named are left out now
   (`.kb/startup-image.md`, "A read or a write of a field of one").

The tools of `.todo/artefacts/o40-jackson-s-bytes-in-the-spring-boot-worker/tools/` read the
module's diagnostics (`README.md` there). No Worker may grow; the other Java examples' modules
the same or smaller.
