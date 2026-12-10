# `java.beans`: what Spring Framework's binding and bean introspection reach

Difficulty: Medium

Goal: the part of `java.beans` Spring Framework 7.1's spring-beans reaches on a request's
binding and on a configuration's `@Autowired` setter, written for the subset: `PropertyEditor`,
`PropertyEditorSupport` (with `PropertyChangeListener`/`PropertyChangeEvent`),
`PropertyDescriptor`, `FeatureDescriptor`, `BeanInfo`, `SimpleBeanInfo`, `BeanDescriptor`,
`IndexedPropertyDescriptor`, `IntrospectionException`, `Introspector` as far as it is reached,
`ConstructorProperties` -- each member as JDK 25 answers it. Absent today: a library class naming
one is withdrawn (`.kb/java-frontend.md`, "Spring Framework's spring-context": "`java.beans`
stays absent").

Measured 2026-12-10 (`.kb/webmvc-fn-lite.md`, "Annotated controllers"): spring-core, -beans,
-context, -web and -webmvc name `java.beans` in 98 files (`PropertyEditor` 59 times,
`PropertyEditorSupport` 38, `PropertyDescriptor` 31, `Introspector` 11). What runs:

- `@RequestParam int` with no `ConversionService`: `TypeConverterDelegate` asks the default
  editors, `PropertyEditorRegistrySupport.createDefaultEditors` makes all 47 at once, and the
  first (`CharsetEditor`) is withdrawn: `NoClassDefFoundError` naming `PropertyEditorSupport`,
  a 500 where a JDK answers 200. With a `ConversionService` the success path skips the editors,
  but a failed conversion (`?a=x`, a JDK's 400 through the `@ExceptionHandler`) falls back to
  them: 500.
- `@EnableWebMvc`: `CachedIntrospectionResults` for `DelegatingWebMvcConfiguration`'s
  `@Autowired setConfigurers` (`PropertyDescriptorUtils`): `NoClassDefFoundError` naming
  `PropertyDescriptor`; the context does not start.

1. java-spec cases first, against JDK 25: an editor of the program's own extending
   `PropertyEditorSupport` (`setAsText`, `getAsText`, `getValue`, the listeners' events), a
   `PropertyDescriptor` of a getter/setter pair (name, read and write methods, property type,
   `equals`), `Introspector.decapitalize`, what `Introspector.getBeanInfo` answers for a class
   of the program if Spring's path reaches it (measure first: Spring 7.1's
   `SimpleBeanInfoFactory` may build its descriptors without it).
2. The classes, written from the Javadoc (`src/main/resources/am/ik/rontolisp/java/library/`,
   the library's Java source); `jdk-members.txt` regenerated (`JavaJdkMembersTest`).
3. Measure what the default editors cost the controller probe's Worker module (raw and gzip -9)
   and the first request's time; record in `.kb/webmvc-fn-lite.md`.
4. `doc/{en,ja}/java/classes.md`, `.kb/java-frontend.md`.

Constraints: provenance rules of `.kb/java-frontend-provenance.md` (Javadoc and probes only;
nobody reads OpenJDK's sources). A program naming no `java.beans` class stays byte-identical;
spring-di's and hello-mvcfn-spring's sizes recorded before and after (a class withdrawn today
that now lowers may grow them).
