# Probes of `SimpleDateFormat`, `DateFormatSymbols`, `DateFormat`'s factories, a calendar that is not lenient and week dates (JDK 25.0.5.1, 2026-12-25; week dates 2027-01-01)

Written here and run under JDK 25.0.5.1 (`java -Duser.language=en -Duser.country=US
-Duser.timezone=UTC X.java > X.out`). Every behaviour of the library's `SimpleDateFormat`,
`DateFormatSymbols`, of `DateFormat`'s factories and of `GregorianCalendar` where it is not
lenient comes from the classes' documentation (the pattern letters, their presentations, the
quoting, the year of two digits, the three kinds of zone, the week year's definition) or from
one of these outputs; nothing from OpenJDK's source.

| Probe | What it settles |
|---|---|
| `Letters` | what each letter writes one to six times in the five locales at eight instants; the zone letters in six zones; every ASCII character alone as a pattern (which are refused, in which words); quotes; the months and the days of the week in words |
| `CalTrace` | what a format asks of its calendar and tells it: a `GregorianCalendar` noting each call. Writing: `setTimeInMillis`, a `get` per letter, `getWeekYear` for `Y`. Reading: no call until the text is read, then the fields set in the pattern's order and `getTimeInMillis`; `k` and `h` ask `isLenient` and the hour's greatest value; a zone's name read gives the calendar the zone. Not lenient, the calendar's refusal ends the reading. `getDisplayName` and `getDisplayNames` are asked too: the library asks its symbols instead |
| `Parse` | 3,980 readings, leniently and not: the instant or null, the index, the error index. Numbers (spaces and tabs before, a minus, digits of any script, a number past an int or a long), a number another follows at once, the year of two digits, the words (the longest, any case), what stands between the fields, the zones; `parse(String)`'s and `parseObject`'s refusals; a reading from an index |
| `StrictCalendar` | a `GregorianCalendar` that is not lenient: each field alone about the ends of its range (refused outside `getMinimum` .. `getMaximum`, by the field's name), fields that do not agree (`FIELD: set -> computed`, the first by its number), the days 1582 lacks, the offsets, an hour the clock skips; after an instant only the fields the program set are compared; which members refuse and which do not (`getActualMaximum`, `compareTo`, `equals`, `hashCode`), equality and a copy |
| `Members` | the symbols' arrays in the five locales, the styles' patterns, the factories' refusals, a format as made (its calendar, its number format, its century), `hashCode` (the pattern's), `equals` (the pattern, the symbols, the calendar's zone, leniency and week, the number format; not the century), copies of the symbols each way, the symbols set written and read, nulls, `format(Object)`, where a `FieldPosition` says each field stands |
| `Edges` | which characters a field skips (space and tab) and which a pattern's space stands for leniently (the space separators); `u` read (1 to 7 mapped, any other as it is); `H k K h` read leniently and not; the century about its first instant (the fields set again a hundred years on); `toString`; the week year against the fields; the days 1582 lacks by each way of naming a day; the field each letter is for a `FieldPosition` |
| `Edges2` | the week year of every day about the year 1 (no rule before it); the fixed zones' names read in each locale; a field standing twice is set at its last place |
| `Edges3` | which of a pattern's refusals is reported; spaces before a zone (skipped, and `GMT` then a name); a week year read; **the week year is the year but one more where the first week holds days of December and one less where January's days are of a week above the sixth: every day of the years 1 to 9999 in eleven week pairs (40,172,649 days, none differs)** |
| `Edges4` | `k` and `h` at the hour 0; a localized pattern's letters (the symbols' stand for the first nineteen of the pattern's, another is refused with two spaces in the words); nulls given to the symbols; an era and a half of the day past the symbols |
| `Edges5` | a year of two digits after an ambiguous one (each sets the mark anew); the eras in full are read with the locale's own symbols alone; no two of seven locales' number formats are equal, so the locale stands for it; a number format set or changed is not followed where a JDK writes (`2024`, no grouping) |
| `Edges6`, `Edges7` | `GMT` and `UTC` read as names after a space, in a format of each id of the two families and of an offset, in each locale: the root's `GMT` is UTC's name in full, the British one London's; the styles' refusals (the time's first) |
| `Spaces` | every character of the basic plane: the sixteen space separators beside the space stand for a pattern's space and it for them, leniently; a space and a tab are skipped before a number; the digits read are the 370 `Character.digit(c, 10)` answers |
| `Nan` | a JDK's number format also reads `NaN` (as 0), the infinity sign (the greatest int) and an exponent (`1E3` is 1000): not taken, the library reads a minus and digits |
| `Century` | the century a format made now reads a year of two digits in starts where a calendar of now has its year eighty less (the same month, day and hour in three default zones; `add` of eighty years back and the year set agree today) |
| `ZoneWords` | `z` and `zzzz` of java.text against java.time's for the 632 ids, five locales, four instants: the same but the three-letter ids' root `zzzz` (100 of 25,280); the fixed ids' names; a `SimpleTimeZone`'s name is its id's, its offset the zone's (`ZoneNamed` below asks more instants: a region's daylight name is not always its rules', `America/Vancouver` from 2026) |

### Week dates (`setWeekDate`, `getWeeksInWeekYear`, `Y` read)

| Probe | What it settles |
|---|---|
| `WeekDate` | `setWeekDate` by three week pairs: the instants named, the time of day kept, a zone whose clock changes, what was set before; a day of the week outside 1 to 7 refused before anything is read (`invalid dayOfWeek: n`); not lenient, a week the year does not number refused with no message and the calendar left as it was; the weeks of a week year |
| `WeekModel` | a week date is not the three fields set: in the Julian years and about 1582 they name other instants |
| `WeekModel2` | **the day is the first day of the week year's week 1, in the calendar of that day, and then weeks of seven days counted in 32 bits, straight over October 1582; the era is the one the fields as they stand have, read leniently: 1,000,000 random cases in three zones, none differs; the weeks of a week year 196,000 cases, none differs** (before the year 1 by the year of the era: 147,049, none) |
| `WeekPending` | what a week date joins (every other field set stays set, and all are computed before the call returns); `getWeeksInWeekYear` leaves the fields set pending where `getWeekYear` computes them; the era's pending number refused (`Invalid era`); a zone that skips or repeats the local time; 1 less the year of the era in 32 bits |
| `WeekPast` | a week date past the long: not lenient refused with no message from the day after the long's last; the last day itself with a time past it `ERA: 1 -> 0`; lenient the day its first instant wraps to |
| `WeeksAsked` | a calendar asked for the weeks of a date in another year's week refuses a pending day of the week that is none, 0 where none was ever computed; the instant a calendar has set again keeps an offset the program set, another instant or zone does not |
| `WeekYearRead` | what a format tells its calendar of a `Y` (a calendar noting each call): the fields set in the order read, then `setWeekDate` with the week read or 1 and the day read or the calendar's first, where no year was read after the week year; the century of two digits; which readings fail and where, leniently and not |
| `WeekYearEdges` | `u` outside 1 to 7 beside a week year, from -22 to 30 and at the ends of an int: leniently it counts on from the week's Monday; an ambiguous year of two digits moves both years a century |
| `WeekYearBefore` | the week year of a day before the year 1 by the rule of the years after it: the days differing and no rule for them (refused) |
| `CalendarOfFormat` | a format as made leaves its calendar eighty years before now, whatever its pattern |

What the outputs show and the library does not do is refused by name or documented
(`doc/en/java/deviations.md`, "Calendars and time zones"): a region's name in words written or
read, a number format set, `NaN`, the infinity sign and an exponent read
as a number, the calendar's `getDisplayName`, the default zone's names looked at first,
`DateFormat.Field`, the zone strings.

`Edges2`'s first loop also covers 800 days before the year 1 (38 of them differ, by no rule
found): `getWeekYear` of such a date is refused.

## The library beside a JDK, by generated cases

Programs with a generator of their own print a line a case, the same under a JDK and under
the library (2027-01-02: `FormatFuzz` on the four backends, the others as a JVM class; no
line differing but those the library refuses by name, a week year before the year 1).
(`ZoneNamed`: as a JVM class, 54 of its 758 lines differ, which `.kb/java-frontend.md` explains.)
Their outputs are not kept; the digests are of the JDK's (`java -Duser.language=en
-Duser.country=US X.java | sha256sum`, `WeekFuzz` with the argument 200000).

| Program | Cases | sha256 of the output |
|---|---|---|
| `StrictFuzz` | 6,000 calendars that are not lenient, one to five fields set in three zones and two week pairs, after `clear` or an instant: the instant, or the refusal's words (2,538 refused) | `79b209b02b4ad9b932cd7f377336881b196274bf076d0a68161020b3c0a29fe9` |
| `FormatFuzz` | 8,000 patterns of one to six letters' parts, a week year's among them, in five locales and five fixed zones: an instant written, the text read back leniently and not, then cut, changed or lower-cased and read again (74 refused) | `151925654b83d2a92d544dcccf2f6ee596b0e8164a6b35161c7d7bc78a1020fc` |
| `ZoneNamed` | `z` and `zzzz` of the 632 ids of `ZoneIds.txt` (read where it runs) in five locales at 120 instants from 1850 to 2100, each name as it changes by the calendar's `DST_OFFSET`; the names of a `SimpleTimeZone` by its id, its offset and its schedule | `6a55edc32fd2ef9bb31bbaa3ccad45e75b2ebb162d793f3fa69a60aeb66ef793` |
| `WeekFuzz` | 200,000 week dates: named with other fields pending, asked for their weeks, read, leniently and not (52,143 refused) | `904f90e0f2e4e9b99d3bfd6d5e7e87e1831dad1bef14d158636e8022badbae83` |

## Spring's and Jackson's dates over the library

`SpringDates.java` is no probe of a JDK's class: it runs Spring Framework 7.1.0's
`DateFormatter` (a pattern, the styles, the ISO forms, the fallback patterns; not lenient by
default) and Jackson 3.1.8's `ObjectMapper` and `StdDateFormat` over `java.util.Date`.
`SpringDates.out` is the JDK's output (the jars on the class path); with the sources jars on
`--java-source-path` and `--java-parameters` the interpreter, the JVM class, the Preview 1
module (2,528,258 B) and the component print the same lines (2026-12-25).

## A JDK as the harness of the library

The four files (`SimpleDateFormat`, `DateFormatSymbols`, `DateFormat`, `LocaleNames`) compile
as a patch of `java.base` beside stubs of `rontolisp.internal.Locales` and `Support`
(`javac --patch-module java.base=src`, `numbers()` given a body), and every probe runs
against them in seconds (`java --patch-module java.base=classes X.java`). On 2026-12-25 the
outputs differed from the JDK's only by what is refused or documented: `Letters` 50 lines (a
region's name written), `Parse` 40 (a region's name read), `Edges` 12, `Edges2` 8, `Edges6`
48 and `Edges7` 3 (regions and London's British name), `Edges4` 2 (the words of a
`NullPointerException`), `Spaces` 3 (the infinity sign). Two traps of the harness, not of the library: `Support.copy` by a
reflective `Object.clone` recurses into a class's own `clone` (use
`Unsafe.allocateInstance` and copy the fields); `Format.format(Object)` of a patched class
throws `Subclasses should override this method`, a JDK's path for the classes of its own
package.
