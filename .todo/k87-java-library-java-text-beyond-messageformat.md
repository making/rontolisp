# k87. Java library: `java.text` beyond the number formats

Difficulty: High

**Read `.kb/java-frontend-provenance.md` before writing anything.** Split from `.todo/k72`.

`java.text` has `MessageFormat` (types `number` and `choice`), `NumberFormat`,
`DecimalFormat`, `DecimalFormatSymbols`, `ChoiceFormat`, `Normalizer`, `Format`,
`FieldPosition`, `ParsePosition` and `ParseException` (`.kb/java-frontend.md`, "java.text:
DecimalFormat, NumberFormat, ChoiceFormat and a message's number and choice types"; probes and
the JDK harness: `.todo/artefacts/k87-java-library-java-text-beyond-messageformat/`). Left,
by what programs name:

- `DateFormat`, `SimpleDateFormat`, `DateFormatSymbols` over `java.util.Date`, `Calendar` and
  `TimeZone` (l79), its pattern letters beside `DateTimeFormatter`'s (k43), and with them
  `MessageFormat`'s `date` and `time` types and the date a message writes with no type (now
  `toString`). The words are CLDR's in the five locales; reuse `java.time.format.Texts`.
- `MessageFormat.parse` and `parseObject` (refused by name), its `list` and `dtf_*` types.
- `java.util.Currency` and `NumberFormat`'s `getCurrency` / `setCurrency`;
  `setInternationalCurrencySymbol` of any ISO 4217 code; the currency of a region other than
  US, GB and CA (refused where asked for).
- `DecimalFormat`'s strict reading (`setStrict(true)` is kept, its `parse` refused): the
  probe `Strict.java` of the artefacts records a JDK's answers, the rules not worked out.
- `CompactNumberFormat`, `getCompactNumberInstance` and the styles `compact_short` /
  `compact_long`.
- `BreakIterator`, `Collator`, `CharacterIterator`, `StringCharacterIterator`,
  `AttributedString`, `AttributedCharacterIterator`, `formatToCharacterIterator`.
- Each behaviour from a probe run under a JDK, as the number formats were; measure what each
  costs a program that names none of it.
