Probes written here, run under JDK 25.0.5.1 (`java X.java > X.out`), from which the resolving order
of `java.time.format.Parsed` and the text of a zone's refusal were taken (.kb/java-frontend.md,
"java.time: an instant read beside a date or a time"). Every probe prints the same lines under
`rontolisp` (the interpreter) but `PeriodProbe`, which prints a resolved map unsorted (a JDK's hash
order, not copied).

- `InstantProbe`: an instant (`appendInstant`) beside a date, a time, an offset, a zone, a day's
  period, weeks, a quarter, an epoch day and a second of the day, in each resolver style; in ISO's
  calendar and in two of the program's own (`Shifted`, `Thin`).
- `Order`: the instant's second of the day is put before its offset.
- `PeriodProbe`, `Period2`, `Period3`: a day's period beside the hours of a day, an instant and a
  field of the program's own; the half of `h B` made after the fields of a whole day.
- `Others`: a field of the program's own putting a time field is made hours after it.
- `ZoneRefusalProbe`: `Unable to extract ZoneId from temporal ..` by a formatter of no calendar and
  of ISO's, for each class.
