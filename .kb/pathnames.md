# Pathnames: a distinct VALUE carrying its namestring

**Invariant**: a pathname is an instance of the fixed `LispLayout.PATHNAME` layout (kind
`PATHNAME`, tag `%PATHNAME`, one slot = the namestring); a string is NOT one; the two
spellings are interchangeable as ARGUMENTS to every path-taking operator. `pathnamep` /
`(typep x 'pathname)` answer `T` exactly for the value; `namestring` unwraps it.

## Value model
- The layout is a CONSTANT seeded into `ClosRegistry.layoutsByTag` as a LAYOUT ONLY: no
  `typep` tag table, no `structure-object`/`standard-object` enumeration;
  `(typep #P"x" 'structure-object)` is `NIL`, as in SBCL.
  `LispLayout.SYNONYM_STREAM` is the second value built this way
  (`.kb/read-load-streams.md`) — copy this pattern. Tag is UPPER case.
- Printing is a per-kind arm in the three instance printers (`LispInstance.render`, JVM
  `_instToString`/`_instToDisplayString`, WASM `emitPrintInstance`), NOT a `print-object`
  method: `prin1` writes `#P` + escaped namestring, `princ` the bare namestring (CLHS
  22.1.3.11), and nested elements follow — `(princ (list #P"a b"))` is `(a b)`, which the
  print-object seam cannot give.
- `equal`/`equalp` compare the namestring; `(equal #P"a" "a")` is `NIL`. Compile-path
  runtime `typep` uses one `%typep-tag-table%` entry (`(PATHNAME) %PATHNAME`); `type-of`
  answers `PATHNAME` via a string-compare clause in the prelude defun.

## `#P"..."` and the instance gate
`Token.PathnameOpen` for `#P"`/`#p"`; `LispReader` builds the `LispInstance` directly
(self-evaluating like a folded `#S(...)`). `#PFOO` stays a symbol. Both EMITTED readers
have a `#P` arm (JVM `Object[]{layout, ns}` off the interned `_ly$` field; WASM
`struct.new` over the baked layout address). A runtime `read` can CONSTRUCT an instance, so
`constructsInstance` answers true for `read`/`read-from-string`/`load` heads and a
read-using program is instance-gated; gate off, `%obj-is` compiles to constant nil
(`pathnamep` stays correct) and the readers' `#P` arm signals. A `#P` literal is what
`mayCreateInstances` detects, so it flips the gate itself.

## A type without a name is spelled NUL
`(make-pathname :type "x")` is `<NUL>.x`. `%pathname-join` (Java twin
`PathnameOps.Components.namestring`) is its one writer, `%pathname-split`
(`PathnameOps.components`) its one reader: `pathname-name` answers nil and a merge fills it.
- `.x` cannot spell it: that is the NAME `.x`, and `(equal (make-pathname :type "x") #P".x")` is
  NIL (SBCL too). NUL is the character no host file name holds, so the value stays one flat
  namestring and the layout, the printers, `equal` and every consumer stay as they are.
  Rejected: a split list in the slot, or a second cell -- each of those would have to read it.
- Divergence: SBCL has no namestring for it (`namestring` signals, the printer writes an
  unreadable object); ours writes the NUL. It names no file: `open` / `load` / `truename` /
  `delete-file` / `rename-file` signal the `file-error`, `probe-file`, `file-write-date` and an
  `:if-does-not-exist nil` answer nil (SBCL signals one there too). The JDK refuses such a path
  with an unchecked `InvalidPathException`, taken as "no such file" where a path becomes a `Path`
  (`SourceLoader.hostPath`, `Environment.pathExists`, the JVM's `_load`); pinned by
  `StreamOperandErrorsFixture`.

## Producers wrap, consumers coerce, internals stay strings
Prelude pattern (`LispPreludeLibrary`): every PUBLIC path function coerces through
`namestring`, computes on namestrings, wraps its answer with `(pathname ...)`, or composes it
with `%pathname-join`, the one internal that answers a pathname.
- **A non-designator is one `type-error` everywhere**, the argument its datum, SBCL's
  `(OR STRING PATHNAME SYNONYM-STREAM FILE-STREAM)` its type: `namestring` signals it, the
  interpreter's own operators through `OperandTypeException.notAPathname`, and an eval'd `open` /
  `load` / `file-write-date` in its wrapper (`BuiltinFunctionWrappers.withPathnameChecks`, only with
  `_eval`). Not done: a computed non-designator a compiled call of the three takes (wasm traps, the
  JVM's error has the datum nil) -- the check would be bytes in every program opening a computed path.
- **Trap: that type is a NAME** (`LispMacroExpander.namedOperandType`), not a quoted list: a
  spelled `pathname` is a use of the function `pathname`, splices it, and its `%obj-new` turns the
  instance gate on (a lone `pathname-name` 12,696 -> 13,364 B).
- P1 raw of the lenient unwrap this replaced -> `namestring` everywhere (2026-12-25): a lone
  `pathname-name` 12,696 -> 12,705, name + type + directory 14,184 -> 14,127, `probe-file` 22,822 ->
  22,587, `truename` under a handler 47,187 -> 46,984, a lone `merge-pathnames` 16,580 -> 16,713:
  a `stringp` diamond over a value a pathname can reach does not narrow the local
  (`WasmRefTypeFolder`), so `subseq` keeps its list arm.
- String-typed internals: `%pathname-split`, `%dir-namestring`, `%wild-match`,
  `%wild-captures`, `%wild-component-p`, `%wild-inferiors-at`,
  `%pathname-directory-component`, `%path-dir-parts`, `%wild-dirs`, `%directory-subdirs`,
  `%directory-in`, `%temp-file-name`, `%probe-file`, `%probe-truename`, `%read-link`, `%make-link`, `%real-path`, `%list-directory`, `%delete-file`,
  `%make-directories`, `%rename-file`.
- Consumers unwrap: interpreter built-ins via `PathnameOps.designatorNamestring`; the
  compile paths wrap `open`/`load`/`file-write-date`'s path argument in
  `LispMacroExpander.coercePathArg`, ONLY when the instance gate is on, so an
  instance-free program keeps its bytes.
- Deliberately still namestrings: `asdf:system-source-directory` / `component-pathname` /
  `system-relative-pathname` answers (`.kb/asdf.md`), `ensure-directories-exist`'s value,
  `uiop:with-temporary-file`'s `:pathname` binding. `uiop:native-namestring` =
  `namestring`. `probe-file`'s `BuiltinFunctionWrappers` entry is GONE; the
  prelude defun serves `#'probe-file`.
- `CompileTimePathnameFolder` folds `make-pathname` / `uiop:merge-pathnames*` to a pathname
  literal and records them for the `defparameter` substitution; `LoadInliner` inlines
  `(load #P"x.lisp")`. A `typecase` `pathname` clause is an ordinary `%obj-is` test. The
  transport still REFUSES a pathname response body (`%http-body-string` /
  `LispEvaluator.responseBody`); `lack-app-file` is deferred.

## A file stream is a pathname designator (2026-10-31)
`open` puts the namestring it opened on the stream VALUE (`LispLayout.STREAM_PATH_CELL`, a
reserved cell, nil on every other stream); `pathname` and `namestring` read it
(literal index 4), so every path-taking prelude operator, `truename` / `probe-file` /
`delete-file` included, takes a file stream. On the value, not in a handle-keyed registry:
cl-fad's `with-open-temporary-file` deletes `(pathname s)` AFTER the close, which forgets a
registry entry, and a wasm descriptor is reused by the next `open`.
- Interpreter: `Environment.fileStreamValue` fills it on every open (`:probe` too);
  `PathnameOps.designatorNamestring` reads it, so the `open` built-in takes a stream.
- Compile paths: `LispMacroExpander.recordingStreamPath`, applied by both `Jvm/WasmExprCompiler`
  `open` cases AHEAD of `lowerRuntimeOptions`: one record per source open. It binds the filespec to
  `__open_path`, the namestring of a file stream given as one (ANSI `OPEN.66`); an `open` of
  `__open_path` is a leaf of the options' lowering and comes back unrecorded, so the existence probe and
  every leaf read the namestring. `file-write-date` unwraps its operand itself (`coerceStreamPathArg`:
  a call of `namestring` where the program has it, 39 B less in `hello-ningle` than the inline test).
  `with-open-file` with any option the mode cannot express IS `(open filespec . options)`, and the
  `#'open` wrapper's body is such a call, so neither has a lowering of its own.
- Gate `recordsStreamPaths`: stream values, instances, and (`pathname` / `namestring` /
  `%load-source` spliced, or `pathMayTakeStream`), so a program that cannot ask keeps its bytes.
  **`pathMayTakeStream` is `compiler.FileStreamPaths`**, asked of the program's OWN forms
  (`CompileFrontend.Result`, before the bundled libraries are spliced: scanning those counted
  java.lisp's `%java-file-open` in spring-di, 299 B). Two halves, both needed:
  - an operator that opens a file takes a computed path, or is taken as a value: `open`,
    `with-open-file`, `load`, `file-write-date`, uiop's (`UIOP_OPENERS`), a model or checkpoint reader's;
  - a file stream goes somewhere else than to a stream operator, followed by the NAMES of the variables
    that hold it (`with-open-file`'s, one an `open` is bound or assigned to, a parameter of a function of
    the program called with it). `#'open`, `eval`, a library's function, a value returned: leaves.
  The first half alone charged every program that opens a computed path (+8..43 B, 2027-01-02). A new
  operator that opens its argument, or a new uiop function that only reads a stream, goes into its sets.
- Every bundled library's own `open` takes a path or a string (2026-12-30: java.lisp
  `%java-file-open`, scheme.lisp `open-*-file`, clojure.lisp `%clojure-io-*` and `%clojure-reader`
  behind `streamp`, localtime.lisp `%tz-read-file`; eval-macros' template is quasiquoted data and
  pretty-printer's / starlark's `open` are variables); uiop's, safetensors', gguf's and geom's take what
  the program hands them.
- Size 2027-01-02 (`--optimize=size`, raw / `gzip -9`): a program whose paths are strings is
  sha256-identical, unless it computes an option or calls `#'open` (-7..11 B: the option dispatch rebinds
  no path). Of the 57 size-report rows `zlib` at `--optimize=off`, `hello-ningle` and `httpbin-ningle`
  lost 8 B each, the rest are identical. A stream as `with-open-file`'s path: 9,050 / 4,625.
- `JvmSourceCompilerTest#aStreamCountsAsAPathOnlyWhereOneCanReachAnOperatorThatOpensAFile`, ci-spec
  `open-direction-io-and-if-exists-overwrite`.
- Against SBCL 2.2.9 and its uiop (2027-01-02, closed and open streams, 102 forms): ours answers on all
  four where SBCL signals for `uiop:file-exists-p`, `probe-file*`, `rename-file-overwriting-target`,
  `ensure-pathname`, `ensure-directory-pathname`, and for a stream as `rename-file`'s NEW name (the name
  the stream designates). SBCL's `rename-file` of a stream renames the stream too; ours keeps the name it
  was opened with.
- The value is the namestring `open` opened: as given, merged where the program rebinds
  `*default-pathname-defaults*` ("The default is merged once"). SBCL's default is the working
  directory, so its is always absolute. A string stream designates none and signals, as SBCL's type
  check does.
  Not done: a synonym stream (SBCL's `pathname` takes one).
- Pinned by ci-spec `pathname-of-a-file-stream` and `ClFadE2eTest` (both macros, all four).

## Wild components: `:wild` / `:wild-inferiors`
The flat model renders CL's directory keywords as the text CL prints: `:up`/`:back` ->
`..`, `:wild` -> `*`, `:wild-inferiors` -> `**` (`%pathname-directory-string`, Java twin
`PathnameOps.formatDirectory`); `:wild` is also `:name`/`:type`'s `*`, and a bare
`:directory :wild` is `/**/`.
- **The round trip is the namestring, and it is total** — there is no structured pathname
  at all. Decomposition is the exact INVERSE of construction; only an EXACT `*` is a
  keyword (`"a*"` stays a string, as SBCL).
- **`**/` is ONE matcher token, separator included** — `%wild-inferiors-at` is the single
  spelling, read by `%wild-match` and `%wild-captures` — and through them, per component,
  by `translate-pathname` — so the three cannot disagree. The trailing `/` belongs to the
  token because it matches ZERO levels as well as many; it contributes ONE capture (`""`
  when none).
- Building a wild pathname is filesystem-INDEPENDENT; only `directory`'s WALK touches
  `%list-directory` (`.kb/directory-listing.md`).

## Deliberate lite edges
- A name that holds a dot reads back as name + type when it has no type of its own
  (`(make-pathname :name "a.b")`; SBCL keeps what it was given).
- No `:unspecific`: `make-pathname` takes it as nil. SBCL's `uiop:parse-unix-namestring "z"` marks
  the type so and a merge leaves it out; here the merge fills it from a typed defaults (`d/z.txt`
  for `d/z`: `uiop:merge-pathnames*`, `uiop:ensure-pathname :defaults` over a parsed name). A
  directory for the defaults, `uiop:subpathname`'s case, has nothing to fill.
- `enough-namestring` drops a RELATIVE defaults' directory too (SBCL: an absolute one's only), so
  CLHS's identity with the merge holds for absolute defaults. The ci-spec rows printed below
  `(truename "")` read it on WASM, where that is `./`.

`(eql #P"a" #P"a")` is T on the interpreter, NIL on the compile paths — the pre-existing
instance `eql` split; **do not pin `eql`**. No PATHNAME metaobject: `class-of` falls back,
`find-class 'pathname` is absent, `sxhash` is 0.
`pathname-host`/`-device`/`-version` answer `nil` (SBCL answers `:newest` for VERSION).

## `:case` is the wide form's
A program that hands a component reader or `make-pathname` the key links the `VALUES_SOURCES` form
over `%pathname-case`; any other keeps the one-argument readers and its bytes.
`:common` swaps a component that is all of one case, a directory by its elements, and leaves a
mixed one and a keyword: its own inverse, so `make-pathname` builds from what the readers answer.
It reads the supplied components, not those of `:defaults`. `CompileTimePathnameFolder` declines
any `:case` but `:local`; `pathname-version` takes no key, as in CL.

## Logical pathnames: a recorded host table (2026-10-31)
No logical-pathname VALUE: a namestring is logical when its prefix before the first `:` names
a host in the prelude table `%logical-hosts` (`%logical-host-entry`, `(HOST . translations)`,
HOST upcased). `(setf logical-pathname-translations)` defines a host; reading an undefined one
signals `type-error` (SBCL); `load-logical-pathname-translations` is nil for a defined host and
a `file-error` otherwise (no translations file); `logical-pathname` answers the flat pathname
for a defined host and a `type-error` otherwise. No host is predefined (SBCL has `SYS`).
- `translate-logical-pathname` spells the logical part physically -- downcased (SBCL's
  customary case), `;` -> `/`, a leading `;` and the version dropped -- and each rule's
  from-pattern the same way (a `HOST:` prefix stripped), then translates by the first rule
  `pathname-match-p` accepts, through `translate-pathname`, and translates the answer again.
  No match: `file-error`. Answers pinned against SBCL 2.2.9.
- `pathname-match-p` is component-wise like `translate-pathname`: `*`/`?` per component via
  `%wild-captures`, `**` a run of levels, a missing wildcard component matches anything, `*`
  matches a missing component, absoluteness must agree, and a source with NO directory matches
  a wildcard directory opening with `**` (SBCL's `directory-components-match`).
- LITE: `merge-pathnames` does not know a logical namestring (a relative one would merge under
  a non-empty `*default-pathname-defaults*`; `%defaulted-path`'s logical form merges the physical
  paths); a relative to-pattern stays relative where SBCL makes the answer absolute. cl-fad's load
  defines `TEMPORARY-FILES` (`.kb/asdf.md`).
- **Logical pathnames as files (2026-12-30).** A program that spells
  `logical-pathname-translations` is the only one that can define a host, so only it gets the
  logical forms (`LispPreludeLibrary.LOGICAL_SOURCES`; `Variant.logicalPathnames`): probe-file,
  delete-file, rename-file, directory, ensure-directories-exist, parse-namestring, logical-pathname
  replace their standard form, and the interpreter always runs these (it loads lazily). Helpers
  `%physical-namestring` (translate when the host is defined), `%file-path-namestring` (also
  refuses an exact `*`/`**`/`*.T`/`N.*` component with a file-error carrying the designator) and
  `%logical-pathname-p` are spliced through `referencedBySurfaceForm` and rooted in
  `LibraryDefunPruner.SYNTHESIZED_ENTRIES`; `%PHYSICAL-NAMESTRING` is pulled by the first two.
  Compiled open/load/file-write-date: `LispMacroExpander.LOGICAL_PATHNAMES` (a ThreadLocal set by
  Jvm/WasmLispCompiler from whether the program carries `%LOGICAL-PATHNAME-P`) makes
  `expandOpenFileErrorSignal`, `expandLoadFileErrorSignal`, `existenceProbe` and `typep
  'logical-pathname` (`and (pathname) (%logical-pathname-p x)`) use the helpers; file-write-date's
  `coercePathArgWhenGated` uses `%FILE-PATH-NAMESTRING` when `ctx.functions` has it. The
  interpreter's file builtins call the evaluator's `physicalNamestring` hook (file-write-date goes
  through `%FILE-PATH-NAMESTRING`); open records the logical namestring on the stream, so
  `(logical-pathname s)` and `(pathname s)` answer it. `logical-pathname` takes a file stream and
  answers a pathname argument itself; parse-namestring upcases a logical namestring. The translation chain
  (`%FILE-PATH-NAMESTRING`, `%PHYSICAL-NAMESTRING`, `TRANSLATE-LOGICAL-PATHNAME` ...) stays out
  of programs that neither define a host nor spell a wild path.
  ANSI 2026-12-30 (suite ca06bd9, interpreter / JVM / Preview 1): pathnames 193 -> 198/215 each,
  files 63 -> 76/87 each, streams interp 781 -> 786/802, JVM and Preview 1 780 -> 785/802; nothing
  broke. The harness now copies the sandbox data into the work dir and links `sandbox -> .`
  (`AnsiCompliance`), the layout universe.lsp's `"sandbox/"` translations assume.
- **A wildcard component where one file is named (2026-12-30).** `%file-path-namestring` refuses
  an exact `*`/`**` component (and a name or type of `*`) with the `file-error` of the designator
  as given -- probe-file, truename, ensure-directories-exist, file-write-date. It is used only by
  a program that spells `probe-file`/`ensure-directories-exist`/`file-write-date` AND spells
  `:wild`/`:wild-inferiors`/`wild-pathname-p` or passes a wild literal to one of them
  (`mayHaveWildPathname`); a string literal only counts when it is the argument of one of the
  three, or a dead library string (USOCKET etc. spell `*`) would pull the whole translation chain
  into hello-clack (+3,662 B). Size 2026-12-30 (`--optimize=size`, raw / `gzip -9 -n`):
  byte-identical to 4134aebfed -- spring-di 1,030,554 / 622,706, hello-ningle 495,174 / 250,245,
  hello-clack 146,732 / 81,701, httpbin 72,322 / 37,474. The interpreter's probe-file is always
  the logical form, so it refuses there too. `directory` keeps `%physical-namestring`: its
  argument is a pattern.

## The algebra over the flat namestring
All prelude Lisp, so the four backends run ONE definition each.
- `merge-pathnames` and `make-pathname` fill a missing name and a missing type one at a time, over
  `%pathname-split` / `%pathname-join`; `""` (`z.`) is a type, nil is none. So `rename-file` keeps
  the old type, and a probe under a typed `*default-pathname-defaults*` finds `z.lisp` for `z`.
  ANSI `MERGE-PATHNAMES.2`-`.4`, `.6`, `.7` want a `:newest` version.
  - `--optimize=size` raw / `gzip -9`, a merge of the file part as a whole -> component by component
    (2026-12-25): a lone `merge-pathnames` 9,893 / 4,585 -> 10,537 / 4,859, a lone `pathname-name` and
    `pathname-type` 11,173 / 4,983 -> 7,466 / 3,529, the Worker hello-clack 515,051 / 228,758 ->
    515,138 / 228,744.
- `wild-pathname-p` reads the same `%pathname-split` and wildcards `%wild-match` uses, so
  predicate and matcher cannot disagree. `enough-namestring` is the INVERSE of
  `merge-pathnames` and answers a STRING. `host-namestring` is `""`, written
  `(progn (namestring x) "")` so the designator is still validated.
- `translate-pathname` — a port of SBCL's `translate-component` / `translate-directories`
  over `%pathname-split`, `%path-dir-parts`, `%wild-component-p`, `%wild-match` and
  `%wild-captures` (the CAPTURING twin of `%wild-match`: `:no-match` is the failure answer;
  `*` is tried SHORTEST first). The three namestrings are split into directory list + name +
  type and matched/substituted COMPONENT by component: `*`/`?` never span a `/`, `**`
  consumes a RUN of source directory levels (captured with a trailing `/`, written back
  normalized), and a component's captures feed only that component's TO wildcards. Answers
  are pinned against SBCL 2.6.5. LITE edges (documented on the reference page, not
  signalled): a TO wildcard with no capture left substitutes `""`, adjacent wildcards in one
  component consume one capture apiece, and an unpaired `**` is not checked. The `:no-match`
  answer of `%wild-captures` is the error signal here — keep it.
- `rename-file` — prelude Lisp over `%rename-file`: real on all four backends (both
  WASM backends move through the `path_rename` import, `.todo/257`; a missing source
  answers nil, which the Lisp above raises the `file-error` from).
  Values 2 and 3 are `probe-file` of the file before and after.
- `file-namestring` / `directory-namestring` — one split: `%pathname-split`'s first element
  is a literal PREFIX, so `file-namestring` is `(subseq ns (length it))`, exact
  complements. NOT built from name + `"."` + type: that loses a trailing dot and re-decides
  the dotfile rule.
- **`*default-pathname-defaults*` is a genuine dynamic variable on all four backends**,
  holding `#P""`: `Environment.createGlobal` (proclaimed special) / a `defvar` from
  `LispMacroExpander`'s `PRINTER_MODE_VARS` injection, which runs AFTER
  `mayCreateInstances`, so mentioning it flips the instance gate like a `#P` does.
  `uiop:get-pathname-defaults` reads this special (`.kb/uiop.md`).

### The default is merged once (2027-01-02)
Every operator naming a file acts on its path merged with `*default-pathname-defaults*` (CLHS
19.2.3; answers from SBCL 2.2.9). `%defaulted-path` is the one merge: the designator itself while the
variable holds `#P""` and for a file stream (merged when it was opened), else `merge-pathnames`.
- Interpreter: always (`LispEvaluator.defaultedPath`; `open` through `Environment.setPathDefaulter`).
- Compile paths: only in a program that can give the variable a value -- binds or assigns it, quotes
  its name, or names a uiop operator that binds it (`compiler.PathnameDefaults.rebinds`). Only that
  program holds `%defaulted-path`, and `OpenAdmission.mergesPath` is read off its presence: the
  prelude's operators take the merging form (`LispPreludeLibrary.mergingSource`), `open` / `load` /
  `file-write-date` merge their operand. Every other program keeps its bytes (the 57 size-report rows
  sha256-identical). Not seen: a binding that only text the program evaluates, or a file it loads
  when it runs, holds.
- **`__open_path` is always merged**: an `open` whose filespec it is must not merge. A second merge
  shows only under a RELATIVE default (`sub/sub/f`, SBCL's `rename-file` there; not copied).
- **No merge in another language's file function**: it stands in
  `(let ((*default-pathname-defaults* #P"")) FORM)` (`UnmergedPath`; `java.lisp`, `clojure.lisp`,
  `scheme.lisp`, `localtime.lisp`, and uiop's `%lp-file`, whose name is merged already), which
  `PathnameDefaults.settle` takes out of a program that merges nothing. A new file operation there
  stands in it too, and a pass matching the operator looks through `UnmergedPath.operation`
  (`LoadInliner.loadForm`, `SchemeExitGuardLowering`). Left: Scheme's `file-exists?` is a bare
  `probe-file`, which merges.
- A `file-error` carries the merged path; `load`'s and `ensure-directories-exist`'s the designator as
  given, which the latter also answers.
- `uiop:merge-pathnames*` merges with the variable where its defaults are omitted, and where either
  argument is nil answers the other as it is (SBCL's uiop). A nil is known only when it runs, so the two
  tests cost a program that computes an argument 6..11 B (2027-01-02; 32 B around `uiop:subpathname`);
  a call inside uiop whose arguments cannot be nil is a plain `merge-pathnames`. The folder folds a call
  without defaults only where the program cannot rebind the variable.
- `CompileTimePathnameFolder` bundles a RELATIVE `with-open-file` literal only where the program
  cannot rebind the variable; a top-level literal `load` ignores it (`.kb/load-inliner.md`).
- On WASM without a working directory a truename is relative, so under a relative default what
  `directory` answers merges again: `uiop:delete-directory-tree` signals there (SBCL signals too).
- Size (`--optimize=size`, raw / `gzip -9`): the variable bound around one `with-open-file` 9,659 /
  4,933 -> 17,501 / 9,331 (the same program merging by hand: 16,977 / 9,075), around every operator
  22,476 / 11,006 -> 22,773 / 11,205.

- **`probe-file` answers the truename, as SBCL's does** (2026-10-23): `%probe-truename` is
  `(%probe-file (bare (%real-path ns)))` -- the trailing `/` dropped before the probe, so
  `%probe-file`'s kind answer decides the form: a directory in DIRECTORY form however it is
  spelled (`d`, `d/`, a link to `d` all `d/`), `f/` naming a file `f` (SBCL's answers) --
  and `truename` is `probe-file` plus the `file-error`. A link whose target is missing
  answers ITSELF, its directory resolved (SBCL's fallback when realpath fails); `directory`
  lists a dangling link through the same fallback. On macOS a
  `@TempDir` under `/var` answers `/private/var`, so tests comparing either with a temp path
  -- and `directory`'s answers -- use `toRealPath()`. `uiop:directory-exists-p` /
  `uiop:file-exists-p` split `probe-file`'s answer by its form. **On WASM the walk resolves only what the preopens let the module
  read** -- `%read-link` of a path no preopen covers (`/tmp` under `--dir /tmp`) answers nil,
  an absolute target is refused -- so the answer is always a path the module can open, and no
  mapping back through the preopen table is needed: under `--dir /tmp`,
  `/tmp/f` answers `/tmp/f`; under `--dir /`, `/private/tmp/f`. A relative target that climbs
  out of every preopen resolves to a path no preopen covers, so the probe answers nil -- the
  host would refuse that escape through the link anyway.
- **Callers asking only "is it there" use `%probe-file`, not `probe-file`**: the `open` /
  `load` existence guards (`LispMacroExpander.existenceProbe`, over `coercePathArg`'s unwrap,
  so a guard needs no prelude splice and walks no link) and `%directory-in`'s
  `:resolve-symlinks nil` arm. ci-spec
  `runtime-absolute-path-open-probe-and-load` pins the openable answer rather than its
  host-dependent spelling.
- **`directory` answers truenames, each once** (2026-10-23; `.kb/directory-listing.md`), and
  `:resolve-symlinks nil` keeps the matched spellings; the pathspec's `.`/`..` go by spelling in
  both modes, as SBCL's.
- **The truename family is ABSOLUTE, as SBCL's** (2026-10-23): `%absolute-path` merges with
  `*default-pathname-defaults*` (`merge-pathnames`' default now, CL's) and puts a still-relative
  path below `%host-getcwd`, before `probe-file` / `truename` / `directory` / `uiop:truenamize`
  resolve it. SBCL's own defaults ARE the cwd; ours stay `#P""` and the cwd is added after, so a
  user-bound RELATIVE defaults still ends up absolute (SBCL answers relative there under
  `:resolve-symlinks nil`, with a warning) -- not copied. `%host-getcwd` per backend: the
  interpreter's `SourceLoader.workingDirectory()` (`user.dir` for `fileSystem()`, NIL for an
  in-memory loader, whose paths have nothing to sit below -- `probeFileGoesThroughTheInstalledSourceLoader`),
  the JVM's `user.dir`, and on both WASM backends `_host_getcwd`: **fd 3's preopen name when it is
  absolute, else NIL**. fd 3 is what every relative path resolves against, so its absolute name
  is the one working directory a module can know: the `--native` runner stub names it
  `current_dir()` (`.kb/native-output.md`), and there all four answers equal SBCL's;
  `wasmtime run --dir .` names it `.`, and the answers stay relative (the cwd itself `./`). Not
  done: inventing an absolute path from a preopen that does not name the cwd -- it need not be
  openable. Not absolutized: `ensure-absolute-pathname` / `get-pathname-defaults` /
  `probe-file*`'s parsed answer (rove keys files by the path as given, `.kb/uiop.md`) and
  `file-error-pathname` (as given, or merged as above). ci-spec cases print these answers through
  `(enough-namestring p (truename ""))`, so one expectation holds where they are absolute and
  where they are not, and `JvmDeadMethodEliminationCorpusTest`'s two run directories compare
  equal.
- **WASM `_probe_file` of a preopen root** (fixed 2026-10-23): `_path_dirfd` writes `.` over the
  staged path's last byte when the path names a preopened directory itself; the directory form
  was built from that staging, so `/r/abs54` answered `/r/abs5./`. The probe saves the byte
  before `path_open` and puts it back
  (`absoluteRuntimePathResolvesAgainstThePreopenThatCoversIt`).

## Tests
`LispReaderTest#readPathname*`; `LispEvaluatorTest#pathname*` plus its wild-pathname,
`enoughNamestring`, `namestringHalves`, `translatePathname`, `renameFile` and
`directoryFamilyAnswersPathnames` cases; `LispPreludeLibraryTest` (PathnameOps agreement
pins); `Jvm/WasmLispCompilerTest`'s `pathnameAlgebraOverTheFlatNamestring`,
`wildPathnameComponentsBuildMatchTranslateAndWalk`,
`namestringHalvesNstringCaseAndEnvironmentEnquiry` and twins; the truename/link tree
`truenameResolvesEverySymbolicLinkInThePath` in all three suites (interpreter, JVM, both
WASM; SBCL-checked directory forms, dangling link, `directory` with and without
`:resolve-symlinks`, a `..` after the link `de` -> `d/e` read by spelling in `directory` and
through the link in `truename`, `*default-pathname-defaults*` merged; the interpreter and JVM
twins also pin `(truename "")` = the real `user.dir`), `relativePathClimbsAboveANamedCurrentDirectory`
(WASM under the native stub's preopens: `uiop:getcwd` and absolute truenames); ci-spec
`truename-resolves-symbolic-links` (the same over the staged `e95-links/`),
`file-operators-merge-default-pathname-defaults` (SBCL's answers;
`LispPreludeLibraryTest#thePathMergeIsSplicedOnlyWhereTheProgramCanGiveTheDefaultPathnameAValue`,
`RontoLispCliTest#aCommonLispProgramLoadsFilesOfTheOtherLanguages`),
`pathname-algebra-over-the-flat-namestring` (logical hosts and `pathname-match-p` too, as are
the three `pathnameAlgebraOverTheFlatNamestring` / `translatePathname...` suites, and
`ClFadE2eTest` on all four), `pathname-family-and-broadcast-streams`,
`lite-builtins-residue`, `probe-file-existing-and-missing`,
`directory-listing-and-uiop-walkers`,
`namestring-halves-nstring-case-and-environment-enquiry`, `wild-pathnames`.
