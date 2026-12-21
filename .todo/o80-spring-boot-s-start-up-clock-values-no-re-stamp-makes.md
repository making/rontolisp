# Spring Boot's start-up keeps the clock in values no re-stamp makes

Difficulty: High

## Why

A start-up whose heap depends on the clock only through readings in ns, ms or s keeps its
image at `auto` and `config`, those values written again where an instance starts
(`.kb/startup-image.md`, "Re-stamps"): every Spring Framework example is off `all`. Spring
Boot's is not (measured 2026-12-22, `examples/java/spring-boot-webmvc`, second run 16.6 s).
Beside logback's `LoggerContext.birthTime` and its status entries' timestamps, which are
re-stamps, its heap keeps:

- `CachingDateFormatter$CacheTuple.cachedStr`, the date logback formatted last
  ("2026-01-01T00:00:00.000Z" vs "2039-02-02T01:01:01.001Z"). Its key `timestamp` is a
  re-stamp; written again alone, a log event at that millisecond would print the build's text.
- `SoftReferenceConfigurationPropertyCache.lastAccessed`, an `Instant`: `nanos` 0 vs 1,000,000
  (the reading's nanoseconds of its second).

The check names three differences, so the list may be longer. `config` and `auto` decline:
component 5,531,050 / 2,518,621 B, Worker 5,369,016 / 2,476,889 (raw / gzip -9). The pom asks
for `all` (5,153,858 / 2,495,843 and 5,011,998 / 2,458,065), whose times are the build's.

## Plan

1. The whole list: every difference of Boot's two runs, not the first three.
2. An `Instant` of the reading: `seconds` a re-stamp in s, `nanos` exactly the reading's
   nanoseconds of its second in both runs (offset 0 only: an offset would carry into the
   seconds).
3. A cache keyed by the reading (logback's `CacheTuple`): find a sound form -- the pair left
   where no reading finds it, its value made again as the instance starts -- or measure that
   none is, and say why.
4. With 1-3, Boot at `config` (component) and the default (Worker): the README's requests
   answered as a JDK answers them, sizes against `all`'s; docs `{en,ja}/compiling/wasm.md`,
   `java/spring-mvc.md`, the example's README and pom, `.kb`.

## Exit

Done when Boot's image is kept at `config` with every clock value its instance's, or the
values that keep it at `all` are measured and recorded as beyond a sound re-stamp.
