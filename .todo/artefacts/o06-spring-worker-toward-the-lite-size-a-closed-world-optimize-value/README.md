# o06: what the measurements left

`evaluated-calls.diff`: `StartupFold` evaluating a call of constants where the program is
compiled (`evaluated`, `evaluable`, `StartupImage.Run.evaluates`), against dbff83de6. Measured
and not kept (`.kb/startup-image.md`, "Measured, not kept: a call of constants evaluated where
the program is compiled"). Its switches, for measuring only:
`-Drontolisp.startup-image.fold.evaluate=false` (none) or `=immediates` (a string answered as
any string), `.fold.evaluate-only=FILE` (the functions evaluated, a name a line: the kb's
bisections), `.fold.debug-evaluated=NAME` (each call of NAME, and why it was not evaluated),
`.fold.evaluated-shown=N` (with `.fold.stats=true`, the functions evaluated and refused).

`vectors-as-one.diff` (against e4d29a7e4, 2026-12-18): the heap's vectors one slot of a class
holds past what a value keeps as one made container (`vectorsAsOne`, `Ref.ones`,
`Made.stands`, `Made.thru`). Measured and not kept: no module moves (same section).

`nil-receiver.diff` (against 984cae761, 2026-12-18): a Java method is never entered with no
object (`StartupFold.called`: a call whose receiver may be nil raises what `%java-npe` raises,
and the method is walked for the others; `-Drontolisp.startup-image.fold.nil-receiver=true`),
and the body of a function of the Java program no run calls that kept code names a trap
(`StartupImage.fold`, `-Drontolisp.startup-image.fold.trap-unreached=true`). Measured and not
kept: the hello world's module grows; the form kept on 2026-12-19 answers no nil as a
method's receiver and makes a call its receiver's classes refuse one no run makes
(`.kb/startup-image.md`, "No method is entered with nil").

`held-31.txt`: the 31 functions a run of the served requests never enters, a name a line,
sorted, for `-Drontolisp.startup-image.fold.held=FILE` (`.kb/startup-image.md`, "The bound, and
what holds the reach"). The 25 small ones are those the plan's steps 1-3 do not name; step 5
floods with the first twelve of them in this order open.
