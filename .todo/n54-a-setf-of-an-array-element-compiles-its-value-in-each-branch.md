# A `setf` of an array element compiles its value once for each kind of array the place may be

Difficulty: Low

`(setf (aref v i) VALUE)` and `(setf (svref v i) VALUE)` with `v` a variable, in a program
where strings exist, expand to `(if (stringp v) <the schar-set rebuild> (%aset v i VALUE))`
(`LispMacroExpander`, the `AREF`/`SVREF` arm of `setf`): VALUE is compiled in each branch,
evaluated in one. Measured 2026-12-02 (Preview 1, default `--optimize`):
`(setf (svref *v* 0) (list (random 10) (random 20) (random 30) (random 40)))` 7,026 B against
6,470 with the value bound by a `let` first; a vector of 256 lambdas as VALUE made each lambda
four funcIds, the arms of every dispatch ladder (`examples/java/spring-di`'s +65 KB, worked
around in `JavaLowering.sliceSet`). spring-di's program has 143 such sites whose value is a
compound form (`-Drontolisp.debug.dump-program`, `(SETF (AREF |var| ..) (..`).

Plan: an `svref` place names a simple vector, never a string (CLHS `svref`): no string branch.
For `aref`, a VALUE that is no constant or variable is bound once ahead of the dispatch, after
the subscripts (the place's subforms first, CLHS 5.1.1.1). Measure the size corpus and the
Java examples; extend the existing `setf` test of a string place.
