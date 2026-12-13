# A proxied `@Configuration` (CGLIB) on the compile paths

Difficulty: High

Filed 2026-12-12. A `@Configuration` with `@Bean` methods and the default
`proxyBeanMethods = true` -- what most Spring applications write -- fails on the compile paths
with Spring's `Could not enhance configuration class`: CGLIB defines a subclass where the
program runs, which it refuses in an image by itself (`CGLIB runtime enhancement not
supported on native image. Make sure to enable Spring AOT processing to pre-generate
'<class>$$SpringCGLIB$$0' at build time`, measured 2026-12-13 once
`Class.getProtectionDomain()` answered), and a compiled program defines no
class (`.kb/webmvc-fn-lite.md`, "What stays outside"). Today the user must write
`proxyBeanMethods = false` and pass beans as parameters.

Spring's AOT engine (o27) generates the CGLIB subclass at build time, as a class file
(`target/spring-aot/main/classes` for Spring Boot); a compiled program can define nothing at
run time, so the subclass has to exist where the program is compiled.

Goal: a configuration with inter-`@Bean` calls and `proxyBeanMethods` left default answers
as on a JDK (one instance per singleton bean) on the four backends and a Worker, in
`examples/java/rest-controller`'s `WebConfig`.

Candidates, by measurement after o27: compile AOT's generated class file (a class-file front
end for what CGLIB generates, which is a narrow shape), or have the compiler generate the
equivalent subclass from the configuration's source (`ConfigurationClassEnhancer`'s contract:
a `@Bean` method call answers the container's singleton). Pick by blast radius and module
size.

`Class.isSynthetic()` waits for this item (measured 2026-12-13): with it Spring's
`DefaultAopProxyFactory.createAopProxy` goes past `ClassUtils.isLambdaClass` to
`ObjenesisCglibAopProxy`, which no compiled program can run, and the webmvc controller
Worker grows 19,861 B raw. A lambda's class has the synthetic modifier already
(`getModifiers() & 0x1000`).
