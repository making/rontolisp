Probes written here, run under JDK 25.0.5.1 (`java X.java > X.out`), from which the weeks and
Julian days of a calendar of the program's own and a calendar's id and name were taken
(.kb/java-frontend.md, "java.time: the weeks of a calendar of the program's own"). `Weeks`,
`Resolve`, `ShiftedWeeks`, `Ids`, `Over` and `Named` print the same lines under `rontolisp` on the
four backends, but for what a JDK alone can print: the loader of a launched source file in a
`ClassCastException` (a compiled class's is `'app'`, as the library writes), the identity of a
formatter's part in its text (the library: `ChronologyId`, `ChronologyText(style)`), and the
calendars a JDK has beside ISO's (`Japanese`, `ThaiBuddhist`, `Minguo`, `Hijrah-umalqura`).

- `Weeks`: `Thirteen`, a calendar of twelve months of 30 days and a thirteenth of 5 or 6 (a
  year divisible by 3), its 2026 from ISO's 2026-03-01; every `WeekFields` field read, its
  range and `with`, for four kinds of weeks, around six years' ends; its date-times'.
- `Resolve`: the same calendar's weeks and Julian days read by a formatter in each resolver
  style, with a year, a month or a week-based year; the letters `YYYY-ww-e` and `W`.
- `Trace`: the same, the calendar noting each call a JDK makes of it (not matched: the order
  of the calls is a JDK's own; what they show is in the .kb).
- `ShiftedWeeks`: java-spec's `Shifted` (ISO's years a hundred later, `range` left to the
  interface): which length of a year a JDK reads.
- `Ids`, `Over`, `Named`: `appendChronologyId` and `appendChronologyText` written for each kind
  of value, with an override, in an optional part, padded, and read; a calendar's own
  `getDisplayName` not asked.
- `AllNames`: ISO's name and a program's own calendar's in each of a JDK's 1,158 locales.
- `EraRead`: a calendar read is the one the rest of the text is read in, undone with a failed
  optional part.
- `Eras`: the eras and months a calendar of each type writes (the words of `buddhist`,
  `japanese`, `roc` and the `islamic` kin: not yet in the library).
