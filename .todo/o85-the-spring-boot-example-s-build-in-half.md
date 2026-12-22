# The Spring Boot example's build in half

Difficulty: High

## Why

`mvn package` of `examples/java/spring-boot-webmvc` (Spring Boot's `process-aot`, then two
`wasm` executions: the component and the Worker, each at `--optimize=closed` with its start-up
run where it is compiled) is what a user waits for at every change of a controller. The theme
is the build experience: size, build time and start-up of a Spring program on wasm.

## Where it stands

Measured 2026-12-22 (`.kb/spring-native-lessons.md`, "The build's time"; Oracle GraalVM
25.0.5.1, 64 logical CPUs). The base is one execution after the other in the JVM running
Maven. Under one load (61 falling to 47: the at-once builds run again beside the base until
it ends), the modules the same bytes in every build:

| | wall s | CPU s |
| --- | --- | --- |
| one execution after the other in the JVM (the base) | 627 | 2,172 |
| the two at once in the JVM | 353, then 298 (52%) | 1,975, then 1,757 (86%) |
| the two at once by the native binary | 330, then 308 (51%) | 977, then 899 (43%) |

**The CPU is under half**, by the rontolisp native binary the plugin compiles with on Linux
from the build after the first (`.kb/jvm-export.md`, "The plugin's `wasm` goal": `engine`).
**The wall is at half and no lower**: 49% to 58% of the base over three pairs, the more the
less the machine has to spare. It is one compile's, the two running at once, and by the
binary a compile is as long as in the JVM.

## What is left, measured

One compile by the binary is the JVM's wall phase for phase (2026-12-22, the merged tree,
load 27 to 35; s of wall, the component by the binary / in the JVM; the Worker's within a
few seconds but its start-up run, 40 / 33): `Java.read` 50 / 55, the splices and the
prelude 20 / 21, the pruner 8 / 7, the start-up run 27 / 25, the clock check 5 / 3, the
fold 62 / 61 (one thread walks, the compile's thread waits: 5 s of its own), the image 7 /
8, the backend 43 / 52, the shake 23 / 32; the compile 245 / 264 s, 360 / 965 CPU s. The
binary saves the JIT's CPU, not the pipeline's seconds.

## Plan

1. The wall inside one compile, largest first: the fold's full walk, a quarter of the
   wall on one thread; `Java.read`'s first pass (40 of its 50 s, kept only for what it
   learned, against the trap that a kept pass's output follows the history of the passes,
   `.kb/java-frontend.md`, "The lowering's passes"); the backend's scans and rewrites
   between the expansion and the wrappers (16 s, not on threads);
   `LispPreludeLibrary.referencedBySurfaceForm` walked twice, by the prelude's splice and
   by the pruner's roots (3.6 s each in the JVM); the trigger scans of
   `CompileFrontend.expand`, each a walk of the whole program.
2. `-O3` for the binary: a Spring compile 141 s where it was 151, for 33 MB more of binary
   (2026-12-14, `.kb/startup-image.md`, "The image"), weighed as what the plugin
   downloads: the compile's wall against the binary's size.

## Exit

Done when the build by the native binary is at most half of the base in wall, both builds
under one load, in three pairs; or each item of the plan is measured and recorded as not
worth its blast radius.
