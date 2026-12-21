# Start-up image levels, and a clock checked by a second run

Difficulty: High

## Why

A start-up run where the program is compiled keeps the clock it read: `%unix-nano-time` is the
build's reading (`SOURCE_DATE_EPOCH` / `project.build.outputTimestamp`; the Java examples set
2026-01-01T00:00:00Z) on `--no-wasi` by default, and on a component only under
`startupImage(true)`, which fixes the environment, the files, the zone and the clock at once.
A value the start-up keeps that the clock made (a start time, a TTL or expiry computed at start,
a scheduler's first run, a cached `ZoneId`) is then the build's, not the deployment's. That
coarse switch narrows where the image can be used. The handlers' own reads are the host's and
stay so.

## Plan

1. **A second run decides the clock.** Run the start-up twice with two clock readings that
   differ in every field (year, month, day, weekday, hour, minute, second, millisecond; the
   monotonic clock too), concurrently, and compare the two images with the recorded output left
   out. Equal: the clock reached only the output (log lines), and the image is kept. Different:
   name the first objects that differ (class and field path) in the decline / warning.
   Measure the compile cost (Boot's start-up run ~20 s CPU; memory of two runs).
2. **Levels** for `-Drontolisp.startup-image`, `CompileFrontend.Options.startupImage`,
   `WasmSourceCompiler.startupImage` and the Maven plugin's `startupImage`, replacing the
   three-valued option (keep `false` / `true` as aliases of `off` / `all` if that costs nothing):
   - `auto` (default): environment, arguments, files and the zone end the run, as the strict
     component run does now; the clock is kept only where step 1 shows the image does not
     depend on it, on `--no-wasi` modules and components alike (this replaces the user's
     2026-12-08 decision that the `--no-wasi` start-up reads the build's clock).
   - `config`: the environment, arguments, files and zone are the build's (Spring Boot's case);
     the clock as in `auto`, a dependent image declined with a warning naming where.
   - `all`: today's `true`; a clock-dependent image is kept, with the warning.
   - `off`.
3. Measure every example compiling an image (`hello-mvcfn`, its lite build, `rest-controller`,
   `spring-boot-webmvc`, `hello-servlet`, the Workers): which start-ups read the clock, whether
   the image depends on it, raw / gzip -9 per level. An example whose start-up turns out to
   depend on the clock is reported, not silently moved to `all`.
4. `doc/{en,ja}/compiling/wasm.md` (the start-up section and its table of fixed answers),
   `doc/{en,ja}/compiling/maven-plugin.md`, the examples' READMEs and poms,
   `.kb/startup-image.md`.

## Exit

Done when the levels are in, the clock check runs at `auto` and `config`, every example is
measured and documented, and no Worker grows (or the growth is measured and accepted). If step 1
shows the second run cannot tell (e.g. the image is not deterministic between two runs), record
the measurement in `.kb/startup-image.md` and rewrite this item around it.
