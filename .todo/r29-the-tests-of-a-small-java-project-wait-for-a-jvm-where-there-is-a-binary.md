# The tests of a small Java project wait for a JVM where there is a binary

Difficulty: Medium

Under `rontolisp.engine=auto` the `test` goal interprets Java tests of few sources (4 MB) in a JVM although the native
binary is there: `CounterTest` takes some 4 s where the binary takes less than one. What spoke for the JVM: a test that
computes for 70 s is 4 to 16 % slower by the binary on 64 processors, not on 4 (`.kb/jvm-export.md`, "The plugin's `test`
goal"). Most tests compute for no second, so the default is the binary (decided 2027-01-01).

## Plan

1. Under `auto`, every Java test run is the binary's where one is there; rove's stay in a JVM. No download is made for a
   run a JVM ends in seconds. `engine=jvm` is the way back, and the manual says for which tests.
2. The download from the `test` goal itself, seen once from a release's asset to the run by it, and a second build that
   finds it. Offline and without an asset: the JVM.
3. `doc/{en,ja}/guides/java-interop.md` says a call of `Math.max` fails in the native binary; it was seen to work
   (2027-01-01). Try what the page says of the binary, and correct it.
