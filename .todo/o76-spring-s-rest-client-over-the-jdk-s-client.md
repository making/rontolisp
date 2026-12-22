# Spring's RestClient over the JDK's client

Difficulty: High

Done (2026-12-22; `.kb/java-frontend.md`: "One thread of a component" (`RestClient`), "A library
from the source path" (the two lowering rules), "Reflection from reachability metadata" (a
constant name handed on), "java.net.http" (a body a publisher gives)): `RestClient.create()`
picks `JdkClientHttpRequestFactory` as a JDK does; a GET, a text body and a `byte[]` body
relayed through it answer a JDK's status and body at `component-closed`;
`java.util.concurrent.Flow`, `LockSupport`, `BodyPublishers.fromPublisher`; none of the five
Workers grows.

What is left (measured 2026-12-22):

1. A class of the source path asked for through a helper (`ClassUtils.isPresent(
   "tools.jackson.databind.ObjectMapper", ..)`) is found on a JDK and not here. The rule for
   every class the program has: nine names in the Boot example, one (`RestClientException`)
   in the MVC Workers; hello-mvcfn-spring's Worker 925,915 -> 926,153 (+118 over base), the
   Boot Worker 5,006,669 -> 5,008,277, and every Boot request a 500 until a class literal of
   a class a JVM loads and does not link answers (`AbstractJackson2HttpMessageConverter.class
   .isAssignableFrom(..)`). Needs that class literal, each of the nine paths compared with a
   JDK's, and bytes to pay for it (a `static final` decided where the program is compiled).
   Until then `RestClient.create()` has no Jackson converter: a JSON body through it is not
   tried here.
2. A request body's framing is the transport's. Against an echoing origin (`ofString`,
   `ofByteArray`, `ofInputStream`, `fromPublisher(p)`, `fromPublisher(p, 3)`): JDK 25 a
   length, a length, chunked, chunked, a length; the interpreter a length for all; a
   component under wasmtime chunked for all, at a0434ae41 too. So a `RestClient` body reaches
   its origin with `Content-Length` on a JDK and chunked from a component. The JVM and
   `--native` legs are not measured.
3. The relay component's fold ends close to its budget: 187,375,117 of 200,000,000 joins for
   the probe with a GET and two bodies (image kept, 5,230,030 B); an earlier probe of the
   session, a GET alone on a library without the body's classes, ran past it. Its first
   request is not timed.
4. Not made of the lambda rule, where a JDK throws as the lambda is made: a method reference
   whose own method names the missing class (`Supplier<Object> s = Holder::made`), a captured
   variable of such a type, an inferred type argument.
5. No example shows a `RestClient`, and none was run as a Worker: its `--no-wasi` build
   needs `hostFetch`.
6. `spring-boot-webmvc` was not run as a served program after the two lowering rules
   (`FetchSpecE2eTest#javaHttpServer -Drontolisp.fetch-spec.profiles=spring
   -Drontolisp.fetch-spec.only=spring-boot-webmvc`): the other five Spring programs pass on
   every leg, and its component answers its twelve requests as before, by hand.
