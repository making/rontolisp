# A reflective call of a JDK method answers a reference array as an `Object[]`

Difficulty: Medium

`String.class.getMethod("split", String.class).invoke("a,b", ",")` answers an object whose
class is `Object[]` on all four backends, so the cast to `String[]` a JDK program writes is
a `ClassCastException` (measured 2026-12-10; a JDK answers a `String[]`). The call of a JDK
method by reflection (`JavaLowering.jdkCall`, the `%jdk-methods*` arms) does not record the
class of a reference array it answers, as `invoker` and `reader` do for a program's and a
library's members (`widened`, `%java-array-widened`; `.kb/java-frontend.md`, "Annotations
read where the program runs"). It is recorded only for the interfaces a proxy class hands
the methods of (`JavaProxies.declaring`; `.kb/java-frontend.md`, "Proxies").

Recording it for every JDK method cost (wasm raw / gzip -9, measured 2026-12-10 against the
same tree without it): `examples/java/reflection` +71 / +34, `examples/java/logging`
+76 / +40, the shiori +3,118 / +896, spring-di +3,566 / +1,256, hello-mvcfn-spring's closed
Worker +3,974 / +1,480; the other Java examples byte-identical. In the shiori the bytes are
`%jdk-methods-plain` (+3,814 characters of IR: one record in each arm of a method answering
a reference array -- `String.split`, the `values()` of some twenty JDK enums) and
`%array-class` (+1,629).

1. A failing java-spec assertion first, in an existing reflection case: the answer's class
   and the cast, on four backends.
2. Find a form that costs less than a record in each arm: one record where `Method.invoke`
   returns, from the class the method answers; or the arms of one array class sharing a
   record. Measure on the examples above; a program calling no JDK method by reflection
   stays byte-identical, and the list of programs that grow goes in the report.
3. `.kb/java-frontend.md`: "Proxies" (the trap naming this item) and "Reflection over the
   JDK's classes".
