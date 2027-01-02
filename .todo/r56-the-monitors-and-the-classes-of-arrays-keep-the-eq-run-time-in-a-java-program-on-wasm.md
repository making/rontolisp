# The monitors and the classes of arrays keep the `eq` run time in a Java program on wasm

Difficulty: High

The head of a transport is an `equal` table (`.kb/json.md`), so what makes an `eq` table in the Java programs of
`size-report` and the examples is `%java-monitors` (`java.lisp`, a program that synchronizes) and `%java-array-classes`
(one that widens an array's type). A module with neither holds no run time of tables and has its objects' numbers in the
objects (`.kb/java-frontend.md`, "An object's identity number on wasm").

Measured 2027-01-02, raw B, at `--optimize=size` but where `closed` is said, on a prototype of the head 11 to 35 B
larger than what was built, each table replaced by a list for the size alone:

| program | now | without the monitors' | nor the classes of arrays' |
| --- | --- | --- | --- |
| mustache | 86,233 | 84,652 | 84,575 |
| logging | 112,067 | 110,551 | 105,458 |
| booking | 189,438 | 189,438 | 188,477 |
| hello-mvcfn | 142,079 | 142,079 | 141,267 |
| hello-mvcfn `closed` | 110,619 | 110,619 | 109,505 |

hello-mvcfn-spring grows with the lists, 410,823 / 282,231 -> 419,738 / 286,675: the fold of its start-up
(`.kb/startup-image.md`) answers a look-up in a table and not one in a list.

## Plan

1. The monitors on wasm, whose threads take turns: a monitor nothing holds and nothing waits in can go at its last exit
   (the table keeps 4,096 now), so a list holds the few held at one time. The entry and the exit are hot
   (`.kb/java-frontend.md`, "A monitor lives in a side table keyed by identity"): fuel and CPU of
   `synchronized increment()` under one and four threads, and of a thousand objects locked in turn, before and after.
2. The classes of arrays: how many an application records decides between a list and a place in the array's own cell
   (`TYPE_CELL`; an `int[]` and every packed array has none). An array once recorded is never let go, and recording one
   (`Array.newInstance`, an array widened) takes some 5 us (2027-01-02, the default level).
3. A module whose start-up image holds numbers given keeps `%java-identities` as an `eq` table: with 1 and 2 done it is
   hello-mvcfn-spring's last (the rest-controller and the Boot Worker are not looked at), and the image would write
   the slots instead (`StartupFold.identityNumbers` reads the table). Measure what the fold loses first.
4. `System.identityHashCode` and an `IdentityHashMap` keep the table for the number of a string or a box
   (`JavaIdentitySlots`). Of the programs above mustache's alone asks it, of a `Class` (the library's
   `AccessibleObject`): an argument whose static type is neither one of them nor above one can ask
   `%java-identity-number`. For the rest a number of their content is allowed, the same one on every backend.
5. No program may grow, and the numbers printed and a `HashMap`'s order stay the four backends' one.
