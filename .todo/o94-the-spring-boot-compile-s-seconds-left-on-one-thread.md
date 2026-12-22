# The Spring Boot compile's seconds left on one thread

Difficulty: High

## Why

`mvn package` of `examples/java/spring-boot-webmvc` by the native binary is 44% to 48% of
the build it was, one execution after the other in the JVM
(`.kb/spring-native-lessons.md`, "The build's time": the five pairs of 2026-12-22, 220 to
315 s a build). Its wall is one compile's, and a compile is still one thread after
another: what a user waits for at every change of a controller.

## Where it stands

The Worker's compile by the native binary recording its own samples
(`NATIVE_IMAGE_OPTIONS=--enable-monitoring=jfr`, `jdk.ExecutionSample`; 2026-12-22, load 26
to 56): 232 s, of which the lowering's two lists kept since take 11 (its first pass 46 ->
35 s). By phase, s of wall: `Java.read` 50 (the first pass 35, the kept one 11), the
splices and the prelude 14, the pruner 4, the start-up run 38, the fold 46, the image 6,
the backend up to the module 40 (the scans before the expansion 6, the expansion 6, the
scans and rewrites behind it 14, the code 12), the shake 21 (`WasmRefTypeFolder` 6, the
parameter passes 4.5, the outliner 4.4, the data pack 2.7).

## Plan

Each measured, largest first; a candidate is kept only where the modules are the same bytes
(the Worker and the component, the examples' corpus).

1. The lowering's first pass, kept only for what it learned: the lists the class table's
   version empties are made again at nearly every call site while classes are registered
   (`.kb/java-frontend.md`, "The lowering's passes"). `bodies`' found bodies 2.8 s,
   `implementation` 2.1 s, `searchesClasses` 1.0 s; the library's resource asked for each
   new name 1.0 s (`Class.getResourceAsStream`, slow in an image: an index of the library's
   files made where the jar is built would answer it); the functions over the class
   objects 11.6 s, made again at each of eight rounds.
2. `WasmRefTypeFolder`: 6 s on one thread, every function walked at each sweep of a least
   fixpoint and its body decoded again at each walk. The sets only grow, so the sweeps can
   run on threads with the joins of what other walks read applied between sweeps: the same
   fixpoint, to be shown by the bytes.
3. The fold's walk: 46 s on one thread, flat (`widened` 7%, the identity tables of the
   walk's notes 8%). Its answer is its order's (the contexts are made as the walk meets
   them), so neither threads nor another order keep the bytes: what is left is the walk's
   own cost per form (its three string switches a form, its lists of arguments).
4. The code of the defuns: 12 s, one defun after another over shared tables.
5. The start-up run: 38 s by the binary against 26 to 34 in a JVM.

## Exit

Done when the Worker's compile by the native binary is 30 s shorter than by the binary of
the tree that filed this item, the two under one load, in three pairs, the modules the
same bytes; or each item is measured and recorded as not worth its blast radius.
