# `java.lang.reflect.Proxy` from reachability metadata's `proxy` entries

Difficulty: High

Goal: `Proxy.newProxyInstance` answers a proxy whose every interface method (and `equals`,
`hashCode`, `toString`) is the handler's `invoke(proxy, Method, args)`, for the interface lists
GraalVM reachability metadata declares (`{"type": {"proxy": ["I1", "I2"]}}`, the format
`native-image` reads), on the interpreter, the JVM and both wasm backends; `isProxyClass` and
`getInvocationHandler` answer it. A list no entry declares is refused by name where it runs.
Today `Proxy` has neither (`newProxyInstance` is a refusal) and the metadata reader skips
`proxy` entries (`.kb/java-frontend.md`, "Reflection from reachability metadata": "Not read:
proxies").

Measured 2026-12-10 (`.kb/webmvc-fn-lite.md`, "Annotated controllers"): every Spring MVC
controller stops here. Spring Framework 7.1 synthesizes each annotation with `@AliasFor`
attributes as a proxy (`SynthesizedMergedAnnotationInvocationHandler.createProxy`:
`RequestMapping` behind `@GetMapping`/`@PostMapping`, `PathVariable`, `RequestParam`,
`ExceptionHandler`), and wraps each generic parameter or return type in a proxy of
`ParameterizedType`, `SerializableTypeWrapper$SerializableTypeProxy` and `Serializable`
(`SerializableTypeWrapper.forTypeProvider`, skipped only where `NativeDetector.inNativeImage()`).
`native-image-agent` on the JDK run of the probe lists exactly those five proxy entries. With
hand-written classes standing in for the four annotation proxies (each method handing its
`Method` to the handler: what this item generates) and the type wrapper skipped, the probe
answers as the JDK on the interpreter, the JVM jar and the Worker module; the four classes cost
part of +200 KB raw over hello-mvcfn-spring's Worker.

1. java-spec cases first, against JDK 25 (and, for the refusal, what `native-image` 25.0.5.1
   answers with and without an entry): a proxy of one interface and of two, a default method,
   `equals`/`hashCode`/`toString` through the handler, an exception the handler throws (a
   checked one not declared: `UndeclaredThrowableException`, which the subset lacks too),
   `isProxyClass`, `getInvocationHandler`, a proxy of an annotation interface read as Spring
   reads it (`annotationType()`, an element).
2. Read the `proxy` entries (`JavaReachabilityMetadata`, where it now skips them) where the
   program reaches `newProxyInstance`; write one class per entry as Java source the front end
   lowers (as `JavaAnnotations` writes the annotation classes), its `Method` objects made
   once; `newProxyInstance` finds the class by the interface list, in the order given.
3. The type wrapper's proxy: its handler (`TypeProxyInvocationHandler`) calls
   `ParameterizedType`'s methods by reflection on the subset's own type objects, and the
   members of `java.lang.reflect`'s types answer no reflection here (l64's decision,
   `.kb/java-frontend.md`, "Reflection over the JDK's classes"). Measure what giving those
   interfaces' members costs a program that asks none (byte-identical required) and decide;
   record the decision. Do not answer `NativeDetector`'s property or make the type objects
   `Serializable` to dodge it without the user's decision: both change answers a JDK gives.
4. Measure, and decide, a proxy of a single annotation interface made without an entry for
   every annotation type the program reads (what Spring AOT registers as hints for a native
   image): bytes per annotation type, on spring-di and the probe's shape.
5. `doc/{en,ja}/java/` (reflection from reachability metadata, the classes table,
   deviations), `.kb/java-frontend.md`, `jdk-members.txt` if `Proxy`'s members change
   (`JavaJdkMembersTest`).

Constraints: provenance rules of `.kb/java-frontend-provenance.md` (the API's Javadoc,
GraalVM's published metadata format and probes only; nobody reads OpenJDK's or GraalVM's
sources). A program that reaches no `newProxyInstance` stays byte-identical. Pinned on all
four backends.
