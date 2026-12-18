# Spring's own AOT output compiled to wasm: a Spring application with no hand-written metadata and with component scanning

Difficulty: High

Spring's native-image route is the reference for this item: `.kb/spring-native-lessons.md`.

Filed 2026-12-12; rewritten 2026-12-12 after the first half landed, 2026-12-14 after the
Spring examples' metadata went back to JSON, 2026-12-17 after the Left 2 and Left 3
measurements, and 2026-12-18 after the two premises of that plan were measured and overturned.

Done (2026-12-12, `.kb/webmvc-fn-lite.md` "Component scanning through Spring's AOT
engine", `.kb/java-frontend.md` "The native image's property"):

- A program answers `org.graalvm.nativeimage.imagecode` named by a constant as `runtime`, so
  Spring takes its native-image way (`AotDetector`, no type-wrapper proxy).
- The plugin's `process-aot` goal runs Spring's AOT engine at `prepare-package`; `wasm`
  compiles the generated sources and metadata with the program. `WebMvcApplication` is
  `@ComponentScan` with an `AotDetector` bootstrap; `mvn -Pwebmvc package` alone builds it.
- Pinned by `FetchSpecE2eTest#javaHttpServer`'s `rest-controller-webmvc` (`aotMains`: the
  `jdk-aot` leg beside the others) and `MavenBuildE2eTest#aSpringProgramBuildsFromWhatTheAotEngineGenerated`.
- Closed Worker 4,345,510 / 1,581,752 (raw / gzip -9) against the register route's
  4,226,512 / 1,504,738; first request under node 303 ms against 536.

Done (2026-12-12, `.kb/java-frontend.md` "Reflection from reachability metadata": lookups
through a helper, a constant name looked up in a class the program computes): destroy-method inference (25 entries) and
`ClassUtils.getMethod` (3) need no entry. The example's metadata 104 -> 68 lines;
`Application`'s own entries (the 11 classes of `DispatcherServlet.properties`, the 2 resources,
which native-image needs too) under `typeReached` `com.example.Application`; `WebMvcApplication`
reads 5 entries and no resource. Closed Worker `WebMvcApplication` 4,309,856 / 1,572,815
(raw / gzip -9).

Done (2026-12-13, `.kb/java-frontend.md` "Proxies"): the list of one annotation interface a
file writes has a proxy class with no entry where the program computes a list; the example's
four `proxy` entries are gone.

Done (2026-12-14, `.kb/java-frontend.md` "A class a local holds that a constant names"): a
local initialized with `Class.forName` / `loadClass` of a constant and never assigned is that
class, so `VfsUtils`' lookups leave the census: spring-di -552 B (Preview 1), every other Java
example byte-identical.

Decided (2026-12-14, `.kb/spring-native-lessons.md` "A program's hints: JSON, or a registrar
where an AOT engine runs"): a Spring example whose main no AOT engine processes (spring-di,
rest-controller, hello-mvcfn, mvcfn) keeps its `reachability-metadata.json`; writing it as
`RuntimeHintsRegistrar`s took more files, code and build steps than it saved. A registrar is
the way where `process-aot` runs: `examples/java/spring-boot-runtime-hints`.

Done (2026-12-17, `.kb/java-frontend.md` "The native image's property", "A program that sets
or clears the key"): measured on integration first -- the `else` branch of `WebMvcApplication`
is already not lowered (o53, 2026-12-15: `grep AnnotatedBeanDefinitionReader` on the IR of
`main` 0; removing the else by hand from a scratch copy leaves the IR of `main` identical;
closed Worker 3,508,397 / 1,232,888 both). A program that sets or clears
`org.graalvm.nativeimage.imagecode` at runtime (by its name, or by a name a file of the
program computes; a dependency's computed name, Spring Boot's logging, does not count:
with it breaking the premise, the spring-boot-webmvc Worker grew 7,178,073 -> 7,507,800 raw)
now reads the value it gave, as the native-image probe `ImageCode` answers (`setProperty`
returns the old `runtime`, `clearProperty` leaves `null`), through
`rontolisp.internal.NativeImageProperty`, and no `static final` field the property decides is
folded then. Pinned by java-spec `a-program-uses-a-library-read-as-source-from-its-source-path`
(`rewritten`, `Late`) and `a-main-with-arguments-is-chosen-over-one-without` (`LateCode`; all
legs). No other program changed: the examples' Workers and components byte-identical
(spring-boot-webmvc 7,178,073 / 2,444,251; rest-controller `Application` 2,952,894 /
1,054,760, `WebMvcApplication` 3,508,397 / 1,232,888; hello-mvcfn-spring 2,458,121 / 887,260;
yavi 541,871 / 159,897, 544,207 / 161,125, 721,177 / 205,968, 723,742 / 207,155; spring-di
3,664,263 / 1,070,228, 3,676,512 / 1,078,033; mvcfn 748,410 / 200,763); spring-proxies
differs only by the AOT engine's own CGLIB class bytes (3,897,631 -> 3,897,621, gzip
1,366,409 -> 1,366,437): two `mvn prepare-package` runs wrote different hashes for
`WebConfig$$SpringCGLIB$$0.class` and `WebConfig$$SpringCGLIB$$FastClass$$1.class`.

Measured 2026-12-18 on 2440a8732, not taken (closed Workers and components by `mvn
package` with the tree's plugin and jar, raw / gzip -9; the numbers: `.kb/java-frontend.md`,
"A computed name's classes evaluated where the program is compiled", "Binding hints of
Spring's AOT output", "A condition the classes the program has decide"). The plan of
2026-12-17 -- the entries computed by evaluating a library's functions over constants where
the program is lowered, and the binding hints kept out of `findable` by what that
evaluation finds -- stood on two premises, and neither holds:

- **An entry is no function of constants: it says what a run decided.** Commons Logging
  tries `{ Jdk14Logger, SimpleLog }` in order until one makes a `Log`;
  `DispatcherServlet.properties` names 14 classes, made for the strategies the context holds
  no bean of (7 in rest-controller's `Application`, 4 in hello-mvcfn and mvcfn). A sound
  evaluation finds every candidate, and each is code the module then carries:
  `SimpleLog` +5,847 / +1,967 (hello-mvcfn-spring's Worker) and +7,710 / +3,052 (spring-di),
  with 2 statements more that throw where they run; the 14 strategies +344,889 / +160,041
  (hello-mvcfn-spring's Worker) and +24,971 / +13,584 (rest-controller's `Application`).
  And 30 of the call sites that give `Class.forName` a name compute it where the program
  runs (a bean definition's class name, SpEL, an annotation attribute, ..): no evaluation
  bounds what a name can be, so the metadata's classes stay findable.
- **`findable` is not what the binding hints cost.** The 17 entries declared and kept out
  of `findable`: +2 B. Each is a class value by `getClass()` of an `Object`, and its listed
  methods run for any `Method`, as a native image compiles a registered method. Not
  declared at all: -119,861 / -42,302 of `WebMvcApplication`'s Worker (2,600,190 /
  1,255,897).

Left: nothing to take without a decision of the user's or a change of Spring's. Each with
what it was measured to cost or give:

1. **`servlet-httpserver-spring-boot`'s JSON** (3 entries): not done (user decision
   2026-12-17).
2. **The `Jdk14Logger` entry**, the one hand-written entry of a main an AOT engine
   processes (`WebMvcApplication`, spring-proxies) and of spring-di: it goes for +5,847 to
   +7,710 B a Spring module (the sound evaluation of `DISCOVER_CLASSES` through
   `createLogFromClass`, `SimpleLog` found with it; a JDK's answer where `Jdk14Logger` makes
   no `Log` too), or for +3,806 / +1,274 of a program logging through SLF4J
   (`examples/java/logging`: the entry declared by the front end wherever `LogFactoryImpl`
   is reached, which such a program reaches and never runs). Neither is taken while no
   module may grow. Declared by the front end only where the program has no SLF4J, it
   would be the examples' entry by another road (not built: a library's class names in
   the front end, and a guess where SLF4J's factory fails, the user's to decide). With
   `slf4j-jdk14` beside Commons Logging a program needs no entry today, for +13,042 /
   +5,856 (hello-mvcfn-spring's Worker).
3. **The strategies of `DispatcherServlet.properties` and the `resources` entries** (the
   mains no AOT engine processes: rest-controller's `Application`, hello-mvcfn, mvcfn; 5
   `resources` entries of spring-di): stay JSON. Which strategies a context lacks is known
   where it runs; the `resources` entries bound the table (without the two,
   hello-mvcfn-spring's Worker +274,656 / +216,298: every file carried).
4. **The binding hints** are Spring's to shrink: a `@RestController` method returning
   `ResponseEntity<T>` registers `ResponseEntity`'s own properties (`HttpHeaders` with every
   accessor). The report is ready to post, `.todo/o60`. With the examples' one such method
   (their `@ExceptionHandler`) returning `String` under `@ResponseStatus`:
   `WebMvcApplication`'s Worker -87,031 / -32,957, its component -201,354 / -25,113;
   whether the examples change is the user's to decide (their sources were out of scope).
5. **Spring's `*Present` fields decided where the program is compiled**
   (`PreComputeFieldFeature`'s part): built, measured, not kept
   (`.todo/artefacts/o27-spring-aot-output-compiled-to-wasm-no-hand-written-metadata/`).
   The sound half -- the `if` such a field never takes not lowered, the initializer kept --
   moves no Worker (+72 B: the start-up fold drops those branches) and a component by
   -14,599 B; the bound with the initializers elided is -6,464 to -12,712 B a Worker and
   -77,493 B hello-mvcfn-spring's component. To take it up: prove `ClassUtils.isPresent`
   of such a name completes and does nothing a run can tell, its class's static
   initializer included, then decide the field as `decidedOf` decides one.

Provenance: Spring Framework is Apache-2.0 and used as a library at build time; no GraalVM
or JDK internals are read (`.kb` provenance rules).
