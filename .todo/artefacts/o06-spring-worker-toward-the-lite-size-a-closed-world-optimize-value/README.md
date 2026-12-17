# o06: what the measurements of 2026-12-17 left

`handed-or.diff`: `StartupFold` with a value handed out carrying the instances it keeps
apart (`Value.handed` with elements, `handedJoin`), against dd928ceb6, before the heap tables'
unread keys were kept apart. Measured and rejected in this form (`.kb/startup-image.md`,
"Rejected: every instance joined with what was handed out kept apart beside it"). Its
switches, for measuring only: `-Drontolisp.startup-image.fold.lazy=false` joins as before,
`.fold.apart=N` keeps N instances apart one by one and the rest by their class (-1: classes
alone, instances handed out as before), `.fold.apart-classes=N` hands all out past N classes.

`evaluated-calls.diff`: `StartupFold` evaluating a call of constants where the program is
compiled (`evaluated`, `evaluable`, `StartupImage.Run.evaluates`), against dbff83de6. Measured
and not kept (`.kb/startup-image.md`, "Measured, not kept: a call of constants evaluated where
the program is compiled"). Its switches, for measuring only:
`-Drontolisp.startup-image.fold.evaluate=false` (none) or `=immediates` (a string answered as
any string), `.fold.evaluate-only=FILE` (the functions evaluated, a name a line: the kb's
bisections), `.fold.debug-evaluated=NAME` (each call of NAME, and why it was not evaluated),
`.fold.evaluated-shown=N` (with `.fold.stats=true`, the functions evaluated and refused).
