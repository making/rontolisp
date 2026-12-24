# p77. A `--no-wasi` module holds every region for a default zone that can only be GMT

Difficulty: Medium

Found while measuring k87 (2026-12-25). `TimeZone.getDefault()` -- and with it
`Calendar.getInstance()`, `new GregorianCalendar()` and every `SimpleDateFormat` made --
notes every region of the tz database, since the host names its zone where the program runs
(`JavaLowering.namesHostZone`, `TimeZone.host0`; `.kb/java-frontend.md`, "Calendar,
GregorianCalendar, TimeZone, SimpleTimeZone", "Who pays"). A module compiled `--no-wasi` has
no host that could name one: `--no-wasi --host-output` imports `env.fd_write` alone, so
`System.getenv("TZ")` and the link `/etc/localtime` answer nothing and the default zone is
`GMT` at every run. Run so under Node 24 with `TZ=Asia/Tokyo` and the glue `--emit-js-glue`
writes, a program printing `TimeZone.getDefault().getID()`, `System.getenv("TZ")` and the
default calendar's raw offset prints `GMT null 0` (2026-12-25).

Measured 2026-12-25 (`--no-wasi --host-output --optimize=closed`, raw / gzip -9 B):
`Calendar.getInstance()` 72,492 / 46,421 against
`Calendar.getInstance(TimeZone.getTimeZone("UTC"))` 39,895 / 19,694. Every region is
32,597 / 26,727 B of such a module (data 22,364 against 3,229, code 47,923 against 35,250),
and gzip takes little of it: a Worker's limit is on that side.

- Decide first what a `--no-wasi` module's default zone may be: whether a host glue
  (`--emit-js-glue`, `--emit-worker-entry`, a `--host-*` switch) could hand it a zone, and
  whether one should. If none can, answer the host's zone where such a module is compiled
  (`TimeZone.host0`, and `ZoneId.systemDefault()`'s reading of the host), so that no region
  is noted for the default zone.
- Measure the Spring Workers before deciding (hello-mvcfn-spring, rest-controller,
  spring-boot-webmvc): they seem to hold every region for another reason -- a zone id
  computed where the program runs, as `TimeZone.getTimeZone(String)` and `ZoneId.of(String)`
  of Spring's converters and editors give one -- and then this takes nothing from them; the
  next question is which of those calls a closed build can prove unreached. The sign: when
  `TimeZone.getDefault()` became reached in them (k87, 2026-12-25) their data sections grew
  2,317 / 2,611 / 3,510 B, not the 19,135 B every region is of `Calendar.getInstance()`'s.
- A program naming a region by a constant keeps that region, as now.
