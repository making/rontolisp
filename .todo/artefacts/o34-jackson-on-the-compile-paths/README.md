# o34: the probes behind what Jackson needed of the library

Each probe ran under JDK 25.0.5.1 (`javac`, then `java`). `outputs/jdk/` is the run with
`-XX:-ShowCodeDetailsInExceptionMessages` (a `NullPointerException` with no helpful text, as
the subset's run time raises one); `outputs/jdk-helpful/` the same probes with the JDK's
default.

| Probe | What it fixes |
| --- | --- |
| `DateFormats.java` | `java.text.DateFormat`: the constants, `format(Object, ..)` of a `Date`, a `Number` and anything else (`Cannot format given Object as a Date`), `parse(String)`'s `ParseException` (`Unparseable date: "x"`, the error index as its offset), `parseObject`, the calendar's zone and leniency, `hashCode` (the number format's), `clone` (a copy of both fields), the setters taking `null` |
| `DateFormatEquals.java`, `DateFormatEqualsOrder.java` | `DateFormat.equals`: the same class, then the calendar's first day of the week, least count of days, leniency and zone, then the number format, in that order (each null refusal names the one asked first) |
| `CalendarLocales.java` | `new GregorianCalendar(Locale)` and `(TimeZone, Locale)`: the week of `WeekFields.of(locale)` in fourteen locales, always a `GregorianCalendar`; a null locale refused before a null zone |
| `DomShapes.java` | `org.w3c.dom.Node` and `Document`: modifiers, superinterfaces, the constants and their values |
| `ValueClasses.java` | the modifiers and annotations of the JDK's own classes behind `List.of`, `Map.of`, `Set.of`, `emptyList`, `unmodifiableList`, `asList`, `keySet` and `values` (the documented deviation: the subset's answer its own declarations') |
| `Cap.java` | an `EnumSet<?>`'s element is an `Enum<?>` to javac (JLS 4.10.5): `constant GREEN` |
