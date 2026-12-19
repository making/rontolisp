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

`exp-readers.diff` (against aaaec44f2, 2026-12-19): round 12's switches, all of which
`exp-r13.diff` holds too.

`exp-r13.diff` (against aaaec44f2, 2026-12-19, before the assignment refinement landed):
`exp-uses.diff`'s switches on that tree and more under the same property
(`-Drontolisp.startup-image.fold.exp=`, letters combined, matched as substrings: a new one is
named apart from those, `E1` is in `E10`). Of round 12: `X9` the heap's class objects kept
apart past `OBJECTS` (`.exp-classes=N` the most, 4096 by default), `X10` where
`java.lang.Class` instances widen to their class and where a method of `Class` is walked for
what was handed out, `X12` `%java-line-numbers` a reader of `CONSTANT_READERS` answering a
list made at the call, `X14` a heap table's key answering its value alone while reached code
removes none (`REMHASH`, `CLRHASH` write nil), and `.exp-callers=NAME;NAME`
(`.exp-callers-max=N`, 40): each call of NAME whose first argument is anything, a class or
any number, with the caller's walk and parameters. Of round 13: `A1` the `ambient`
exceptions and those thrown anywhere printed at the end, `A2` the `ambient` left out of every
`handler-case` (unsound), `A3` the structures with an instance handed out, and the counts
below, printed at the end; `X15` a map's `get`, `getOrDefault` or `containsKey` of
arguments the heap holds answered by the start-up's interpreter (unsound), `X16` a sample of
the calls it could not answer, `X17` that of `LogFactory.getCachedFactory` alone, `X18` with
a nil loader taken as the application's (unsound); `X19` an assignment refining its local
(the lever landed since, `StartupFold.assignedScope`); `X20` the identity number of a heap
object the start-up numbered (a model of `%java-identity-number`), `X21` `length` of a heap
simple vector, `X22` `+`, `-`, `*`, `rem`, `mod`, `1+`, `1-` of known integers evaluated;
`.exp-per-site=N` (`PER_SITE`); `.exp-trace=NAME` with `.exp-trace-id=ID` or `any` (each
data form a walk of NAME for the heap object of that id evaluates, and its value), and
`.exp-watch=ID;ID;STRUCT` (writes into those elements, and through any instance of the
structure). Measured and not kept (`.kb/startup-image.md`, "The readers are walked for any
class because what reaches them is one" .. "What `process` is handed").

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

`exp-r14.diff` (against 689a812f2, 2026-12-19): `exp-r13.diff`'s switches on that tree (but
`X19`, landed in round 13) and round 14's: `G1` the heap's groups, `X23` `rem` of known
integers, `M1` a structure's constructor written out as a function made where it is called
(the three landed with `X20` and `X21`, unswitched); `G2` a heap vector's elements read at an
index the walk does not know as their group whatever their count; `H1` a hand-out of a join
into a cell no walk read yet deferred to its first read (the direct reads of a cell's value
not flushed: an upper bound, unsound). Its builds differ from the landed code by a few bytes
where nothing is switched (a diagnostic's `describe` runs eagerly and numbers elements):
compare its builds with its own.

`exp-r15.diff` (against the code of round 15's lever, 2026-12-19): under
`-Drontolisp.startup-image.fold.exp=` (letters combined) `E6`/`E7`/`E8` as before; `X11`
(`.exp-callers=NAME;NAME`, `.exp-callers-max=N`) each call of NAME whose first argument is
wide (anything, a class, other, a group), `C1` with it every call; `A1` the `ambient`
exceptions and every exception thrown anywhere printed at the end, `A2` the `ambient` left
out of every `handler-case` (unsound); `T1` where those two become anything or handed out,
`T3` the Java stack of the first raise of anything in a root; `.exp-thrown=N` the walk's
`THROWN`; `T4` the first call of each function whose first argument holds the group of the
heap's class objects, with its caller (`.exp-t4=N`); `T5` the first call of each function
of a package (`.exp-t5-prefix=`, `org.springframework.core.annotation.` by default) one of
whose arguments is anything or handed out; `X30` (unsound) the exception
`ResponseStatusExceptionResolver.doResolveException` is handed taken as any
`NoHandlerFoundException` (`.exp-x30=STRUCT`); `X14` as before; `X15` (unsound) a map's
`get`, `getOrDefault` or `containsKey` of heap arguments answered by the start-up's
interpreter, `X16` its answers printed; `P2` the run time's pure string functions evaluated as
the text readers are; `X40` `+` and `-` of known integers evaluated where no loop of the walk
is under way. Measured and not kept but the readers of a class's place, which landed
(`.kb/startup-image.md`, "What `process` floods through, round 15").
