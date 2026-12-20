# A served Java component without a scheduler, starting from its image

Difficulty: High

Goal: a Spring application served as a `wasi:http` component (`wasmtime serve`) is as small
and as soon to answer as its Worker. Today `examples/java/spring-boot-webmvc`'s component is
26,842,947 / 5,319,437 B (raw / gzip -9, 2026-12-20) and its first request takes 4.5-5.1 s
(8.3-9.3 s at `size`, 2026-12-14, `doc/en/java/spring-mvc.md`; not measured since), against the
Worker's 5,040,937 / 2,456,277 B and 423-504 ms. `wasmtime serve` makes a fresh instance every
128 requests and for every burst past the concurrent reuse, so the start is paid again and again.

Two levers the Worker has are refused to a component (`cli/CompileFrontend`):

- **One thread** (`Features.ONE_THREAD`, `--optimize=closed`): a component takes `closed` as
  `size`, because its host delivers events of its own among the threads
  (`.kb/java-frontend.md`, "One thread").
- **The start-up image and the fold** (`.kb/startup-image.md`): only a `--no-wasi` module at
  `closed`. A component's start-up may ask its host (environment, clock, files) for real.

Plan; measure first:

1. The component of today's tree: raw, gzip -9, first request and a later one under
   `wasmtime serve` with the compile cache warm and cold, the CPU of the start. How much of the
   first request is the program's start-up and how much the host's compile and instantiation.
2. The upper bound: what the module inside the component is at one thread, then with the image
   and the fold. A measuring switch is enough.
3. What one thread changes for a server: requests one instance takes at once
   (`--max-instance-concurrent-reuse-count`), an outgoing `wasi:http` request, a key-value or
   blob store call, `Thread.sleep`, a deadline. What cannot go on without the host's events is
   refused by name when compiled, never hung, and the levels other than `closed` do not move.
4. What a start-up image means where the host answers: a start-up that asks the host anything
   the image cannot know (environment variables, properties from a file, time, entropy) keeps
   its start-up in the module, as a Worker's does, unless the program or the build says
   otherwise. The stubs of a `--no-wasi` module ("no environment", "no file") are not the
   answers of a component and must not be taken for them silently.
5. Build the part that is sound and pays; the JDK's answers stay the component's.

Keep or close: built where the Boot component's raw falls by 30% or more, or its first request
by half or more. Where neither is in reach soundly, the numbers go to `.kb/startup-image.md` and
`.kb/java-frontend.md` and the item closes.
