# A `Calendar` given to a Java `%t` is refused

Difficulty: Low

`Formatter`'s Javadoc takes a `Calendar` for `%t`; ours refuses it (measured 2026-12-31, JDK 25 beside the interpreter):

```java
Calendar c = new GregorianCalendar(TimeZone.getTimeZone("GMT+09:00"));
c.setTimeInMillis(1_798_761_599_999L);
String.format(Locale.US, "%tF %<tT.%<tL %<tz %<tZ|%<tc|%<ts", c);
```

A JDK writes `2027-01-01 08:59:59.999 +0900 GMT+09:00|Fri Jan 01 08:59:59 GMT+09:00 2027|1798761599`: the calendar's own
zone, where a `long` and a `Date` are of the host's. Ours throws `IllegalFormatConversionException`
(`F != java.util.GregorianCalendar`).

## Plan

`Conversions.moment` reads one from the calendar's fields, its zone's offset and its zone's name, only in a program that
makes a `Calendar` (as the host's zone goes only where a `long` or a `Date` is given, `convertsIn`), and
`JavaFormatTimes` takes a static type of one as a piece. Held to a JDK in java-spec's
`a-formatter-writes-to-an-appendable-and-a-format-has-every-conversion` and
`a-format-of-a-known-control-is-written-in-pieces`: a zone with daylight saving time, a date before 1582, a null. No
program that makes no `Calendar` may change.
