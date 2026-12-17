# Spring's own AOT output compiled to wasm: a Spring application with no hand-written metadata and with component scanning

Difficulty: High

Spring's native-image route is the reference for this item: `.kb/spring-native-lessons.md`.

Filed 2026-12-12; rewritten 2026-12-12 after the first half landed, and 2026-12-14 after the
Spring examples' metadata went back to JSON, and 2026-12-17 after the Left 2 and Left 3
measurements.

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

Left (measured 2026-12-17 on integration; closed Worker, raw / gzip -9, from scratch builds
of the examples with the tree's plugin and rontolisp jar):

1. **`servlet-httpserver-spring-boot`'s JSON** (3 entries: `Jdk14Logger`,
   `java.util.logging.LogManager`, Spring Boot's `SimpleFormatter`): not done (user decision
   2026-12-17): `RuntimeHintsRegistrar` is not added beyond
   `examples/java/spring-boot-runtime-hints`; the 3 entries stay in JSON.
2. **What stays declared** is computed where a JDK runs; the entries now: rest-controller
   (`Application` and `WebMvcApplication` metadata) 8 reflection = `Jdk14Logger` (Commons
   Logging's `LogFactoryImpl.classesToDiscover` `{ LOGGING_IMPL_JDK14_LOGGER,
   LOGGING_IMPL_SIMPLE_LOGGER }`, a `private static final String[]` read in a loop and passed
   through `createLogFromClass` to `Class.forName` + `getConstructor(logConstructorSignature)`,
   the instance array `{ String.class }`) + the 7 classes of `DispatcherServlet.properties`,
   2 resources (`DispatcherServlet.properties`, `META-INF/spring.factories`); hello-mvcfn and
   mvcfn 5 reflection = `Jdk14Logger` + 4 of those 7 (`AcceptHeaderLocaleResolver`,
   `DefaultRequestToViewNameTranslator`, `InternalResourceViewResolver`,
   `SessionFlashMapManager`), 2 resources; spring-di 1 reflection (`Jdk14Logger`), 5 resources;
   spring-proxies 1 (`Jdk14Logger`), 0 resources; spring-boot-webmvc's Spring Boot AOT
   metadata has `InternalResourceViewResolver` and `META-INF/spring.factories` among its 430
   reflection / 28 resource entries (no `Jdk14Logger`), plus 16 controller-binding entries
   (3 below). Not implemented: needs evaluating dependency pure functions over constants
   (the resource's `Properties` and `Class.forName` of its values; `SpringFactoriesLoader`'s
   parameter chain; the array element through the Commons Logging helper), the direction of
   o06's Left 1.2, at lowering time: the fold's evaluation of calls of constants (o06,
   2026-12-17, measured and not kept, `.kb/startup-image.md`) runs on the program lowered
   after the metadata decided what `Class.forName` finds, so it removes no entry, and the
   start-up run itself needs `Jdk14Logger` and `DispatcherServlet.properties`' classes
   findable. Left 3 is the same: no fold step changes `findable`.
3. **The size**: binding hints measured 2026-12-17: removing the 17 controller-binding entries
   (`allDeclaredFields` / `allDeclaredConstructors` + method lists of
   `ControllerMappingReflectiveProcessor`) from the AOT metadata of `WebMvcApplication`
   shrinks its closed Worker 3,508,397 / 1,232,888 -> 3,390,657 / 1,204,048 (-117,740 /
   -28,840; 21% of the +555,503 raw against `Application` 2,952,894 / 1,054,760);
   `spring-boot-webmvc`'s Worker 7,178,073 / 2,444,251 -> 7,061,262 / 2,415,002 (-116,811 /
   -29,249) with its 16 binding entries removed: the same share. The `X.class.isAssignableFrom`
   literals are not the cost: a lowering that makes no class object of such a literal (calling
   `Class.assignableFromName`, walking the argument's supertypes by name) gave 3,509,009 /
   1,232,221 (+612 raw, -667 gzip) and was reverted. The cost is `declare()` adding every
   active metadata entry to `findable` when the program calls `Class.forName`, each becoming
   a class value (`classValue(raw(found))`) whose declared methods `reflectiveCalls` keeps;
   no lever without proving the computed `Class.forName` names cannot be those classes
   (Left 2's evaluation).

Provenance: Spring Framework is Apache-2.0 and used as a library at build time; no GraalVM
or JDK internals are read (`.kb` provenance rules).
