# o06: what the measurements left

`evaluated-calls.diff`: `StartupFold` evaluating a call of constants where the program is
compiled (`evaluated`, `evaluable`, `StartupImage.Run.evaluates`), against dbff83de6. Measured
and not kept (`.kb/startup-image.md`, "Measured, not kept: a call of constants evaluated where
the program is compiled"). Its switches, for measuring only:
`-Drontolisp.startup-image.fold.evaluate=false` (none) or `=immediates` (a string answered as
any string), `.fold.evaluate-only=FILE` (the functions evaluated, a name a line: the kb's
bisections), `.fold.debug-evaluated=NAME` (each call of NAME, and why it was not evaluated),
`.fold.evaluated-shown=N` (with `.fold.stats=true`, the functions evaluated and refused).

`overflow-walk.diff` (against e4d29a7e4, 2026-12-18): the containers past a function's walks
walked apart from its wild walk (`StartupFold.overflow`), with the
`StartupImageTest#theHeapAStartUpLeftIsMadeAgainFromTheImage` case pinning it (`Hidden.secret()`
dropped: fails without the lever). Measured and not kept: `mvcfn` +40 B
(`.kb/startup-image.md`, "What floods is the walk past a function's walks").

`vectors-as-one.diff` (against e4d29a7e4, 2026-12-18): the heap's vectors one slot of a class
holds past what a value keeps as one made container (`vectorsAsOne`, `Ref.ones`,
`Made.stands`, `Made.thru`). Measured and not kept: no module moves (same section).
