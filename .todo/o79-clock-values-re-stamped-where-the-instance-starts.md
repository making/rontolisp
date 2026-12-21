# Clock values re-stamped where the instance starts

Difficulty: High

## Why

Since the start-up image levels (`.kb/startup-image.md`), `auto` and `config` keep an image only
where a second run with another clock leaves the same heap. Every Spring example's start-up keeps
the clock (`AbstractApplicationContext.startupDate`, logback's `LoggerContext.birthTime` and
`InfoStatus.timestamp`), so they compile at `all`, with the date of the build
(`outputTimestamp`, 2026-01-01T00:00:00Z) in those fields -- the narrowing the levels were meant to
remove.

And at `auto` a `--no-wasi` start-up is declined at `%HOST-GETENV` (2026-12-22, CLI default,
raw / gzip -9: hello-mvcfn-spring Worker 926,000 / 503,136 at `all` -> 2,070,977 / 994,095;
rest-controller 2,137,496 -> 2,390,879; mvcfn-spring 1,846,305 -> 2,134,176; hello-servlet
220,172 -> 256,619), though a `--no-wasi` module has no environment, arguments, working directory
or files where it runs either: the run's answers are the module's own, nothing is fixed.

## Plan

1. `--no-wasi` at `auto`: the environment, the arguments, the working directory and a file's
   presence answer as the module answers (nothing), as before the levels; only the clock is
   checked. Components keep `auto`'s declines.
2. A clock value re-stamped: of the slots the two runs differ in, one whose two values differ by
   exactly the two readings' difference in a unit the clock gives (ms, ns, s; a `long`, an `int`
   of seconds, a boxed one) is an offset from the reading, and the module writes it again from the
   instance's own reading as it starts. Any other difference (a formatted date, a string, a
   computed deadline in another unit) declines as now, named. A monotonic reading likewise
   against the instance's monotonic clock.
3. With 2, measure each Spring example at `auto` (Workers) and `config` (Boot): image kept,
   `startupDate` the instance's, raw / gzip -9 against today's `all`. Move the examples back off
   `all` where the image is kept; no Worker may grow by more than the re-stamp's own code
   (measure it, report it).
4. doc `{en,ja}/compiling/wasm.md` and `maven-plugin.md`, the examples' READMEs, `.kb`.

## Exit

Done when 1 is in, 2 is in or measured not to be sound, and every example is measured at the
level it then uses. If the second run's differences include non-clock slots (an identity hash,
an order), record them and rewrite this item around them.
