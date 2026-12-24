# k87. Java library: `java.text` beyond the number and date formats

Difficulty: High

**Read `.kb/java-frontend-provenance.md` before writing anything.** Split from `.todo/k72`.

`java.text` has `MessageFormat` (types `number` and `choice`), `NumberFormat`,
`DecimalFormat`, `DecimalFormatSymbols`, `ChoiceFormat`, `Normalizer`, `Format`,
`FieldPosition`, `ParsePosition` and `ParseException` (`.kb/java-frontend.md`, "java.text:
DecimalFormat, NumberFormat, ChoiceFormat and a message's number and choice types"), and
since 2026-12-25 `SimpleDateFormat`, `DateFormatSymbols` and `DateFormat`'s factories over a
`GregorianCalendar` that may be not lenient ("java.text: SimpleDateFormat, DateFormatSymbols,
DateFormat's factories"). Probes and the JDK harness:
`.todo/artefacts/k87-java-library-java-text-beyond-messageformat/` (`dates/` for the date
formats). Left, by what programs name:

## Of the date formats (measured 2026-12-25)

- **A region's name in words.** `z` written of `America/Los_Angeles` is refused, `PST` read
  fails (UTC's and GMT's names and every offset are there). java.text's names are
  java.time's (`dates/ZoneWords.out`: 100 of 25,280 differ, the three-letter ids' root
  `zzzz`), so writing is a native bridge to `java.time.format.ZoneNames.name` by the zone's
  id and `DST_OFFSET != 0`. Decide by measuring first what it costs: every program making a
  `SimpleDateFormat` asks the default zone and so holds every region, and the names of all
  of them (not measured; `zone-names.txt` is 174 KB before a program's cut) would come with
  any pattern that may name `z` -- Jackson's RFC 1123 pattern does, in the Spring Boot
  Worker. A question over the patterns a program gives (`JavaLowering.namesPattern`'s kind,
  for `SimpleDateFormat`'s constructors and `applyPattern`) keeps the others out. Reading
  needs the region a JDK reads a name as: its default zone's names first, then the order of
  `DateFormatSymbols.getZoneStrings` (632 rows of 7), which `zone-names.txt` does not hold.
- **A week year read** (`Y`), `GregorianCalendar.setWeekDate` and `getWeeksInWeekYear`:
  `dates/Edges3.out`'s `week year` lines (the week date wins over the month and the day; a
  week year alone is the first day of its week 1; not lenient, a week outside is refused).
  `getWeekYear` before the year 1: 38 of 5,600 days differ from the rule
  (`dates/Edges2.out`).
- `DateFormat.Field`, a `FieldPosition` by attribute, `formatToCharacterIterator`
  (`dates/Members.out`'s `attribute` lines: six of the eighteen names and calendar fields).
- `SimpleDateFormat.setNumberFormat` (refused) and a number format changed after
  `getNumberFormat` (not followed): what a JDK asks of the number format. Writing follows
  neither grouping nor a digit count (`dates/Edges5.out`); reading goes through it.
- `DateFormatSymbols.getZoneStrings` / `setZoneStrings`; a calendar's `getDisplayName` /
  `getDisplayNames`, which a JDK asks of the format's calendar (`dates/CalTrace.out`).
- A name read is looked for among the default zone's names first by a JDK
  (`Greenwich Mean Time` is London under `Europe/London`); the British `GMT` is London's.
- A week of October 1582 in a calendar that is not lenient (refused: `dates/Edges.out`'s
  `1582` lines show `the specified date doesn't exist` where the lenient day is there).
- **`MessageFormat`'s `date` and `time` types, and the date a message writes with no type**
  (now `toString`; a JDK's is `DateFormat.getDateTimeInstance(SHORT, SHORT)`). The formats
  are there now; what is left is who pays: `MessageFormat.typed()` reads the types a
  constant pattern names (add `date` and `time`), but an untyped date would bring
  `SimpleDateFormat` and the calendar into every program formatting a message (the format
  and the calendar are 16 KB of hello-mvcfn-spring's Worker) unless a question keeps it to
  programs that can hand a message a `Date`.

## The rest

- `MessageFormat.parse` and `parseObject` (refused by name), its `list` and `dtf_*` types.
- `java.util.Currency` and `NumberFormat`'s `getCurrency` / `setCurrency`;
  `setInternationalCurrencySymbol` of any ISO 4217 code; the currency of a region other than
  US, GB and CA (refused where asked for). Spring's `CurrencyStyleFormatter` and
  `Jsr354NumberFormatAnnotationFormatterFactory` name them: 3 statements of the Spring Boot
  Worker throw for it (`Currency.getInstance(Locale)` twice, `DecimalFormat.setCurrency`).
- `DecimalFormat`'s strict reading (`setStrict(true)` is kept, its `parse` refused): the
  probe `Strict.java` of the artefacts records a JDK's answers, the rules not worked out.
- `CompactNumberFormat`, `getCompactNumberInstance` and the styles `compact_short` /
  `compact_long`.
- `BreakIterator`, `Collator`, `CharacterIterator`, `StringCharacterIterator`,
  `AttributedString`, `AttributedCharacterIterator`, `formatToCharacterIterator`.
- Each behaviour from a probe run under a JDK, as the number and date formats were; measure
  what each costs a program that names none of it.
