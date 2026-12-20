# The Spring Workers' bytes: probes, tools, held sets and experiments

The item these are of is closed (2026-12-20); they stay for what `.kb/startup-image.md` cites and for
a next measurement of the fold.

Nothing here was read off a JDK's or GraalVM's sources. `probes/PoolNi.java` was run on JDK
25.0.5.1 (`javac` then `java PoolNi`, `outputs/jdk.out`) and as a native image of Oracle
GraalVM `native-image` 25.0.5.1 (`native-image --initialize-at-build-time='PoolNi$AtBuild,PoolNi$Kept'`,
`outputs/native-image.out`), 2026-12-16.

| Probe | Asks | Decided |
| --- | --- | --- |
| `PoolNi` | whether `intern()` of a string made of a literal's text answers the literal, by where the literal's code ran: a class initialized at build time that uses its literal only there, one that keeps its literal in a field, a method no run calls, a method `main` calls first | the image's start-up holds in `String.intern()`'s table only the strings something else holds (`.kb/startup-image.md`, "The table `String.intern()` answers from holds what something else holds") |
| `Refused` (`refused/Holder.java`; `outputs/refused.jdk.out`, JDK 25.0.5.1 alone, 2026-12-16) | the words reflection refuses a member of another package's class with, by its access: methods, fields and constructors of no access modifier (static, final, volatile among them), a private and a protected method | a member of no access modifier is refused "with package access", any other "with modifiers" and its modifiers (`AccessibleObject.checkAccess`) |

The two answer alike but for the literal only a build-time initialization used: a JDK
initializes the class where `main` first touches it, and pools the literal; the image never
runs that code, and a string made of the text interns to itself.

## The tools (2026-12-16)

Read off the module's own diagnostics, not off any JDK's or GraalVM's sources. The Worker is
compiled by the CLI of the pom's `worker` execution with `-Drontolisp.startup-image.fold.stats=true`,
`.fold.reached=reached.txt`, `.fold.edges=edges.txt` and `-Drontolisp.wasm.debug-func-sizes=true`
(its standard error, `build.err`), and once more with `--dump-ir` (`ir.lisp`).

| Script | Reads | Answers |
| --- | --- | --- |
| `tools/dominated.py EDGES BUILD.ERR NAME...` | the calls the fold found, the functions' sizes | what only NAME reaches, held unreached alone and all together: functions and bytes of code |
| `tools/exist.py IR REACHED` | the program the image hands on, the reached functions | the Java structures no instance of which the image holds or reached code makes (`IR.none.txt`, `F` where none of a structure including them either) |
| `tools/keepers.py IR REACHED` | the same, after `exist.py` | the names that still keep each of those: an accessor, a predicate, a maker, and in which function |
| `tools/owned.py IR` | the program dumped (`--dump-ir`) | the places whose line of `%class-members`' text is a library's class's (`IR.owned`), and each table's kind tests of them |
| `tools/arms.py IR OWNED FUNC...` | the same, and `owned.py`'s places | each table's top-level arms split by whether they test those places alone: the characters of each kind |
| `tools/kept_whole.py IR REACHED FUNCSIZES` | the program dumped, the reach, the build log's `[func-size]` lines | the functions the reach calls unreached that the module holds, their code bytes and whether a reached defun's form (code / quoted data), an unreached defun or no form at all names each (`IR.namers.txt`) |

`tools/sexp.py` reads the dumped program, a form at a time.

More of them (2026-12-20):

| Script | Reads | Answers |
| --- | --- | --- |
| `tools/cover.py WASM BUILD.ERR OUT.wasm OUT.names`, then `node tools/cover.mjs DIR OUT.wasm OUT.names REQUESTS ENTERED` (`boot-requests.txt`, `rest-controller-requests.txt`; `@TYPE` before a body of another content type) | a Worker's module (`DIR` holds its `worker.js`) and its `[func-size]` lines | the functions each request enters, by a mark each function's first instructions set in a memory of their own |
| `tools/estimate.py NAMES BASE ENTERED REACHED...` | those names, the base's reached file, the entered functions, others' reached files | the bytes of the functions each reaches no more, and the entered ones it leaves unreached: more than the base's, and it is no bound |
| `tools/lost.py BASE.reached ENTERED.tsv REACHED...` | the same | the entered functions each leaves unreached, by name: a function whose body another's is (merged in the module) is entered by that name and is no loss |
| `tools/records.py BUILD.ERR KIND [NAME] [NTH] [LINES] [WIDTH]` | what `exp-r7.diff` prints | the walks that led to a function's first one, to a call of one held, to a read of a slot of any instance of a class |
| `tools/Decisions.java CONTEXTS NAMES ENTERED [N] [FILTER]` | `exp-r7.diff`'s `.fold.contexts`, and the two above | of each entered function, what its calls of functions no request enters alone lead to: what one decision there would cut |
| `tools/ParameterCheck.java` | -- | a class for `am.ik.rontolisp.eval`, called where `LispEvaluator.checkArity` is: what each Java method is given that is not null or of its parameter's type, to the file `-Dcheck.parameters` names (two package methods of the evaluator hand it the global scope and `structTagsOf`) |

## Measuring a flood

A module moves by much only once every flood into a region is stopped, so: make each link exact by a
switch of `exp-r8.diff`, many variants of the fold over one start-up (`.fold.variants`), with what
the step does not open held; find the set whose reach is the one with the flood held; then build it.
A held set is checked by building it and running the served requests; an unsound switch by the
functions the requests enter that it leaves unreached (`tools/estimate.py`, `tools/lost.py`): more
than the base's, and its count is no bound.

## The held sets

A name a line, for `-Drontolisp.startup-image.fold.held=FILE` (`.fold.held.dead=true` drops their
calls too).

- `held-29.txt`: the hello world's bound (`.kb/startup-image.md`, "The bound held what a run
  enters"); `five.txt` the five of them held while the other 24 are open: the target.
- `boot-held-26.txt`: Boot's functions only the start-up runs, none of which a request of
  `boot-requests.txt` enters (the README's twelve; `.kb/startup-image.md`, "What holds Boot's
  reach").

## The experiments

Measurement switches under `-Drontolisp.startup-image.fold.exp=`, never a build; each diff applies to
the commit it names.

- `exp-r15.diff` (against the code of "And the readers of a class's place", 2026-12-19; letters
  combined, matched as substrings): `E6` / `E7` / `E8` exact uses of `%jdk-methods`; `X11`
  (`.exp-callers=NAME;NAME`, `.exp-callers-max=N`) each call of NAME whose first argument is wide,
  `C1` with it every call; `A1` the `ambient` exceptions and every exception thrown anywhere,
  printed at the end, `A2` the `ambient` left out of every `handler-case` (unsound); `T1` where
  those two become anything or handed out, `T3` the Java stack of the first raise of anything in a
  root; `.exp-thrown=N` the walk's `THROWN`; `T4` the first call of each function whose first
  argument holds the group of the heap's class objects (`.exp-t4=N`); `T5` the first call of each
  function of a package (`.exp-t5-prefix=`) one of whose arguments is anything or handed out; `X30`
  (unsound) the exception `ResponseStatusExceptionResolver.doResolveException` is handed taken as
  any `NoHandlerFoundException` (`.exp-x30=STRUCT`); `X14` a heap table's key answering its value
  alone while reached code removes none; `X15` (unsound) a map's `get`, `getOrDefault` or
  `containsKey` of heap arguments answered by the start-up's interpreter, `X16` its answers
  printed; `P2` the run time's pure string functions evaluated as the text readers are; `X40` `+`
  and `-` of known integers evaluated where no loop of the walk is under way.
- `exp-r7.diff` (against 25a3c0d85, 2026-12-20; `StartupFold`, `StartupImage`, and the lowering's
  marks for `G1`; names parted by commas). **Many variants at once**:
  `.fold.variants=FILE`, a line `TAG switch,switch` each, `.fold.variants.threads=N`: the fold run
  over the one heap once a line, a summary a line on standard error and `TAG.*` beside the file, then
  the JVM ends and makes no module (four at once some two minutes and 20 GB for Boot). Diagnostics:
  `.fold.first=NAME;NAME` (`.fold.first-walks=N`), `.fold.contexts=FILE`, `.fold.class-reads=STRUCT.slot`,
  `.fold.collapsed=STRUCT`. Switches: `H=FILE` held for that variant; `T1` / `T2` / `T3` the declared
  types of strings, classes and interfaces (landed), `K=N` a list of more than N classes left what was
  handed out, `N1` a first parameter left alone; `D1` a walk for data apart; `K1` the walks for what
  has no key keyed by the parameters called on; `S1` a string the start-up computed known by its
  characters; `K2` a walk for each text of a `String` parameter; `X15` as above, unwalked; `X1`
  (unsound) the heap's values of a slot read through a class dropped past what a value keeps, `X1F=FILE`
  of the slots named, `X1N=FILE` of all but those; `X5` (`.fold.exp-apart=STRUCT;STRUCT`,
  `.exp-apart-max=N`) instances kept apart beside what was handed out; `X10` (unsound) the handler's
  bean unwalked; `G1` (with `-Dexp.typed-reads=true -Dexp.typed-lambdas=true`) a value read through a
  type argument told its type; `DG` (`DGN=N`) the heap's instances of a class in a value past what it
  keeps as one group from then on; `OB=N`, `EL=N`, `TX=N`, `PS=N` the limits of a value.
- `exp-r8.diff` (against c2e0e7cee, 2026-12-20; `exp-r7.diff`'s switches but the landed `T1`-`T3`, `K`
  and `N1`, its variants and diagnostics, with `E6`-`E8`, `X14`, `X30` and `P2` of `exp-r15.diff`):
  `OC=FILE` the functions named answered by the start-up's interpreter where every argument is known,
  `OW` those walked all the same, `OU=FILE` answered and never walked (unsound); `KP=FILE` (a line
  `1,2<TAB>NAME`) a function walked for each element of those parameters, `KC` / `KCA` a method of no
  receiver / any for each class object it is given; `CL=N` class objects a value keeps apart; `TH=N`
  classes of exception a walk ends with; `A2` (unsound) the exceptions of the forms run whatever the
  heap holds left out; `L1` `%java-line-numbers` of a known line as a list; `GN` a string an answer
  is known by its characters. What landed of it is `StartupFold.finely`: `X14,OC,OW,KC,CL=128,TH`.
- `without.diff` (against the commit that adds it; no switch): where the walk ends, a line of standard
  error for each parameter one caller tells to be null alone though it is given more
  (`WITHOUT string|class|interface CALLEE N <- CALLER: WHAT`): a `string` line is a hole in the
  walk's model of a built-in's answer, as a copied string's was.
