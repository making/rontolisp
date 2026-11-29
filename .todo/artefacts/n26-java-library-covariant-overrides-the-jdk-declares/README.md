CovariantProbe.java (run under JDK 25: `java CovariantProbe.java <library dir>`) lists, per library class,
the public/protected non-static methods `getDeclaredMethods` reports (no bridge, no synthetic) that
override a supertype's method of the same name and parameters with another return type
(CovariantProbe.out: 320 of them, 19 flagged). Programs compiled by the front end showed all
flagged ones compile except `UncheckedIOException.getCause()`; the rest inherit the right type already.
