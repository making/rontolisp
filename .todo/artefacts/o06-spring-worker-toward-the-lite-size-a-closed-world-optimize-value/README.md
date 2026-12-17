# o06: what the measurements of 2026-12-17 left

`handed-or.diff`: `StartupFold` and `StartupImageTest`, against the tree of the commit that
added it, with three levers that together stop `canLoad` and `doWithAnnotations`
(`.kb/startup-image.md`, "Measured 2026-12-17, not kept yet"): any instance of a class kept
apart beside what was handed out (`Value.handedOr`, `handedJoin`, `apart`; a container handed
out handing out what is put in it, `writeMade`), the place summary (`Ctx.WILD`, `toPlace`,
`partOf`), and `ARRAY-ELEMENT-TYPE` a reader. The test's three probes (`typed`, `pinned`,
`spread`) each fail without their lever. Not kept: `rest-controller` grows with the place
summary alone, `mvcfn` with `ARRAY-ELEMENT-TYPE` alone.

`evaluated-calls.diff`: `StartupFold` evaluating a call of constants where the program is
compiled (`evaluated`, `evaluable`, `StartupImage.Run.evaluates`), against dbff83de6. Measured
and not kept (`.kb/startup-image.md`, "Measured, not kept: a call of constants evaluated where
the program is compiled"). Its switches, for measuring only:
`-Drontolisp.startup-image.fold.evaluate=false` (none) or `=immediates` (a string answered as
any string), `.fold.evaluate-only=FILE` (the functions evaluated, a name a line: the kb's
bisections), `.fold.debug-evaluated=NAME` (each call of NAME, and why it was not evaluated),
`.fold.evaluated-shown=N` (with `.fold.stats=true`, the functions evaluated and refused).
