# Probes of `java.text`'s number formats (JDK 25.0.5.1, 2026-11-30)

Written here and run under JDK 25.0.5.1 (`java -Duser.language=en -Duser.country=US X.java >
X.out`). Every behaviour of the library's `DecimalFormat`, `NumberFormat`,
`DecimalFormatSymbols`, `ChoiceFormat` and of `MessageFormat`'s number and choice types comes
from one of these outputs; nothing from OpenJDK's source or from the documentation's prose.
Each probe but `Digits`, `Strict`, `Currencies` and `Hashes` prints the same lines under
rontolisp on the four backends, but for what the library refuses by name (a locale whose data
it does not carry, `compact_short`, the date and time types), the count of available locales
(a JDK's 1,158, the library's five), two `NullPointerException` messages naming a JDK's
fields (`Setters`) and the older digits of `1e23` and `2e23` (`Rounding`).

| Probe | What it settles |
|---|---|
| `Grammar` | every pattern of up to four of `# 0 , . E ; x % ' -` and of five of `# 0 , . E ;`: the settings, the pattern written back and three numbers written, or the refusal's words (18,887 lines) |
| `Patterns` | chosen patterns: the settings and twenty numbers of each kind written |
| `Affixes` | how a prefix and a suffix are written back from a pattern and from a setter, in a localized pattern, after the symbols change; `applyLocalizedPattern` |
| `Setters` | each setter's effect on the others, the pattern and the numbers written; the digit limits of a double (309, 340) and of a `BigDecimal`; equality, a copy, `toString` |
| `Rounding` | the eight modes over doubles (the shortest digits; a tie decided by the double), longs, `BigDecimal`s, `BigInteger`s and the other `Number`s; a number two places past the last kept is zero in every mode |
| `Digits` | the digits of 2,000,000 doubles against the shortest that read back as each: equal but from 2^53 to 2^63 (a whole number's own digits rounded) and a few above |
| `Ties`, `WholeTies` | ties in scientific notation: a whole-number double below 2^63 rounds away from zero in every half mode |
| `Fields` | where a `FieldPosition` says each field begins and ends, by number and by attribute |
| `Parse`, `ParseEdges`, `ParseWhole` | what is read of a text: the class, the index or the error index; grouping, the point, the exponent, the affixes, integers only, a multiplier, a `BigDecimal` |
| `Strict` | strict reading (JDK 23): recorded, not implemented (refused by name) |
| `Symbols`, `Factories`, `Regions`, `Names` | the symbols and the formats of each locale, the currencies of a region, a format's `toString` |
| `Currencies`, `Hashes` | the currency an international symbol sets; which settings each hash code follows (the symbols' moves with the `Currency`'s identity) |
| `Choices`, `ChoicePatterns` | `ChoiceFormat`: patterns, limits written back, choosing, reading, the neighbours of a double, the arrays, equality and the hash code |
| `Messages`, `MessageStyles` | `MessageFormat`'s number and choice types: the styles, the pattern written back, the formats got and set, a choice holding arguments, which styles are trimmed |
