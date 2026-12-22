# The Spring Boot example's build in half

Difficulty: High

## Why

`mvn package` of `examples/java/spring-boot-webmvc` (Spring Boot's `process-aot`, then two
`wasm` executions: the component and the Worker, each at `--optimize=closed` with its start-up
run where it is compiled) is what a user waits for at every change of a controller. The theme
is the build experience: size, build time and start-up of a Spring program on wasm.

Measured 2026-12-22 (`.kb/spring-native-lessons.md`, "The build's time"; two builds started
together, load 27 to 48, Oracle GraalVM 25.0.5.1): one execution after the other, as it was,
607 s wall / 1,923 CPU s / 4.7 GB RSS; with the two executions compiled at once
(`.kb/jvm-export.md`, "The plugin's `wasm` goal") and the clock check's second run beside the
first (`.kb/startup-image.md`, "The run") 313 s / 1,723 CPU s / 9.6 GB, the modules the same
bytes. The wall is at 52% of the base, the CPU at 90%: half is 303 s and 962 CPU s. On a
machine with less to spare (load 23 to 308) the same pair was 806 -> 464 s, 58%.

## What is left, measured

- **CPU**: of one compile's 950 CPU s the compile's thread takes 222, the JIT 473, the
  collector 82, the fold's walks and the parallel scans the rest. C2 in the place of the
  Graal JIT takes 17% less CPU at the same wall, C1 alone 35% less at 55% more wall: a
  JVM's flags, which the plugin does not set.
- **Wall**: no phase is the build. One compile is `Java.read` 49 s, the splices 24, the pruner
  8, the start-up run 26, the fold 57 (one thread walks, the compile's thread waits), the
  image 12, the backend 50, the shake 33; no method is a phase.
- **Memory**: a JVM that may take less than 8 GiB of heap (Maven's default on a machine of
  16 GB is 4) compiles one execution after the other, as before.

## Plan

1. The JIT's half of the CPU. Measure before anything is built: the compile in a JVM the
   plugin starts with flags of its own (C2, fewer compiler threads, an AOT cache of a
   training compile: what JDK 25's keeps for a JIT that is Graal), against the build's JVM;
   and the native binary as the compile's engine (no JIT; its serial collector took a quarter
   to a third of a compile, `.kb/startup-image.md`, "The image"). What changes how a build
   runs is weighed against what it saves.
2. The wall inside one compile, largest first: the fold's full walk; `Java.read`'s first
   pass (40 of its 49 s, kept only for what it learned: whether the Worker's lowering can
   start from what the component's learned, against the trap that a kept pass's output
   follows the history of the passes, `.kb/java-frontend.md`, "The lowering's passes");
   `LispPreludeLibrary.referencedBySurfaceForm` walked twice, by the prelude's splice and by
   the pruner's roots (3.6 s each); the trigger scans of `CompileFrontend.expand`, each a
   walk of the whole program.
3. A build after a change of one controller. Nothing is kept across builds: the status file
   is all or nothing, parsing is 3 s of a compile and every later phase is the whole
   program's. Find what a cache could keep soundly (an input changed always invalidates it),
   or record that there is none.
4. Two compiles at once under less heap: measure the pair under `-Xmx6g` and `-Xmx4g`, and
   lower `WasmMojo.CONCURRENT_HEAP_BYTES` only where they end no slower than one after the
   other.
5. The size rule's two backend runs (`auto` and `config`: `rest-controller`'s executions;
   Spring Boot's `all` has one): not measured here. Whether the image's module can be known
   to win before both are compiled, by a recorded margin, and what CPU that saves.

## Exit

Done when the build is at most half of the 2026-12-22 base in wall and in CPU, both builds
under one load, or the rest is measured and recorded as not worth its blast radius.
