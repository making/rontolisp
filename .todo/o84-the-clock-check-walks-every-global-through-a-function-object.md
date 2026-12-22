# The clock check walks every global through a function object's scope

Difficulty: Low

## Why

`StartupImage.ClockCheck.compareClosure` compares what a closure's scope binds
(`Environment.boundNames()`). The scope of a named function the heap holds -- a `defun`'s
object, the last continuation of a compiled regex -- is the global environment, so from the
first such object the walk goes on through EVERY global, each by its name as a step and with
no place:

- A path names a global the value is not under. Measured 2026-12-22 on a program with a
  `static final JsonMapper`: Jackson's calendar is said as
  `tools.jackson.databind.util.StdDateFormat.PATTERN_PLAIN -> Pattern.program -> [0] -> NEXT
  (x10) -> tools.jackson.databind.util.StdDateFormat.CALENDAR -> GregorianCalendar.time`, and
  Spring's `startupDate` under `... -> NEXT (x10) -> RONTOLISP::%JAVA-IDENTITIES -> ...`. The
  warning of a declined image names its differences so.
- An integer global met there before its own root has no place, so one that would be written
  again where an instance starts is a difference: declined, the safe side. Not reproduced: a
  `static final Pattern` ahead of a `static long started` gave `Ordered.started (ms)`
  (2026-12-22), so the heap that reaches the global scope first is still to find.

## Plan

1. Reproduce both: the path of a difference under another global's name, and an integer
   global reached through a function object before its root.
2. Leave the global environment out of a closure's scope (the globals are the walk's own
   roots), or walk it by each global's place. The order of the values the image writes again
   follows the walk: check that the examples' modules stay the same bytes, or record what
   moved.

## Exit

Done when a difference is named by the global that holds it, and a global is compared at its
own place alone.
