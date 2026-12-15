# A static final the image's property decides folds: CGLIB's generator out of every Spring module

Difficulty: Medium

Filed 2026-12-15 by o28. A Spring program holds the code of CGLIB's class generator and ASM's
writer though a compiled program defines no class: `AbstractClassGenerator.generate` runs
`if (inNativeImage) throw ..; byte[] b = strategy.generate(this);`, and `inNativeImage` is a
`static final boolean` its static initializer computes from
`System.getProperty("org.graalvm.nativeimage.imagecode")`, which the lowering answers `runtime`
as a constant (`JavaIntrinsics.IMAGE_CODE`, `.kb/java-frontend.md`, "The native image's
property"). No constant reaches the branch; the start-up image's fold reads the field only where
the start-up run initialized the class.

Measured 2026-12-15 (rest-controller `WebMvcApplication`, closed Worker, its start-up run where
it is compiled; `-Drontolisp.wasm.debug-func-sizes`): with `WebConfig` `proxyBeanMethods = false`
the code holds ASM 89,027 B in 404 functions and CGLIB 36,093 B in 385 (the module 3,985,595 /
1,420,625 raw / gzip -9); proxied, whose start-up run initializes CGLIB so the fold reads the
field, ASM 32,909 in 131 and CGLIB 11,076 in 129, the module 54,255 B smaller though it holds
the three CGLIB classes (`.kb/java-frontend.md`, "A class no source declares: its class file").
`NativeDetector.inNativeImage` has the same shape: an `AotDetector` bootstrap's branch not taken
stays compiled (+198 KB on `WebMvcApplication`, `.kb/webmvc-fn-lite.md`).

Goal: such a field is a constant where the program is compiled, on every target (Preview 1,
component, Worker, JVM), so what it guards is dead in every program: hello-mvcfn-spring,
rest-controller's two Workers, spring-di, spring-boot-webmvc. A program with no such field is
byte-identical; the size report's and the Java examples' modules recorded before and after.

Where to look first: whether `JavaInitOrder` / the lowering can tell a `static final` primitive
or `String` field whose every write in `<clinit>` is a function of constants and that property
(a field initializer, or a local assigned once and then the field); JLS 4.12.4's constant
variables do not cover a method's answer, so this is the lowering's decision, not the language's,
and the initializer's other effects still run.
