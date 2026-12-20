# A lowering foresees its annotation classes below 64 reflection entries

Difficulty: Medium

A program whose lowering writes 64 or more annotation classes (`JavaClasses.ANNOTATIONS_BASE`)
is lowered again from the start, under `Annotations.Base`; the first pass starts so only where
the program's own reachability metadata has 64 reflection entries or more
(`JavaClasses.foreseesAnnotations`, `.kb/java-frontend.md`, "Many annotation classes
foreseen"). Below that the metadata tells nothing: rest-controller (8 entries, 236 annotation
classes) and spring-di (1 entry, 145 classes) still lower a pass that is stopped at its 64th
class, 10.3 s of 23.5 and 8.6 s of 18.7 main-thread CPU (measured 2026-12-21 on ccf22c2ee).

Plan; measure first:

1. What decides the count before the first pass: the annotation types the program and its
   source path reach (its imports, the annotations on its classes, the jars' `spring.factories`
   or AOT sources), and how far each one is from the count the pass writes, for every Java
   example and the corpus' 33 programs.
2. A foresight that is never wrong in the direction that costs (foreseeing 64 where fewer are
   written loses only the base's bytes if the program is lowered again; check what it does).
3. Or make the first pass's work reusable when it stops: what of it is kept (trees, tables).

Keep: the same bytes for every program (Java examples' Workers and components, the corpus, the
size report), and the passes' main-thread CPU of rest-controller and spring-di down by 5 s or
more each; otherwise record the numbers in `.kb/java-frontend.md` and close.
