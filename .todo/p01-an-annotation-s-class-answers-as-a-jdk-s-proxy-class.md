# An annotation's class answers as a JDK's proxy class: in no class, no member, not static

Difficulty: Low

## Why

An annotation the program reads is an instance of a class the lowering writes
(`JavaAnnotations.implementation`), nested in the class making the annotations; a JDK's is
an instance of a proxy class. Probed 2026-12-23 on JDK 25.0.5.1 with an annotation of a
nested annotation type: its class's `getEnclosingClass()` and `getDeclaringClass()` are
null, `isMemberClass()` false, `Modifier.isStatic` of its modifiers false; the subset
answers the class making it, the class making it, `true` and `true`.
`getDeclaredConstructor()` already throws as a JDK's does (`.kb/java-frontend.md`, "A class
written for annotations answers no constructor of no parameter").

## Plan

1. `JavaLowering.classEnclosingFunction` answers no enclosing class of a class of an
   `annotationValueSource`, and `classModifiers` no static bit for one. Measured before
   o89's search of spread keys (raw / gzip -9): the Boot Worker -611 / -497,
   `rest-controller` -542 / -338, `mvcfn` `-Pspring` -63, `spring-boot-rest-client` +107 /
   +761, `hello-mvcfn` `-Pspring` +13 / +34 (the enclosing class alone); measure again.
2. A line of java-spec `a-class-is-a-value` (`annotated()`), the four answers as a JDK's
   on the four backends; `doc/{en,ja}/java/deviations.md`, the annotation's class.

## Exit

The four answers as a JDK's on the four backends, every module listed that grows.
