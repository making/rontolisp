# An annotation element's array answered by `Method.invoke` is an `Object[]`

Difficulty: Low

Goal: `Method.invoke` of an annotation element of a reference-array type answers an array of
the element's declared class, as a JDK does and as the direct call already does here.

Measured 2026-12-10 (interpreter, JVM jar, wasm Preview 1 alike; JDK 25 beside): with
`@interface Mapping { Verb[] verbs(); String[] paths(); Class<?>[] types(); int[] nums(); Verb one(); }`
on a class, `m.verbs()` answers `[LMini$Verb;`, but `Mapping.class.getDeclaredMethod("verbs").invoke(m)`
answers `[Ljava.lang.Object;` (`getReturnType().isInstance(..)` false); `paths` and `types`
the same; `int[]` and a single enum are right; `getDefaultValue()` is right. Spring Framework
reads every attribute this way (`AnnotationUtils.invokeAnnotationMethod`) and refuses the value:
`Attribute 'method' in annotation ...RequestMapping should be compatible with
...RequestMethod[] but a java.lang.Object[] value was returned` -- it stops every `@GetMapping`
controller (`.kb/webmvc-fn-lite.md`, "Annotated controllers").

1. A failing java-spec case first (the five elements above, invoked and called directly,
   printing the class name and `isInstance`), on the four backends.
2. Fix where the reflective call of an annotation element copies its array
   (`JavaAnnotations`, the member classes it writes; "Annotations read where the program runs"
   in `.kb/java-frontend.md`: each call answers a new array) so the copy keeps the component type.
3. Record the trap in `.kb/java-frontend.md` beside that passage.

Constraints: provenance rules of `.kb/java-frontend-provenance.md` (Javadoc and probes only).
A program reading no annotation reflectively stays byte-identical.
