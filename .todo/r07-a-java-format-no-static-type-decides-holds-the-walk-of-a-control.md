# A Java format of a date, of a print stream's own or of a computed width holds the walk of a control

Difficulty: Medium

A format whose control the lowering knows is written in pieces (`JavaFormatPieces`; `.kb/java-frontend.md`, "A format of
a known control is its pieces"), but for `%t`, for the `%s` of what can be a `Formattable`, and where the control is a
library body's parameter. Those hold `%java-format-walk`, and `%t` every branch of `java.util.Conversions`' dates.

Measured 2026-12-31 at `--optimize=size`, raw / gzip -9 B, one format printed (a piece is 4 to 6 KB):

| format | module | the same text written otherwise |
| --- | --- | --- |
| `%tF` of a `LocalDate` | 46,823 / 27,259 | 15,124 / 8,681 (`%04d-%02d-%02d` of its getters) |
| `%tR` of a `LocalTime` | 45,996 / 26,725 | 10,425 / 6,166 (`%02d:%02d`) |
| `%tF %<tT` of a `long` | 40,410 / 24,157 | 36,216 / 20,916 (a `Date` printed) |
| `printf("%d items%n", n)` of a `PrintStream` in a variable | 14,479 / 9,018 | 5,453 / 3,137 (`print` of a concatenation) |
| the same of a `PrintWriter` over a `StringWriter` | 28,879 / 16,460 | 22,060 / 11,887 |
| `"%" + w + "d%n"` of an `int` | 17,489 / 10,946 | |

## Plan

1. `%t` of an argument whose static type is a class of `java.time` is a piece: a composite letter (`R T r D F c`) is its
   letters where it is lowered, each read by the class's own getter, its `Conversions.Moment` left to the walk. Only for
   a format of no locale or one read as English (`readsEnglish`): `localized` depends on `namesConversion('t')`, which a
   piece does not name. A `long`, a `Date` and a `Calendar` are of the host's zone, whose rules are most of their
   module: the walk's branch as it is.

   What a JDK 25 takes of each class, by a program of ours, a refusal naming the first letter it cannot read (in
   parentheses for a composite one):

   | class | takes | refuses |
   | --- | --- | --- |
   | `LocalDate` | `BbhAaCYyjmdeDF` | the rest, `R T c` (`H`), `r` (`I`) |
   | `LocalTime` | `HIklMSLNpRTr` | the rest, `D` (`m`), `F` (`F`), `c` (`a`) |
   | `LocalDateTime` | those of both | `z Z s Q`, `c` (`Z`) |
   | `ZonedDateTime`, `OffsetDateTime` | all | |
   | `OffsetTime` | `LocalTime`'s, `zZ` | the rest, `D` (`m`), `F` (`F`), `c` (`a`) |
   | `Instant` | `LNsQ` | the rest, `R T` (`H`), `r` (`I`), `D` (`m`), `F` (`F`), `c` (`a`) |
   | `YearMonth` | `BbhCYym` | the rest, `R T` (`H`), `r` (`I`), `D F` (`d`), `c` (`a`) |
   | `Year` | `CYy` | the rest, `R T` (`H`), `r` (`I`), `D F` (`m`), `c` (`a`) |
   | `MonthDay` | `Bbhmde` | the rest, `R T` (`H`), `r` (`I`), `D` (`y`), `F` (`F`), `c` (`a`) |

   `Y`, `C`, `y` read the year of the era (`-0044-03-15`: `0045`, `00`, `45`), `F` the year itself with the sign of
   ISO 8601 (`-0044-03-15`, `+12345-12-31`). A width pads the whole of a composite, `T` its capitals.
2. `printf` and `format` of a `PrintStream` or a `PrintWriter` whose static type no class of the program extends, of a
   known control, print the joined pieces and answer the stream.
3. A concatenation of constants and a whole number read as a width or a precision (`"%" + w + "d%n"`, `"%." + p + "f"`)
   is that conversion's piece with a computed width, whatever a JDK refuses of the number (0 is a flag, a negative one
   the flag `-`) raised where it is written.
4. Each held to a JDK in java-spec's `format-renders-the-conversions-programs-write`; no program may grow (spring-di at
   `size`, the Java Workers).
