# Group failure descriptions of a program's own AssertJ (r25)

Measured 2026-12-31 (JDK 25, AssertJ 3.27.7, opentest4j 1.3.0).

## Source of the behaviour

- `org.assertj.core.error.GroupTypeDescription.getGroupTypeDescription(Class)` (AssertJ
  3.27.7 sources jar, `org/assertj/core/error/GroupTypeDescription.java`, lines 57-68)
  reads `Thread.currentThread().getStackTrace()[5]` (constant
  `SPLITERATORS_CLASS_STACK_TRACE_NUM = 5`) before choosing the group name from the
  class: `"spliterator characteristics"` when that frame's class contains
  `Spliterators`, else `"map"` -> `"map entries"`, an array -> `clazz.getSimpleName()` /
  component `"(s)"`, else `clazz.getSimpleName()` / `"element(s)"`.
- Only `ShouldContain.shouldContain(Class,..)` and
  `ShouldContainOnly.shouldContainOnly(Object,..)` call it (grep of the sources jar:
  these two factories are the only callers). They produce the failures of `contains`,
  `containsAll`, `containsOnly` on iterables, arrays, maps and optionals.

## JDK oracle (`GroupChecks.java`, `jdk-group-checks.txt`)

Running the checks on JDK 25 with AssertJ 3.27.7 on the class path gives the messages
for each check; the ones whose text starts `Expecting element(s):` / `Expecting map:` /
`Expecting int[]:` / `Expecting String[]:` (and `Expecting List12:` / `Expecting
ArrayList:`) are the ones `GroupTypeDescription` describes. The others
(`containsAnyOf`, `containsExactly`, `containsExactlyInAnyOrder`, `containsSequence`,
`containsSubsequence`, `allMatch`, `anyMatch`, `noneMatch`, `containsOnlyKeys`,
`Optional.contains`) use other error factories and do not read a frame.

## rontolisp before (hard own AssertJ, `--assertj-from-source-path`, no soft assertions)

`Thread.currentThread().getStackTrace()` lowered to the reference `Thread.getStackTrace`,
which answers an empty array; `GroupTypeDescription` read index 5 of it and the check
threw `ArrayIndexOutOfBoundsException` instead of AssertJ's message (`.kb/java-frontend.md`,
"A project's own AssertJ, as its choice", "Differences kept"). The soft-assertion case
worked because r19 rewrote the call to `rontolisp.internal.Where.stack()` (six
`Thread.getStackTrace` frames) only where `softProxies`.

## rontolisp probe (package p, class GroupTest; `rontolisp test --assertj-from-source-path`)

- `rontolisp-before.txt`: 12 tests, 4 failures, 8 errors; the eight errors are
  `java.lang.ArrayIndexOutOfBoundsException: Index 5 out of bounds for length 0` for
  `contains`, `containsAll`, `containsOnly` on a list, an `int[]`, a `String[]` and a map;
  `containsExactly`, `containsExactlyInAnyOrder` and `allMatch` fail with AssertJ's message.
- `rontolisp-after.txt` after `JavaLowering` rewrites `Thread.getStackTrace()` to
  `Where.stack()` wherever `softProxies || ownAssertj`: 12 failures, no errors; every group
  message is AssertJ's. `jdk-own-group.txt` is the same probe on JDK 25; the only
  differences are the subset's list class name (`ListN` where a JDK has `List12`).
- `OwnTest-extended.java.txt` is the extended `a-project-s-own-assertj-from-its-sources-jar`
  case's source (`g01`..`g12` added to it and to `z0classes`); its expected stdout is the
  JDK 25 run through `JavaTestOracle`.
- The extended case's iterable group checks use `new ArrayList<>(List.of(1, 2))`: the
  subset's `List.of` class is `ListN` where a JDK's is `List12` (already a kept difference
  of representation, `.kb/java-frontend.md` "Soft assertions"), so `List.of` would print
  `Expecting ListN:` against the oracle's `Expecting List12:`. `OwnTest-jdk-stdout.txt` is
  the expected output of the extended case, generated with `JavaTestOracle`.
