# The default zone of a host that names none (JDK 25.0.5.1, 2026-12-25)

`HostZone.java`, written here, prints what a JDK answers for the default zone: `TimeZone`,
`ZoneId`, a zoned date-time, a clock, a `Date`'s text and a calendar. `run.sh CLASSES` runs it
under each `TZ` below and, with bubblewrap, on a host with neither `TZ` nor an
`/etc/localtime`; `HostZone.out` is what it printed.

- `TZ` a name no zone has (`nosuch`, `:nosuch`, `/nosuch/file`, `Nowhere/Here`, `UTC0`, `Z`),
  and neither `TZ` nor `/etc/localtime`: all of them `GMT`. This is what a `--no-wasi` module
  answers.
- `UTC`, `Etc/UTC`, `GMT0`: that name.
