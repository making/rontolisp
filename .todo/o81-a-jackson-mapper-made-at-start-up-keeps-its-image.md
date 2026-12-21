# A Jackson mapper made at start-up keeps its image

Difficulty: High

## Why

A start-up that makes a Jackson mapper (Spring MVC's converter with Jackson on the class path,
Spring Boot's, a program's `static final` mapper) keeps two values of the clock that no re-stamp
makes (`.kb/startup-image.md`, "Spring Boot's clock values", measured 2026-12-22 on
`spring-boot-webmvc`, Jackson 3.1.8):

- `ByteQuadsCanonicalizer._seed`: `((int) ms + (int) (ms >>> 32)) | 1` of
  `System.currentTimeMillis()` (`createRoot()`), the root table otherwise empty.
- `StdDateFormat.CALENDAR`: a `GregorianCalendar` of the time; `time` is a re-stamp, `fields` the
  time's calendar fields.

So such a start-up is declined at `auto` and `config` (left to the module: the larger module, the
slower first request), and `all` keeps both at the build's. Spring Boot stays at `all` whatever
comes of these: logback's cache of the last date it formatted is right only by logback's code.
A Spring Framework application or a plain program on Jackson has no such cache.

## Plan

1. Measure first, the whole list under `-Drontolisp.startup-image.debug=true` at `auto`: a
   program on Jackson alone (a `static final JsonMapper`, a handler writing a record), and
   `rest-controller` with Jackson's converter in the place of tiny-json (a scratch copy).
2. The calendar: a `java.util.Calendar` of the library whose `time` is a re-stamp and whose fields
   are that time's in both runs is made again where the instance starts by the library's own
   computation of the fields from the written time, after the re-stamps. The same for a
   `java.time` value of a reading (`LocalDateTime.now()`, `ZonedDateTime.now()`) if the
   measurement finds one.
3. The seed: a value the program computes from a reading by integer operations alone, made again
   from the module's reading -- the run keeps the derivation (the reading's operations as an
   expression while they stay integer arithmetic) and the image evaluates it as it starts; a
   value whose derivation passes a test or a table stays a difference. Or measure that the
   interpreter cannot carry it soundly, and say why.
4. With 2 and 3, the measured programs at `auto`: the answers a JDK gives, the sizes against
   `all`'s; `.kb`, `doc/{en,ja}/compiling/wasm.md`.

## Exit

Done when a Jackson mapper made at start-up leaves an image kept at `auto` with every clock value
its instance's, or the values that keep it out are recorded as beyond a sound re-make.
