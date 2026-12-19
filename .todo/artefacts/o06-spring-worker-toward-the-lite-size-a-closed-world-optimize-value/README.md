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

`held-31.txt`: the 31 functions held by hand, a name a line, sorted, for
`-Drontolisp.startup-image.fold.held=FILE` (`.kb/startup-image.md`, "The bound, and what holds
the reach"). Two of them a run enters: `%jdk-methods` and
`ServletRequestHeadersAdapter.getFirst(String)` (same file, "The bound held what a run
enters"); a module built with them held answers no request.

`held-29.txt`: `held-31.txt` without those two, the bound since 2026-12-19: built so, the hello
world answers `/` and `/nope`.

`exp-readers.diff` (against aaaec44f2, 2026-12-19): `exp-uses.diff`'s switches on that tree,
and more under the same property: `X9` the heap's class objects kept apart past `OBJECTS`
(`-Drontolisp.startup-image.fold.exp-classes=N` the most, 4096 by default), `X10` where
`java.lang.Class` instances widen to their class and where a method of `Class` is walked for
what was handed out, `X12` `%java-line-numbers` a reader of `CONSTANT_READERS` answering a
list made at the call, `X14` a heap table's key answering its value alone while reached code
removes none (`REMHASH`, `CLRHASH` write nil); and
`-Drontolisp.startup-image.fold.exp-callers=NAME;NAME` (`.exp-callers-max=N`, 40): each
call of NAME whose first argument is anything, a class or any number, with the caller's walk
and parameters. Measured and not kept (`.kb/startup-image.md`, "The readers are walked for
any class because what reaches them is one"). Its letters are matched as substrings: a new
one is named apart from those (`E1` is in `E10`).

`five.txt`: the five entries of round 12's protocol, held while the other 24 of
`held-29.txt` are open (5,222 functions with exact uses: the target).

`exp-uses.diff` (against 4f77279f7, 2026-12-19): measurement switches in `StartupFold.called`
under `-Drontolisp.startup-image.fold.exp=` (letters combined): `E1` the member readers
(`Method.jdkAll` .. `jdkNamed`) walked for heap class objects alone, `E2` `%jdk-methods`
walked for known uses alone (both unsound), `E6` / `E7` / `E8` each entry's `u` read off a
text the walk knows (`jdkAll` / `linedAll`; `jdkNamed` by the names asked; by its class's
line), `D1` each call of `%jdk-methods` for an unknown use printed with the closure's maker.
Measured and not built (`.kb/startup-image.md`, "The use numbers of `%jdk-methods` read
exactly").
