# n35. java.time: `with` of a field checks the class the field answers

Difficulty: Low

A JDK's `LocalDateTime`, `ZonedDateTime` and `OffsetDateTime` (and the other ISO classes) cast
what `TemporalField.adjustInto` answers to their own class: a field answering a `LocalDate`
(`WeekFields`' week-based year does: it answers a date for any value, a JDK 25's answer) is
refused, `class java.time.LocalDate cannot be cast to class java.time.LocalDateTime
(java.time.LocalDate and java.time.LocalDateTime are in module java.base of loader 'bootstrap')`.
The library returns what the field answers unchecked (a `LocalDate` typed as a `LocalDateTime`),
and its `WeekFields` answers a date-time for an ISO date-time.
`.todo/artefacts/n35-with-of-a-field-checks-the-class/` (`Wrong`, `IsoWby`: JDK 25.0.5.1).
A calendar of the program's own already refuses (`ChronoLocalDateTimeImpl.ensured`).

To do: check the class where each ISO class's `with(TemporalField, long)` and
`with(TemporalAdjuster)` takes a field's or an adjuster's answer, in a JDK's words
(`AbstractChronology.castRefused`), and make `WeekFields`' week-based year answer the date; measure
what every program using `with` pays and keep it out of programs that make no field of their own
where it can be.
