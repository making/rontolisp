# k87. Java library: `java.text` beyond the number and date formats

Difficulty: High

**Read `.kb/java-frontend-provenance.md` before writing anything.** Split from `.todo/k72`.

`java.text` has `MessageFormat` (types `number`, `choice`, `date` and `time`), `NumberFormat`,
`DecimalFormat`, `DecimalFormatSymbols`, `ChoiceFormat`, `SimpleDateFormat` (every letter; a
week year read; a region's name written), `DateFormatSymbols`, `DateFormat`'s factories,
`Normalizer`, `Format`, `FieldPosition`, `ParsePosition` and `ParseException`, over a
`GregorianCalendar` with week dates that may be not lenient (`.kb/java-frontend.md`,
"java.text: DecimalFormat, NumberFormat, ChoiceFormat and a message's number and choice
types" and "java.text: SimpleDateFormat, DateFormatSymbols, DateFormat's factories"). Probes
and the JDK harness: `.todo/artefacts/k87-java-library-java-text-beyond-messageformat/`
(`dates/` for the date formats). What a program's patterns name decides what it holds
(`JavaIntrinsics.TELLING`): a new member that takes a pattern tells it there. Left, by what
programs name:

## First: what the date formats cost a program that names none

- By a week year read and a message's dates and times, raw / gzip -9 (2027-01-02):
  rest-controller 1,127,145 / 695,727 -> 1,127,936 / 696,142, spring-boot-webmvc
  2,469,656 / 1,567,509 -> 2,470,373 / 1,568,009, hello-mvcfn-spring 410,461 / 281,791 ->
  410,509 / 281,967. A region's name written adds nothing to them.
- rest-controller's by function (`-Drontolisp.wasm.debug-func-sizes=true`, 811 B of bodies):
  `Y` read 387 (`GregorianCalendar.setWeekDate` 227, `SimpleDateFormat.Reading.tell` 160),
  reflection's tables of calls (`%jdk-methods`) 70, the quotes of a message's style
  (`MessageFormat.styled`) 60; the other 294 are the writing and the reading of a letter laid
  out anew and small differences of many functions, not told apart. hello-mvcfn-spring holds
  no date format: 13 B of the same tables and 33 B of data, which rows not looked at.
  spring-boot-webmvc not compared (it holds the same functions).
- Not tried, for the 387: hold the reading of `Y` only where the program's own source gives a
  pattern that may name it or a constant does, as `JavaIntrinsics.OWN_ZONE` is for `z`, and
  refuse it by name where reflection or a library's computed pattern brings it, as before.
  `weekYears()` answers for `Y` written too, which no sign may leave out: it would write the
  year of the calendar without a word.

## Of the date formats

- `Calendar.getDisplayName` and `getDisplayNames` (refused by name): programs ask a month's
  and a day's name by them; a JDK asks them of the format's calendar too
  (`dates/CalTrace.out`).
- **A region's name read** (`PST`): the region a JDK reads a name as is its default zone's
  where that has the name, else the first in the order of
  `DateFormatSymbols.getZoneStrings` (632 rows of 7), which `zone-names.txt` does not hold.
  `Greenwich Mean Time` is London under `Europe/London`; the British `GMT` is London's. With
  it `DateFormatSymbols.getZoneStrings` / `setZoneStrings`.
- `DateFormat.Field`, a `FieldPosition` by attribute, `formatToCharacterIterator`
  (`dates/Members.out`'s `attribute` lines: six of the eighteen names and calendar fields).
  A plan not tried: a package-private `FieldPosition` that collects the runs of fields a
  format writes, made only where `formatToCharacterIterator` is reached.
- `SimpleDateFormat.setNumberFormat` (refused) and a number format changed after
  `getNumberFormat` (not followed): what a JDK asks of the number format. Writing follows
  neither grouping nor a digit count (`dates/Edges5.out`); reading goes through it.
- `getWeekYear` before the year 1 (refused): 38 of 5,600 days differ from the rule
  (`dates/Edges2.out`), `setWeekDate` there too.
- A week of October 1582 in a calendar that is not lenient (refused: `dates/Edges.out`'s
  `1582` lines show `the specified date doesn't exist` where the lenient day is there).

## The rest

- `java.util.Currency` and `NumberFormat`'s `getCurrency` / `setCurrency`;
  `setInternationalCurrencySymbol` of any ISO 4217 code; the currency of a region other than
  US, GB and CA (refused where asked for). Spring's `CurrencyStyleFormatter` and
  `Jsr354NumberFormatAnnotationFormatterFactory` name them: 3 statements of the Spring Boot
  Worker throw for it (`Currency.getInstance(Locale)` twice, `DecimalFormat.setCurrency`).
- `MessageFormat.parse` and `parseObject` (refused by name), its `list` and `dtf_*` types. A
  `Date` only reflection hands a message is written as its `toString` by an argument of no
  type (`JavaLowering.hands` does not see it).
- `DecimalFormat`'s strict reading (`setStrict(true)` is kept, its `parse` refused): the
  probe `Strict.java` of the artefacts records a JDK's answers, the rules not worked out.
- `CompactNumberFormat`, `getCompactNumberInstance` and the styles `compact_short` /
  `compact_long`.
- `BreakIterator`, `Collator`, `CharacterIterator`, `StringCharacterIterator`,
  `AttributedString`, `AttributedCharacterIterator`.
- Each behaviour from a probe run under a JDK, as the number and date formats were; measure
  what each costs a program that names none of it.

## Of the size (Preview 1, raw / gzip -9, 2027-01-02)

- A date pattern computed where the program runs names every letter: 113,837 / 61,871
  against 75,510 / 44,771 of `yyyy-MM-dd HH:mm:ss`; the names of every region are 10.7 KB of
  it. A program of `EEE, dd MMM yyyy HH:mm:ss zzz` whose zone is set to GMT holds them too
  (89,646 / 52,325, 78,609 / 46,177 without): what zones a format can be given is not asked.
- A `Date` handed on as an object brings a date format to every message: 132,699 / 69,598
  against 79,714 / 38,986 of one only joined to a text.
