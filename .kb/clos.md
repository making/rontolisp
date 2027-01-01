# CLOS static subset — defclass / defgeneric / defmethod / make-instance / slot-value

User docs: `doc/en/reference/special-forms/{defclass,defgeneric,defmethod}.md`,
`doc/en/reference/macros/{make-instance,slot-value}.md`.

Everything expands to plain defuns via `LispMacroExpander` (no backend codegen).
`ClosRegistry` holds classes, generics and `slotPositions` (`-1` when unrelated classes disagree
— `slot-value` then errors "use the accessor"). One per evaluator (`LispEvaluator.closRegistry`)
and per compilation (`Jvm/WasmLispCompiler.Ctx`).

## `expandDefclass` / `registerDefgeneric` / `expandDefmethod`
- A `:reader`/`:accessor` is a synthesized METHOD, not a defun: several classes may declare one
  reader name over DIFFERENT slot positions, and a user `defmethod` must merge, not shadow. The
  write half is a `%setf-<name>` writer GENERIC (new value first) under `SETF_FUNCTION_MARKER`.
- An instance is `(%obj-new '%class-<name> v...)` (`.kb/instance-syntax.md`), NOT a list.
  Layout = superclass slots + own slots, so single inheritance keeps indexes stable.
- A position-ambiguous `slot-value`/`with-slots` name falls back to the reader generic.
- `call-next-method` / `next-method-p` are rewritten away (`rewriteNextMethod`, matched by
  package-stripped name, NOT in `CL_SYMBOLS`) before any backend sees them, including
  `#'call-next-method` and `#'next-method-p` as values.
- Re-evaluating a `defgeneric` removes its inline `:method`s first (`GenericInfo.inlineMethodKeys`,
  CLHS defgeneric).
- A method's body stands in a block of the generic's name, one of a `(setf place)` in a block of the
  place's. ci-spec `clos-setf-methods-and-setf-generic`.

## Lambda-list congruence (CLHS 7.6.4)
`ClosRegistry.LambdaListShape`; `incongruenceWith` answers SBCL's sentence or null.
- **The refusal is the EXPANSION** (`programErrorForm`): a `program-error` where the form runs on
  all four backends, plus the static-program-error compile warning; a later call dispatches over
  what was added. `registerDefgeneric` judges counts and `&rest`/`&key` only (SBCL accepts
  `(defgeneric g (a &key x))` over a method `(a &key y)`).
- Checked against the lambda list AS WRITTEN, before the `&allow-other-keys` append and the
  `%method-args` injection.
- `UserMacroExpander.replayDefinition` swallows that program-error at macro time: the compiled
  program signals it at the same form.
- A `defmethod` under a top-level `let` is expanded in place on the compile paths, so a handler
  sees the refusal everywhere -- what the pins use.
- **`add-method` is judged at run time** (`%gf-check-congruent`, `generic-functions.lisp`), against the
  lambda list of the last `defgeneric` (`%gf-static-lambda-list`, `%gf-declarations%`), never the one the
  metaobject was made with: a `defgeneric` of a declared class adds its inline methods with `add-method`,
  so a second one with another lambda list was refused (`defgeneric.30`). A generic without one has a
  method's, whose keywords are not its own. Read under `#+rontolisp-adds-methods`
  (`GenericFunctions.METHOD_ADDERS`: the program names `add-method` or `ensure-method`): 91,463 -> 92,256
  raw, 52,668 -> 53,017 gzip under `--optimize=size`; without the gate every program of the protocol grew
  by 860. ci-spec `generic-function-protocol` (`gfp-keyed`, `gfp-rekeyed`).
- **Compile-path residual**: a second `defgeneric` changing the required count (legal once its old
  methods are gone) is a compile-time `UnsupportedOperationException` -- one dispatcher per generic.
- Deviation: SBCL signals a plain `error` when the required count differs from a generic that HAS
  methods; rontolisp signals `program-error` throughout. Against SBCL 2.2.9 over 30 `defmethod` and
  8 `defgeneric` shapes, refused/added agree on every one, all four backends byte-identical.
- Blast radius (static scan of `src/main/resources`, `src/test/resources`, `examples/`,
  `ci-spec.yaml`, doc fences and the local Quicklisp cache, 1356 files): no violation outside the pins.

## A forward-referenced superclass
`(defclass a (b) ...)` before `b` exists (ANSI allows it; cxml's `xmlns-normalizer`).
`ClosRegistry.ForwardClass` is what waits.
- An unregistered superclass name becomes a waiting class (`(defclass b () ())`, `named`, no form),
  so `find-class`, `defmethod`, `subtypep`, `typep` have a class to read. Subclasses of a waiting
  class wait too.
- **A waiting class emits** (`waitingClassForms`) only its unfinalized flag, its class-allocated
  cells and a refusing constructor. No accessors, no metaclass driver: an accessor would bake an
  index the layout does not have yet. No `registerSlotPosition` (it would mark the name ambiguous).
- **Finalizing** (`ClosRegistry.nextFinalizableClass`) re-expands the stored form as a
  redefinition; `finalizedClassForms` drops every generated method a primary method defined since
  has the key of (`noteMethodOnWaitingClass`; SBCL: the user method wins). The interpreter
  finalizes from `evalDefclass` in `waitingClassEnvs`; the compile walk from `addExpandedClass`.
- **The refusal is at the allocation seam**: only a class that ever waited tests its flag, so every
  other program is byte-identical. `unfinalizedClassMessage` differs from SBCL's text; the ci-spec
  pins `:refused`. An `&key` default runs before the refusal.
- **Refused at the form**: self as superclass, a cycle through a waiting class, a `defstruct` or
  built-in type name (SBCL's `INVALID-SUPERCLASS`); on the compile paths that fails the compile.
  `define-condition` keeps refusing an unknown first parent (SBCL: `Class not yet defined`).
- **Never defined**: a counted `%compile-warning` at its defclass
  (`warnAboutNeverDefinedSuperclasses`), and a class that refuses instances.
- Residuals (all in the window before the last superclass): `find-class` answers a
  `standard-class`, not `forward-referenced-class`, and `finalized-p` says `t`; a reader is not yet
  `fboundp` on the interpreter; a `find-class` object taken in the window is not `eq` to the
  finalized class; a `:metaclass` class that waited is not widened
  (`widenedMetaclassDefclassOrNull`); an `(setf find-class)` alias does not stand in for the name.
- Pinned by ci-spec `defclass-of-a-forward-referenced-superclass` (agrees with SBCL 2.2.9),
  `LispEvaluatorTest.aForwardReferenceCannotCloseACycleOrNameANonClass` and
  `RontoLispCliStreamsTest.aReferenceToAnUndefinedFunctionWarnsAtTheReferenceOnEveryBackend`.

## A class defined below the top level (compile paths, since 2026-11-07)
snooze's `define-content` / `defroute` and contextl's `test/layer-gc.lisp` (layer classes in a
`(loop repeat 2 do ...)`).
- **The decision: hoist, not a run-time `ensure-class`.** Such a form's name, superclasses, slots
  and options are literal, so the static tables (layout, tag, ancestors, dispatch,
  `%class-meta-table%`, `--optimize`'s narrowing) hold it as for a top-level class; only WHEN it
  runs is dynamic. A run-time path would be a second object system for definitions with no
  computed part. "Classes made at run time" stays the path for computed ones.
- `NestedClassDefinitions.split`, first in `expandTopLevelDefinitions`, hoists the definition and
  leaves a `(%nested-class-defined ID)` marker, where `placeClassDefinitionRuns` puts what the
  definition does as it runs.
- **Pending until it runs**: such a class starts as a forgotten name of the public `find-class`
  (`%find-class-overrides%`, "Setf methods and class-name aliases"); each of its definitions ends
  that where it runs (`classDefinedForms`), so snooze's `unless` runs its branch once. `class-of`,
  `typep`, `subtypep`, `make-instance` and dispatch answer the static class from the start.
- **Capture goes through a cell**: initforms and default initargs are inlined into top-level
  constructors and call sites, so one mentioning a name a surrounding form binds (a variable, an
  `flet` function; every symbol of a binding form's part counts, which at worst makes a cell for
  nothing) becomes `(funcall %NESTED-FORM-n%)`, and `(setq %NESTED-FORM-n% (lambda () ...))` stays
  where the definition stood, so each run of it rebinds what later instances read. The same holds
  for a `:report` and for a structure's initforms, `:include` overrides, constructor defaults
  (handed the parameters ahead of them) and print function (`LaterForms`). A class-allocated slot's
  cell starts unbound and is filled by the first run. The interpreter closes the same forms over
  the definition's environment (`LispEvaluator.closedOver`); without that a default initarg, a
  `:report` and `shared-initialize` read the global environment. The metaobjects answer the form as
  written (`ClosRegistry.writtenForm`).
- **Methods and generics below any top-level form** take the closure-over-let path ("Where each
  path hooks in"). A computed `eql` specializer's cell is assigned where the method is defined
  (`splitNestedMethodExpansion`): hoisted, contextl's `(eql (find-layer-class 'bar))` ran before
  `bar` existed.
- **A nested `:metaclass` defclass is widened** like a top-level one
  (`replayNestedMetaclassDefclasses`, `widenMetaclassDefclasses`): a user file's top-level forms are
  not replayed whole, so the definition alone is.
- **Combined dispatch while a nested method is undefined**: the static branch skips every method it
  combines with an unassigned nested one (`nestedBranchGuard`). Where a run-time arm exists, calls
  take the run-time combination instead (`dynamicArmTests`), leaving out that method alone:
  layer-gc's `adjoin-layer` needs its `:after` before the loop reaches its `:before`.
- Residuals: class-allocated cells are initialized at the hoisted position, once, even where the
  branch never runs; a class only a false branch defines still has its static class;
  `class-direct-subclasses` lists a pending class; instance tracking of a redefined `:metaclass`
  class ("Instance updating of a `:metaclass` class") ends at the first run of a last definition that
  stands in a loop.
- snooze's `defroute` and contextl's `layer-gc.lisp` agree with SBCL 2.2.9 on all four backends
  (`ContextlE2eTest`). Pinned by ci-spec `classes-and-methods-defined-below-the-top-level`.

## `generateDispatcher(name, registry[, builtinFallback])`
ONE dispatcher defun per generic: a nested-if chain, most specific first. An ordinary defun, so
`#'name`/`funcall`/`mapcar` work with no `BuiltinFunctionWrappers` entry.
- An optimizing compile passes a `DispatchNarrower` (`compiler/GenericDispatchNarrowing`,
  `.kb/optimize-dead-code-elimination.md`); otherwise the dispatcher is byte-identical.
- `specializerRank`, leftmost-first: eql, classes by descending ancestor-set size, built-in types,
  default; stable within a rank. **`package` ranks ahead of `keyword` and `symbol`** because a
  package IS a keyword in this value model (`.kb/symbol-runtime-api.md`); misordered, rove's
  `find-suite` recurses forever.
- **A built-in type ranks below every type `builtInTypeHasAncestor` puts above it** (the subtypep
  lattice plus `SPECIALIZER_PARENTS`), which is SBCL's class precedence list for every numeric, array
  and sequence class. Equal ranks made the definition order decide, and a name the lattice collapses
  (`double-float` is `float` there) had no next method. Two types that overlap here but are disjoint
  classes in CL have a rank order and NO edge, so neither runs as the other's next: `single-float` /
  `double-float` (subsets), `fixnum` / `bignum` (both test `integerp`), `simple-string` /
  `base-string`. Residual: `fixnum` ranks first, so a bignum takes a `fixnum` method over a `bignum`
  one. ci-spec `clos-defmethod-type-specializers-of-one-value`,
  `LispEvaluatorTest#evalTypeSpecializersThatNameNoClassRankByTheirTypes`.
- **The TYPE specializers `defmethod` accepts (`isSupportedTypeSpecializer`) and the types
  `makeTypeTest` builds are ONE definition, not two lists that drift.** Symbol eql specializers
  compare with `equal` (content-safe on WASM).
- A variadic generic's dispatcher forwards via `apply`, which hits the compile backends' ALIGNED
  fast path (`Jvm/WasmApplyCompiler`, ~80-300 B saved each).
- The last resort is ONE call of the shared `%no-applicable-method` defun with the message as a
  literal argument; inlining the error tail cost over a KB EACH across a library's accessors. The
  dispatcher AST is therefore ONE shape everywhere, which `ShadowedBuiltins`' structural
  dead-dispatcher comparison relies on. It must be appended before the format-renderer scan.
- An `(eql form)` form is EVALUATED at method definition (CLHS 7.6.2). A bare symbol is a constant
  (`ClosRegistry.registerConstant`, definition order) or else a variable (every bare name in the
  cached Quicklisp systems is one; SBCL signals `unbound-variable` otherwise); a keyword stays
  literal. `(eql (find-class 'c))` stays the form: find-class is memoized, so per-call evaluation
  compares against the definition-time object. The reader's `t` names the class T.
- **Any other `(eql form)` is evaluated ONCE, where the method is defined**, into a per-generic
  cell (`GenericInfo.eqlSpecializerCell`, one per form TEXT so a same-form redefinition keeps its
  key; `withEqlCellAssignments`). The compile paths initialize the cell to a fresh cons no argument
  is `eql` to, matching the interpreter before the defmethod runs. ci-spec
  `clos-defmethod-eql-specializer-over-a-constant`.
- **Metaclass specializers**: `class` / `standard-class` / `built-in-class` are CLASS specializers
  (`ensureMopClassesSeededFor`); `structure-class` is a TYPE specializer with the empty test. A
  class OBJECT in specializer position (serapeum's `#.(class-of ...)`) is read as its name
  (`classMetaobjectName`). ci-spec: `clos-slot-options-and-metaobject-types`.

### The two dispatch bodies
- `simpleDispatchBody` when the generic has NO qualifier and NO `call-next-method`; otherwise
  `combinedDispatchBody`, one branch per distinct specializer, filtered by `appliesToBranch`.
  A built-in type method applies to a branch below it in `SUBTYPEP_PARENTS` (`REAL` ranks ahead of
  `NUMBER` for `call-next-method` from `integer`) and to an `eql` branch whose literal is of the type
  (`eqlLiteralHasType`, which must answer as the type's own dispatch test does). ci-spec
  `clos-defgeneric-defmethod-eql-dispatch`. A class branch takes the methods on the built-in types its
  instances are of (`classHasBuiltInType`): `stream` for a Gray stream class, `function` for a
  funcallable one; without it the class method hid them, `:before` included.
- **Plus one branch per position-wise MEET of two INCOMPARABLE specializer vectors**
  (`addMeetBranches`/`specializerMeet`): one branch per method suffices only while the vectors form
  a chain, because `appliesToBranch` is a SUBSET test. Two built-in types meet too: `symbol` and
  `list`/`sequence` in `null`, `array` and `sequence` in `vector`, the standard's only classes with
  two superclasses, and `simple-array` with each sequence type (`SIMPLE_VECTORS`, a branch no type
  name spells). Quadratic over compatible AND incomparable
  pairs only, so a generic with none is byte-identical. **Trigger**: the JVM 64 KB method ceiling
  (`.kb/jvm-method-size-limits.md`) if a library ever has many incomparable methods.
- The primary chain's values are kept by a `multiple-value-prog1` (a `let` dropped secondary values
  under an `:after`; contextl's `(values context cacheablep)`). `buildNextChain` builds nested
  lambda literals with NO free-variable capture.

### The interpreter's chain memo (`DispatchChain`, since 2026-11-05)
Walking a dispatcher's chain one test per branch was 74% of coalton's `library/math/num.lisp` time
(fset's `compare` has ~350 branches; 11 minutes, 2 with the memo).
- `DispatchChain` is a `LispCons` subclass (like `LocatedCons`), so every walker still sees the
  chain; a pass that rebuilds the form only loses the speed. The compile paths never see one.
- Keyed by argument SHAPES (instance layout, keyword or other symbol, else Java class). Tests no
  shape decides (an `eql` test, a nested method's guard, `package`'s `find-package`, array rank)
  stay per-call, in chain order. Tests have no effect, so dropping one that cannot hold is
  unobservable.
- Under the generic-function protocol or classes made at run time the chain sits inside the dynamic
  arm's `let`s; the memo must reach under it (without, an integer `compare` went 5 -> 200 us).
- A dispatcher generated again is a new chain with an empty table: nothing is invalidated.
- Pinned by `DispatchChainTest` and `LispEvaluatorTest.aGenericAnswersEachCallByItsArguments`.

## Method definitions take effect in program order
`macro/MethodGenerations`. A dispatcher is generated after the whole walk, so without this a
compiled program answered every call with its LAST method table (a call before a `defmethod` saw
that method; a redefined method's first body never ran). The interpreter regenerates at each form.
- **A generation** (`ClosRegistry.MethodGeneration`) is an earlier table a call can observe. Its
  flag is a hoisted `defvar` set right ahead of the defining form, so that form's value stays the
  top level's. Flags are set in program order: "state k or later" is one read of flag k-1.
- **One chain over every table** (`macro/DispatchBranches`): each table's chain is built as
  without generations, then merged: each distinct branch once, guarded by the states whose table
  has it, its value switched by state only where effective methods differ. Why not one
  `dispatchBody` per generation: fset's `compare` (40 generations of up to 426 methods) was a 5.5 MB
  defun (915,783 nodes) past the JVM method limit; merged it is 47,262 nodes, the wasm program
  14.9 -> 5.6 MB. Its JVM compile also needs the outliner's binding-value and `list` cuts
  (`.kb/hot-path-method-size.md`). Residual: two tables ordering two branches apart get the last
  table's order, which can matter only between branches of one rank.
- **`compute-applicable-methods` answers the table of its time** (`staticMethodsForm`).
- **A `defgeneric` giving another number of required parameters** (`ClosRegistry.ArityChange`): the
  dispatcher takes the new list, unless a generation keeps an earlier table -- one dispatcher has one
  lambda list, so the build is refused at that form
  (`JvmLispCompilerTest#compileRefusesRedefiningACalledGenericWithADifferentRequiredCount`).
  Residual: a call of the first definition inside the one top-level form that redefines it, or
  before a function that does is called, is a warned call-time `program-error`.
- **The log**: every table write records a `MethodChange` (`ClosRegistry.changeMethod`, a removal
  by a second `defgeneric` included) at `definitionPosition`; `methodsBefore(p)` replays it. A
  redefinition mints a new `%g--mN`, so the old body stays callable.
- **A system default is no definition** (`putSystemDefault`): it is in every table. A program's own
  default primary on a system generic with no synthesized one is visible from the start (residual).
- **Which changes split** (`generationsOf`; every other generic stays byte-identical): a running
  form must be able to reach the generic since the last split, and the method must be able to apply
  to that call (`cannotApplyBefore`, `ClosRegistry.typeFirstDefined`), which keeps the usual
  class-then-methods-then-use shape in one table.
- **The reach is by mention**, on package-less names, plus `IMPLICIT_CALLS` for operators lowered
  later. A form reaching `funcall`/`apply`/`mapcar`/... counts for every generic an earlier form
  mentioned. Wider than the truth costs a generation and, for an instance made before its `defclass`
  form, a method: that instance meets the earliest table. The compile path's ASDF registry drops such
  an instance once its class's system has loaded (`.kb/asdf.md`, "When the registry holds a system").
- **What the walk puts behind a definition runs nothing** (`runs`): `%generic-defined-again`,
  `%find-class-defined`. The latter names the class behind each `defclass` of a program with a
  run-time `(setf find-class)`, which every program evaluating a form it read carries
  (`%eval-store-find-class`). A class name reaches its constructor: counted, the mark splits what a
  slot's initform reaches, every generic through a `funcall`.
- **Before anything made the generic exist**, a generation signals `undefined-function`, as the
  interpreter does, unless a built-in it shadows answers.
- Residuals, each keeping the last table: a call by a run-time name no form mentions, an operator
  calling a generic not in `IMPLICIT_CALLS` (a Gray generic behind `write-char`, a reader behind a
  position-ambiguous `slot-value`), an instance made before its `defclass` form where nothing splits
  the generic, the literal `fboundp` of a generic. A plain `defun` keeps its whole-program rule
  (`.kb/core-representation.md`).
- Pinned by ci-spec `clos-methods-take-effect-where-their-forms-run` (agrees with SBCL 2.2.9),
  standalone `generic-function-protocol` (`gfp-out-cmp`) and
  `LispMacroExpanderTest.aGenericKeepsOneMethodTableUnlessAnEarlierFormCanCallIt`.

## Multiple inheritance
CPL per CLHS 4.3.5 (`computeCpl`; inconsistent local orders are an `IllegalArgumentException`).
- **Layout rule**: the FIRST superclass's effective slots keep their indexes (the first descending
  from `class` for a metaclass, the metaobject index contract); other superclasses append new slot
  names; a diamond keeps ONE copy. Inherited slot OPTIONS are re-merged along the CPL
  (`cplMergedSlot`/`shadowSlotSpec`).
- **Shifted accessors**: a non-first superclass's accessors bake THEIR index while their class test
  covers the subclass, so `expandDefclass` synthesizes overriding methods on the SUBCLASS for every
  inherited slot whose index differs. Single inheritance never shifts.
- **Dispatch refinement** (`miRefinement`, gated on `hasMultipleInheritance()`): a class whose
  applicable class specializers have NO single most-specific member gets an EXACT-TAG branch.
  **LITE residual**: ONE parameter position only, so a diamond-affected class meeting a generic that
  class-dispatches on several positions can miss the second super's methods.
- `define-condition` with several REGISTERED parents does real MI (an UNREGISTERED extra parent
  falls back to `registerExtraAncestors`); `change-class` remaps by name, so a shifted layout is
  fine; mop-protocol.lisp's `finalize-inheritance` merges across ALL direct supers (first name wins).

## Where each path hooks in
- **Interpreter**: `evalDefclass` / `evalDefstruct` regenerate only the dispatchers the class can
  change: on a redefinition every one with a class (struct) method, for a new class only those
  `GenericInfo.dispatchesOverNewClass` (`dispatchesOverNewStruct`) reaches; a `cons`/`list`/
  `sequence` test reads no class. Measured: `(ql:quickload :clim)` over 10 minutes -> under 3;
  coalton rebuilt 8512 dispatchers unchanged and fset's `compare` 823 times before.
  A `#'generic` captured BEFORE a later defmethod is NOT stale: `evalFunction` answers a LATE-BOUND
  wrapper; a `funcall`/`apply` of it runs the current dispatcher in `evalCons`'s frame
  (`closureCalled`; fset's maps call `#'compare` per key).
  A direct call of a generic name re-resolves after its arguments when the resolved cell's binding
  changed and the name is still a generic (`afterArguments`; `evalCons` and `CompiledForms.Call`):
  a class or method an argument's `eval` defines joins the call (SBCL 2.2.9 agrees). An unchanged
  call pays the binding reference compare alone. Pin: `LispEvaluatorTest.defclassDefinedAfterMethodExtendsClassDispatch`.
- **Compilers**: `expandTopLevelDefinitions(program, structAccessors, closRegistry)` runs after
  `flattenTopLevel`, before `LambdaLists.desugarProgram` (the constructors use `&key`). Dispatchers
  are inserted AFTER the walk so descendant and method sets are complete ("Method definitions take
  effect in program order" restores the earlier tables). A `defmethod`/`defgeneric` below any
  top-level form is registered statically by `expandNestedDefmethods`/`rewriteNestedDefmethods`
  (`expandNestedDefgeneric`) while its body defun stays where the method stood (a global-closure
  `setq`): the closure-over-let idiom (cl-qrencode's `rs-ecc.lisp`), a top-level `flet`/`labels`
  (eclector's `messages-english.lisp`, needed by coalton), a conditional, a loop, a function body.
  ci-spec `generics-defined-in-a-top-level-let-close-over-it`. A `defclass` there is hoisted ("A
  class defined below the top level"), and so is a `defstruct` ([defstruct.md](defstruct.md),
  "Below the top level"). A literal form handed to `eval` that defines any of them is compiled
  ahead into such a position ([eval-runtime.md](eval-runtime.md), "Literal forms compiled ahead").
- **`defclass` answers the class object** (CLHS); `define-condition` answers the NAME (CLHS;
  `DocExamplesTest` on `define-condition.md` catches the slip). On the compile paths
  `LispMacroExpander.flattenTopLevel` splits a top-level `(defparameter|defvar NAME (defclass C ...))`
  (lisp-binary's `struct-like-defclass`) into the defclass and `(NAME (find-class 'C))`
  (`classDefinerInitializer`), unconditionally: the class table is whole-program there anyway. Pin:
  ci-spec `defclass-answers-the-class-object`.
- **A nested method's body exists only once its defmethod form runs, so every dispatcher branch
  calling one is guarded on the assignment** (`ClosRegistry` `nestedMethodFunctions`, marked only by
  the nested expanders). Until then the call falls through, as on the interpreter. The guard is a
  plain variable read (an unassigned global is null on the JVM and WASM). A SYNTHESIZED system
  default is hoisted instead of guarded, so the fall-through never reads an unassigned global.
  Combined branches are skipped whole when ANY nested participant is unassigned (residual), except
  where the run-time arm exists ("A class defined below the top level").
- **`make-instance`/`slot-value`** are `CL_MACROS`; a literal quoted name gets the static
  expansion. `#'make-instance` as a VALUE and a call with a computed class both lower to
  `%mop-make-instance` under ONE gate (`referencesMakeInstanceValue`). A runtime slot NAME goes
  through `%slot-value-runtime` & co (setf twin gated by `needsRuntimeSlotSetDispatch`).
- **`UserMacroExpander`**: top-level defclass/defgeneric/defmethod are evaluated into the
  macro-time evaluator (a defmacro body can CALL a generic at expansion time) AND kept for the
  compilers; only defmethod bodies and `:initform` values are walked.

## Name resolution gotcha
`defclass`/specializer class names are package-resolved, the quoted name in `(make-instance 'dog)` too
(`.kb/packages.md`, "Quoted data resolves against the current package").
- **A type's name is one symbol**: `ClosRegistry`'s lookups, the run-time tables and dispatches and the
  `#S` readers find a class, an alias, a struct or a deftype under the name it is registered under
  (`normalize`: one colon or two) and under no other; a standard type is one under `cl`'s or
  `rontolisp`'s symbol alone (`LispSymbol.standardTypeName`). No program needed the member to find
  another package's: over the ci-spec corpus a lookup logging each such answer named closer-mop's six
  slot-definition classes alone, which were seeded bare, and contextl one more, a name the resolver
  had left bare ([packages.md](packages.md), "each walk keeps its own copies"; 2026-12-28). ci-spec
  `defclass-and-defstruct-of-one-name-in-two-packages`,
  `a-type-named-as-a-standard-one-in-a-package-that-shadows-it`, `ClosRegistryTest`.
- **A name that is no type's signals where a value is tested, as SBCL 2.2.9 does**: `unknown type
  specifier: X`, a `simple-error`, in `typep`, `typecase`, `check-type` and a handler clause
  (`unknownTypeSignal`; literal, a `warning:` where it compiles, [compile-warnings.md](compile-warnings.md)),
  so an earlier clause or `or` part answers first; a handler clause's comes from the landing, to the
  handlers around the form. `make-instance` and `find-class` signal that there is no such class,
  `make-condition` and `error` a `type-error`. `subtypep` answers NIL NIL.
- **A type name added to the lattice joins `UNREGISTERED_TYPE_NAMES`** where the registry holds no
  entry of it, or it signals:
  `LispMacroExpanderTest#theRuntimeSubtypepAnswersEveryPairAsTheFoldDoes`.
- **A reader of a type's name that has no registry asks `standardTypeName`** too (declarations, element
  types, result types, the constant folder, `ArgumentShapes`' pruned `typecase` arms, intervals, array
  shapes): any package's member made the JVM cast an instance of a class named `float` to `Double`,
  pruned the arm of a subclass's instance and masked the elements of a redefined `(unsigned-byte 8)`.
- `cl-user` cannot shadow a type's name: its symbols and `cl`'s are both spelled bare.
- **A miss consults `classMissLoader` and retries once**: the interpreter's is `LispEvaluator#loadType`,
  the twin of `loadFunction` for a type's name. It loads the Gray protocol for a base-class name, the
  prelude entry whose `defclass` it is, else the library the name is qualified with, as the compile paths
  splice a library for any name of it. Without it a type named ahead of every call into its library signals
  `unknown type specifier`: a `usocket:socket-error` clause around another error, the Clojure library's test
  of `%text-pull-stream` in a session's first `slurp`. **A library that defines a type joins it.**
  - The definition of a class asks for its own name with `findRegisteredClass`, no loader behind it. A
    start-up image's run evaluates a program that carries its library definitions: a library loaded over
    them ended the run at a prelude built-in, and the image was declined (`StartupImageTest`).
  - A probe asking "is library X loaded" is a `findClassExactly` of X's class name, never a `findClass`.
  - **The lookup is made where the test runs, never where the form expands** (`typeTestIn`,
    `ClosRegistry.definesTypesAsItRuns`): on the interpreter the value a form tests, or the body a handler
    stands around, may load the library or define the class after the expansion, and a test holding the tags
    known by then misses it: a `typecase` over `(make-condition 'usocket:timeout-error)` took no `error`
    clause, `(error c)` of such a condition was a `type-error`. So a program's type in a form is a `typep`,
    which evaluates its value first (`typepOfValues`), a handler clause asks at the signal (`clauseTakes`),
    and no form is walked for library names. A standard type stays its predicate.
  - A method on a generic a library declares loads the library by the generic's name
    (`ensureGenericDeclared`: Gray, `asdf:`, `objc:objc-object-destroyed`): no class lookup need happen, and
    the method answers to the declared lambda list, as on the compile paths.
  - Pins: `LibraryTypeNamedFirstFixture` on every backend (its `OBJC_CASES` on the interpreter and the JVM),
    `LispPreludeLibraryTest#aTextPullStreamPullsThePieceAReadNeedsAndReadsLinesAcrossPieces`.

## Setf methods and class-name aliases
- `(defmethod (setf name) ...)`: `normalizeSetfMethodForm` rewrites onto the `%setf-`
  writer-generic convention (`setfFunctionName`), so `expandSetf` is unchanged. **Ordering
  constraint**: every normalization site (`expandTopLevelDefinitions`' defmethod and defgeneric
  branches, the nested expanders, `evalDefmethod`/`evalDefgeneric`) runs BEFORE anything casts the
  name position to `LispSymbol`.
- `(setf (find-class 'alias) (find-class 'target))` at top level: **an alias is a second NAME for
  one class, never a second class.** `ClosRegistry.classAliases` (one level deep, consulted right
  after the exact lookup), registered at EXPANSION time (`expandSetfFindClass`, before the class
  tables are built); an extra SPELLING of `%class-meta-table%`, the `typep` tag table and the
  `subtypep` universe. A NON-top-level alias is an error (`markClassMetaTableEmitted` makes
  `registerClassAlias` refuse); an unknown target throws `there is no class named`.
- Any other shape is the RUN-TIME `(setf find-class)` (`LispNames.SET_FIND_CLASS`): it changes what
  the PUBLIC `find-class` answers and nothing else (`nil` forgets the name, contextl's
  `layer-makunbound`); a later `defclass` ends it. Instances, `class-of` and internal resolution
  keep the static tables, so `make-instance` of a forgotten literal name still constructs (SBCL
  signals). Interpreter: `ClosRegistry.findClassOverrides`; compile paths
  (`usesRuntimeSetfFindClass`): the `%find-class-overrides%` alist. Forgetting a name no class has
  when the form expands stays the static `nil`. ci-spec `find-class-metaobject-substrate`. `--no-gc`
  shares one never-mutated `EMPTY_CLOS_REGISTRY` and rejects the place. Macro-namespace twin:
  `(setf (macro-function ...))`, `.kb/defmacro-backquote.md`.

## A user method on a BUILT-IN name
**A built-in whose name a program defines a method on becomes that generic's DEFAULT METHOD.**
Otherwise the dispatcher SHADOWS the built-in and every non-instance argument dies with "No
applicable method". A user DEFAULT method still wins. The 2-arg `generateDispatcher` stays
byte-identical.
- **Interpreter**: `defineDispatcher` is the ONE installation seam; `builtinDefaultMethodFor`
  stashes the built-in under `%<generic>--builtin` and MEMOIZES the hit. **The memo is
  load-bearing**: the dispatcher is regenerated on every `defmethod`, and the second pass would find
  no built-in to stash. A Java-backed `LispFunction` is stashed, and so is a prelude function
  (`LispPreludeLibrary`, `class-name`), loaded for it when nothing called it yet and stashed only
  while the name answers the object the prelude installed; a user or library `defun` is
  deliberately shadowed — which is also why a MISS needs no memo.
- **Interpreter, the call side**: stashing is not dispatching. `evalCons`' operator tables EXPAND
  many built-ins before the binding is read, and the multiple-value lowerings spell a producer's
  values BY NAME, so 45 of 249 shadowable names ignored the user method. A stash of a
  `ShadowedBuiltins.loweredBuiltinFunctions()` name joins `methodedExpandedBuiltins`, sent straight
  to the binding. A methoded syntactic producer
  (`LispMacroExpander.isSyntacticMultipleValueProducerName`) gets `%<name>--dispatch` and its sites
  are renamed (`ShadowedBuiltins.renameCallSites`). **Order independence**: defuns and lambda tails
  are lowered at DEFINITION, so every tail whose lowering changed something is registered weakly
  (`LispEvaluator.producerTailSites`) and re-lowered in place on the producer's first method.
  Pinned by `ShadowedBuiltinsTest.everyLoweredNameDispatchesAUserMethodOnTheInterpreter`,
  `everyLoweredNameDispatchesFromAFunctionDefinedBeforeTheMethod` and `MethodedBuiltinFixture` on
  the interpreter, JVM and WASM.
- **Compile paths** (`compiler/ShadowedBuiltins`, right after `expandTopLevelDefinitions`):
  `(close X)` is compiler-lowered whatever defuns exist, so the spliced dispatcher is dead. It is
  found by structural equality against a regenerated 2-arg dispatcher (a user defun of the name is
  never mistaken for it), renamed `%<name>--dispatch`; `%<name>--builtin` is a forwarder
  (`ShadowedBuiltins.forwarderDefun`); call sites and `#'name` are rewritten. The walk
  (`macro.CallSiteWalk`, shared with the Gray and socket rewrites) skips the generated defuns
  (rewriting the forwarder's fallback would recurse), keeps the built-in's own calls in the prelude
  helpers its lowering routes a run-time argument through (`LOWERING_HELPERS`: `%make-hash-table-by-test`,
  `%make-array-et`, `%make-array-et-fp`; rewritten, a methoded `make-hash-table` with `:test` or
  `make-array` with a computed `:element-type` recursed forever on the JVM and wasm) and keeps a PLACE's head (`(setf (gethash k h)
  v)` of a methoded `gethash` failed the compile). When `close` is shadowed, `with-open-file` & co
  are pre-expanded — side effect: such a WASM module is always in EH mode.
- **A prelude function, compile paths**: the prelude splice puts `(%prelude-defun 'name)` ahead of
  a spliced entry whose name the program may define a method on (a `defmethod`/`defgeneric` of it
  anywhere, a slot's `:reader`/`:accessor`; `LispPreludeLibrary.methodedNames`, quoted data
  included: a marker no dispatcher meets is only dropped). `expandTopLevelDefinitions` drops the
  markers and, where it places that name's dispatcher, renames the prelude's top-level `defun` to
  `%<name>--builtin`, the fallback: the splice skips a name the program defines, so no other
  top-level `defun` of it is there. ANSI `objects`: a method on `class-name` an `eval` site defines
  no longer shadows it for every class. Pinned by `MethodedBuiltinFixture` on three backends and
  ci-spec `literal-forms-handed-to-eval-or-compile-are-compiled-ahead`. No interpreter reads the
  marker: `--dump-ir` prints it and its defun behind `#-rontolisp-interpreter`
  ([ir-dump.md](ir-dump.md)).
- **The forwarder takes the whole tail**: one direct lowered call per count the built-in's
  `BuiltinCallArity` accepts, `apply` of the wrapper past the positional counts, a run-time
  `%program-error` otherwise (so no static warning fires for a count no call site passes). A count
  whose parameters reach a keyword-row operator's keyword tail applies the wrapper instead (`(apply
  #'fill p0 p1 p2 p3 nil)`): a parameter there is no literal keyword, so a direct call was rejected
  at compile time by the row. A
  backend alias is called only inside its `WasmSocketsRewrite.ARITIES` range
  (`ShadowedBuiltins.BuiltinAlias`). Pinned by `MethodedBuiltinTailFixture` on three backends and
  `ShadowedBuiltinsTest.everyForwarderCallsItsBuiltinWithACountTheCallShapeAccepts`. Residual: a
  rejected count reports the SHAPE's text (`FLOOR expects at most 2 arguments, got 3`) where the
  interpreter's can differ (`.kb/error-handling.md`).
- **The name set**: `BuiltinFunctionWrappers.names()` minus `%`-internals, `NOT_SHADOWABLE` and
  `EXPANSION_LOWERED`, plus `LOWERED_WITHOUT_WRAPPER`. **Pinned by `ShadowedBuiltinsTest`: every
  member must be a Java-backed `LispFunction` in a fresh global environment** — the interpreter's
  stash criterion.
- **Remaining divergences (triggers)**: (1) a plain `(defun close (x) ...)` is ignored by the
  compile paths while the interpreter honors it; (2) `EXPANSION_LOWERED` names (mapcar, sort,
  format, ...) are un-dispatchable everywhere; (3) under `--component` with sockets,
  `WasmSocketsRewrite` runs BEFORE this pass, composed via
  `WasmSocketsRewrite.builtinDispatchAliases`; the ASYNC read promotions still bypass a user method.
- **A run-time name reaches the dispatcher** (ci-spec
  `a-method-on-a-lowered-built-in-answers-a-name-built-at-run-time`,
  `a-method-on-a-lowered-built-in-answers-a-form-eval-runs`): `ShadowedBuiltins.runTimeNames` gives
  both `_lookup` builders a row answering the dispatcher. The name stays out of `functions` (the
  forwarder must still lower). `_eval`'s `list` and arithmetic arms step aside for a methoded name
  (`JvmEvalRuntimeBuilder.evalBody`, `EvalHooks.armOffset`); a literal `(symbol-function 'length)`
  is the dispatcher (`CallSiteRenamer`); the dispatcher prints and reports counts under the
  built-in's name (`arityOperator`, `printedName`). A write of the name reaches the dispatcher's
  cell (`.kb/symbol-runtime-api.md`, "A write through a computed name").
- **The writers**: `setf` of a `documentation` or `class-name` place calls the program's method
  ([symbol-runtime-api.md](symbol-runtime-api.md), "A `(setf name)` function name"); pinned by
  `MethodedBuiltinFixture`. So does a call of `documentation`, which is no lowered built-in (a call folds to nil): its
  default method is `LispMacroExpander.systemMethod`'s, as `change-class`'s. A macro that reads such a place
  (`(push x (documentation o t))`, `(setf (getf (documentation o t) k) v)`) spells the call in its expansion alone, so
  `CallSiteRenamer` takes the expansion for the form (`placesRead`): the read was the built-in's on the compile paths
  (2027-01-01).
- **A generic has one function object on the interpreter** (`LispEvaluator.functionValue`), so
  `(eq #'g #'g)` is T as on the compile paths and SBCL.

## The instance-initialization protocol
`initialize-instance`, `reinitialize-instance`, `shared-initialize` are CL symbols
(`PackageRegistry.CL_FUNCTIONS`): CL has ONE generic each. Otherwise each package mints its own and
`make-instance`'s chain (matching generics by PLAIN name, first hit) runs one package's while
another's hooks never fire.

`expandDefmethod` SYNTHESIZES the system primary plus the CL chain the first time any method is
defined on one (`synthesizeCalledInitProtocolGeneric` when the program only CALLS one). **The
synthesis condition is the absence of an ALL-DEFAULT primary, not of any primary**: a
class-specialized primary must not displace the system method a sibling's `(call-next-method)`
has to find.

**Who fills the slots** is per class (`ClosRegistry.initializesThroughMethods`): when a primary,
`:before` or `:around` method of `initialize-instance` or `shared-initialize` applies, `make-instance`
allocates every slot unbound and the generic fills it (CLHS 7.1.4); every other class keeps the
one-call constructor (`ClassInfo.constructorName`). typo's `full-fnrecord` computes a slot in a `shared-initialize`
primary over an initform that signals.
- **Per class, not per program**: an `:after` runs after either fill. Census of 279 cached
  Quicklisp releases: 321 `initialize-instance :after`, 50 `shared-initialize :after`, 49
  primary/`:before`/`:around`, all class-specialized.
- A primary never calling the next method leaves the slots unbound, as in CL.
- **A program's own all-`t` primary** displaces the system method, so every class keeps the
  constructor then.
- **Only a declared `:initarg` fills** through the generic; the slot-name keyword the constructor
  also takes does not (CL: an invalid initarg).
- **A class-allocated slot's initarg fills the shared cell**, never the instance's dead mirror.
- **The slot-names are honored** (`%mop-initform-wanted-p`, the interpreter's `selectsSlot`), for an
  unbound class-allocated slot too (`SlotSpec.sharedCellInitform`). Residual: the constructor does not
  refill one, so `make-instance` after a `slot-makunbound` of it leaves it unbound (SBCL fills it).
- **A default initarg is `make-instance`'s alone** (CLHS 7.1.3): `shared-initialize` and
  `change-class` read `SlotSpec.initform`, always the declared one; the constructor, `make-condition`
  and the typed signals read `constructionForm`, the default initarg before it. A generic sees the
  defaults as initargs: appended for literal names (`withDefaultInitargs`), added at run time to the
  ones a computed name does not supply (`bindDefaultInitargs`).
- `make-condition` and the signalling operators run no initialization method (SBCL 2.2.9 agrees).
- **`change-class`** (`ClosRegistry.updatesThroughSharedInitialize`): when a `shared-initialize`
  method applies to the target, added slots are left unbound and `(shared-initialize obj
  added-names initargs...)` runs -- CLHS 7.2's system method inlined
  (`changeClassViaSharedInitialize`).
- Pinned by ci-spec `an-initialization-method-runs-before-the-fill` (SBCL 2.2.9 agrees) and
  `defclass-metaclass-protocol`'s `#'make-instance` leg.

Three congruence rules:
- **A `&key` method never rejects a sibling's keyword** — the lite model appends
  `&allow-other-keys` to every `&key` method lambda list instead of taking CL's union -- AHEAD of an
  `&aux` section (access's `rem-arg-list-key-value`; ci-spec `lambda-list-extensions`).
- **A defclass constructor tolerates extra initargs** (`&allow-other-keys`, a slot-less class
  included, `keywordConstructorShape`): an initarg an `initialize-instance` method declares is valid
  (CLHS 7.1.2). ci-spec `defclass-default-initargs`. A parameter is named like its slot, a
  structure's too, but for one a later initform mentions (`constructorVariables`): the initform means
  the variable around the definition. A BOA constructor's parameters are visible to the initforms it
  evaluates, as in SBCL 2.2.9. ci-spec `classes-and-methods-defined-below-the-top-level`.
- **A bare `(call-next-method)` forwards the WHOLE original argument list** (`apply` over the
  `&rest`, injecting `%method-args`). **`&optional` needs more than the rest variable**: `&rest`
  binds what is left AFTER the optionals, so each optional is normalized to `(var init supplied-p)`
  and only SUPPLIED ones are passed on (CL's rule). Pinned against SBCL over six tail shapes.
- **It passes what a parameter was called with, not what its variable holds** (`OriginalArguments`):
  a parameter the body or the `&aux` section may assign or bind again is read from a copy the
  lambda list binds first, `&AUX (%next-arg-N v)`; any other is read where it is, so a method that
  changes none is the defun it was. `ChangedVariables` decides, one scan on every path. It expands
  nothing (a temporary an analysis numbers renames the output) and misses nothing: an operator it
  does not list that is no function changes every name in its form. It reads the program's macros
  expanded, so the interpreter expands the body first at every `defmethod` definition
  (`withNextMethodMacrosExpanded`, inline `(:method ...)` clauses and global symbol macros
  included) -- unconditionally: a macro-hidden `(call-next-method)` is invisible to the textual
  `usesNextMethod` check otherwise (ANSI objects `call-next-method`). Deviation: SBCL 2.2.9 passes a SPECIAL
  parameter's current value; here the method's own assignment or binding does not reach the call,
  a callee's does. Pins: ci-spec `clos-call-next-method-optional-and-meet-branch` (SBCL agrees),
  `LispMacroExpanderTest.aBareNextMethodCallReadsACopyOfOnlyAParameterTheMethodMayChange`.
- **Arguments of other classes than the method's are not checked.** SBCL 2.2.9 signals only at
  `(safety 3)`, which the ANSI suite declaims (`call-next-method.error.1`/`.2`), and at 0 to 2 answers
  as the four backends do; a check would stand in every method that hands on a changed argument.

**`describe-object`** is a callable system generic of the same kind (system method
`%describe-object-default`, SBCL 2.2.9's first two lines); `describe` answers no values
(`passesMultipleValues`). in-nomine's `describe-object :after` is the consumer. ci-spec
`describe-and-describe-object`.

**The trio, `print-object`, `make-load-form`, `slot-unbound` and `slot-missing` are function values
with no method in the program** (`isCallableSystemGenericName`): the interpreter synthesizes the
generic in `resolveFunction`, the compile path for any program that NAMES one (which takes it off
the no-CLOS fast path). **The init defaults apply to instances only** (`whenInstance`, else the
no-applicable-method error, SBCL's answer); every instance is `%obj-p`, metaobjects, structs and
conditions too. Pin: `StandardGenericFunctionValueFixture`.

**Cold-branch tolerance**: on the COMPILE paths only, `expandMakeInstance(cons, registry, true)`
lowers an unknown class to a runtime `error` instead of failing the compile.

## A slot name known at run time, runtime `typep`
- **A computed slot name, and a literal one unrelated types place differently or one definition of a
  class lacks, is asked of the instance's own layout**: `(%obj-slot-index obj name)`, the index of the
  first slot of that name or nil, one runtime function a module (wasm `_slot_index`, 212 B, over the layout record; JVM
  `_slotIndex`; the interpreter's `instanceSlotRef` by the same rule). `%slot-value-runtime`,
  `%slot-value-set-runtime` and `%slot-boundp-runtime` (`runtimeSlotDefuns`) are it and
  `%obj-ref`/`%obj-set`; a computed `slot-exists-p` is its nilness at the site. The program's classes
  cost such an access nothing but an arm a shared cell of a `:allocation :class` slot, whose value no
  instance holds, and no slot name is a spelling the funcall-dispatch gate sees.
- **A slot's name, literal or computed, is `LispSymbol.unqualifiedName`, compared exactly**: a symbol of
  any package names the slot (sxql reads `TYPE` through `sxql/statement::type`); a keyword, an
  uninterned symbol and a name of another case name none, as in SBCL. **A slot only another class has is
  none of the instance's**: an index looked up by name over the program's classes reads another slot
  there on the JVM and traps on wasm.
- Against a dispatch with an arm a name, or a class and slot (2026-12-25). No Worker or size-report
  program is larger, no Java program changed, and of 173 ci-spec cases one is larger, at size:
  `json-double-colon-qualifier`, 539 B of code less and +385 / -690 B in all, since its data falls under
  `WasmDataPack.MIN_SAVING` and is not packed:

  | module, raw / `gzip -9` | over the classes | the layout |
  | --- | --- | --- |
  | hello-ningle's Worker | 879,415 / 380,018 | 855,096 / 372,366 |
  | hello-clack's | 414,208 / 189,955 | 403,253 / 187,645 |
  | httpbin's | 105,529 / 51,168 | 103,802 / 50,792 |
  | ci-spec `clos-slot-unbound-and-slot-missing-methods` | 80,595 / 40,284 | 74,208 / 37,975 |
  | one class, one computed read | 6,948 / 3,322 | 3,308 / 1,847 |

  CPU of 9 M such reads and writes of one class of 6 slots: wasm 2.88 -> 0.52 s, the JVM 4.19 -> 1.16;
  of 7.2 M over 40 classes of 8: 6.76 -> 1.13 and 8.14 -> 0.90.
- `(typep x COMPUTED-SPEC)` on the compile paths compares the specifier with the program's type names:
  `RUNTIME_TYPEP_BUILTINS` by an arm each distinct test, a standard type out of it where the program
  quotes its name (`isRareTypeName`), the rest by `%typep-tag-table%`, whose miss signals. So a name
  built from characters of a standard type the program never quotes signals there; the interpreter
  quotes value and specifier into the literal form (`typepOfValues`). One name a type, an arm
  a distinct test and no guard against another package's type: hello-clack 149,946 -> 148,253 B raw,
  82,757 -> 81,889 gzip, hello-ningle 538,839 -> 533,928 / 269,709 -> 267,441 (`--no-wasi
  --optimize=size`, 2026-12-28).
- **The COMPILE paths must not inline that dispatch**: its size grows with the class count, and at
  cl-postgres scale (165 layouts) three sites overflowed the JVM's signed-16-bit branch offsets.
  `(%typep-runtime value spec)` over the CHUNKED `%typep-tag-table%` data table (48 entries per
  form). Same for `%subtypep-runtime` (`%subtypep-names%`) and a computed `error` datum
  with initargs (`%error-runtime`; the inline shape overflowed the 64 KB limit).
- **A walk over every slot of an instance asks the instance**: `%obj-print-frame` for the names,
  `%slot-values` for what `slot-value` reads of each. The latter is `%obj-slots` unless some slot of
  the program lies elsewhere (`readsSlotsElsewhere`: a shared cell, the slot-access protocol, a class
  made at run time, whose storage is no slot's), and then a generated defun with `runtimeSlotDefuns`'
  arms (`slotValuesDefuns`). A table of the classes, by the name a class answers to, had the last
  definition's slots for an instance made under an earlier one.
- **The write gate** (`needsRuntimeSlotSetDispatch`) sees a runtime-name or ambiguous slot-value
  place through every modifier macro's place (`setf`, `psetf`, `rotatef`, `shiftf`, `push`,
  `pushnew`, `pop`, `incf`, `decf`, `remf`), `slot-makunbound`, `#'slot-makunbound`, and an
  ambiguous name in a `with-slots` spec list. `psetf` leaves `(quote ...)` place subforms
  written out (like `PlaceTemps`), or a `with-slots` slot place would arrive as a variable slot
  name and need the runtime dispatch. Residual: a user `symbol-macrolet` whose expansion is a
  runtime-name slot-value place is not seen by the gate. Pinned by ci-spec
  `setf-slot-value-with-a-runtime-slot-name`, `with-slots-write-through` and
  `slot-value-of-a-name-two-unrelated-classes-place-differently`.

## A RUNTIME class designator is one name
A generated table or dispatch compares symbols, and `intern` answers a class's own for either number
of colons (`.kb/symbol-runtime-api.md`, "A symbol has one name"), so it holds the name as its
definition spells it (`ClassInfo.name`, `ClassAlias.name`, `ClosRegistry.deftypeNames`: never the
normalized key, which is no symbol of an exported name). `designatorTest` spells the test,
`(eq x 'NAME)`.

**A SEEDED class registers under the symbol a program reads too** (`seedClass`), with one colon where its
package exports it: `CLOSER-MOP:FUNCALLABLE-STANDARD-CLASS`, `JAVA:JAVA-EXCEPTION`, but
`RONTOLISP::CLOSED-STREAM-ERROR`. Under the normalized key, a compiled `find-class`, `subtypep` and
computed `typep` miss an exported one, and its `class-name` is `eq` to no symbol of the program on any
backend. What asks the registry's keys (`classes`, `ancestors`, `isSeededClass`) goes through `normalize`.
ci-spec `funcallable-instances-call-their-installed-function`; `JavaInteropPrograms.HOST_EXCEPTION_PROGRAM`.

## `change-class` — in place, on all four backends
Object identity and every slot whose NAME both classes have survive (CLHS 7.2, also between
unrelated classes); added slots get initforms unless an initarg supplies them
(`changeClassInitformFill`: Drei's narrowed marks have `:initform (error ...)`).
- `expandChangeClass`: **the tag is captured BEFORE the swap** (`%obj-become`); one arm per source
  mapping. A target a `shared-initialize` method applies to calls it instead ("The
  instance-initialization protocol").
- **Only a standard instance changes its class** (`%change-class-source-tag`,
  `ClosRegistry.changesInstancesOf`): the untested tag read trapped on wasm for a number and turned a
  cons (JVM) or a structure into the target. A class object is accepted, as by SBCL 2.2.9.
- **A method on `update-instance-for-different-class`** makes it a callable system generic: every
  `change-class` of the program then copies the instance before the swap, moves the slots both classes
  have, leaves the added ones unbound and calls it (`changeClassViaUpdateInstance`); the system method
  runs `shared-initialize` over `%change-class-added-slots`. Without one the expansion is unchanged.
- **Such a method sends EVERY `change-class` through a dispatcher**, so a flaw of the dispatchers shows
  on calls that never meet the method. A method below the top level is asked about FIRST
  (`dynamicArmTests`, `dynamicMethodEntry`, `DispatchBranches.guarded`): a key or an `eql` test before
  it ran `(find-class 'c)` of a class not defined yet and signalled, 22 ANSI `change-class` rows.
  ci-spec `compute-applicable-methods-of-a-generic-with-a-run-time-method`.
- **A method on `change-class`** is one on a built-in name ("A user method on a BUILT-IN name") whose
  default is `changeClassSystemMethod`: a symbol is found and the generic called again with the class
  (CLHS's `(t symbol)` method), a class goes to `%change-class-runtime`.
- SBCL 2.2.9 hands the `update-instance-for-different-class` method a slot both classes have UNBOUND
  when an initarg of the call names it; CLHS 7.2.1 retains its value, and so do the four backends.
- Pinned by standalone ci-spec `clos-methods-on-change-class-and-update-instance-for-different-class`
  (a method reroutes the program's every `change-class`).
- **Sources mapping alike share one arm** (`ChangeClassSlotOrigin`). The computed path is quadratic
  in user classes in its tag tests (a runtime layout-driven remap would make it linear). On
  `AsdfMetaobjectsE2eTest`'s program (103 classes, cold `wasmtime compile`): an inline initarg scan
  per slot per source took the module 3.32 -> 7.09 MB and the peak to 7.2 GB, killing a `test-e2e`
  runner ([test-execution.md](test-execution.md), "CI shards"); merged with a `getf`: 2.72 MB, 0.71 GB.
- **An arm tests its sources with one `member`, never an `or`**: an `or` expands to a `let` and an
  `if` per element, which the backends walk recursively (`JvmIntFusionCompiler.scanAssigns`). On the
  corpus's 358 classes it overflowed a 1 MiB compile thread in
  `JvmDeadMethodEliminationCorpusTest`; the corpus compile went 252 s -> 81 s on the JVM (past
  `CiSpecE2eTest`'s 300 s on macOS CI before). Pins
  `WasmToplevelChunkingTest#aComputedChangeClassFillsASlotOncePerWayAClassMapsOntoIt`, ci-spec
  `clos-computed-change-class`.
- **`LispLayout.capacity()` is why this works on the JVM**, where an instance IS its `Object[]`:
  every class an instance can be changed from (target's ancestors and every non-seeded class)
  reserves the target's slot count (`registerChangeClassTargets`, `applyChangeClassCapacities()`).
  `%obj-slots` and the printers bound themselves by the LAYOUT's slot count, never the array length.
- **The WASM instance struct's field 0 is MUTABLE** for this, making it structurally identical to
  `TYPE_P1_FUTURE` `{mut i32, mut eq}` — so its rec group carries a second, never-instantiated empty
  struct: wasm canonicalizes a rec GROUP as a whole, so `ref.test` keeps telling an instance from a
  future (`INSTANCE_TYPE_COUNT = 2`). **Do not "simplify" it.**
- The interpreter needs no reservation (`LispInstance.becomeLayout` grows the array).
- **A COMPUTED class argument**: the interpreter resolves natively (`resolveChangeClassDesignator`);
  the compile paths lower to `%change-class-runtime` (gate `needsChangeClassRuntime`) with one arm
  per NON-SEEDED class, so every non-seeded class joins the capacity reservation.

## Real slot unboundness
**A slot written with no `:initform` starts UNBOUND, not nil.** jzon's `coerced-fields` and
`%json-out-instance` SKIP an unbound slot.
- The marker is an instance of a LAYOUT-ONLY type, `ClosRegistry.UNBOUND_TAG` = `%class-%UNBOUND%`,
  deliberately NOT in `classes()`: a class there would join every typep tag table and
  `standard-object` descendant set. It prints `#<%UNBOUND%>`.
- Every read goes through ONE out-of-line helper `%slot-read` (`%slot-bound-p` for `slot-boundp`).
  **Calls, not inlined `%obj-is` + `if`, for a size reason**: inline tests per accessor ran the
  ci-spec corpus past the 64 KB method limit ([jvm-method-size-limits.md](jvm-method-size-limits.md)).
- In a GENERATED accessor body the `'NAME` rides in `%unspelled-quote` (`checkedSlotRead`), so it
  must not arm the funcall-dispatch gate's name probes
  ([optimize-dead-code-elimination.md](optimize-dead-code-elimination.md)); a user-written
  `slot-value` keeps the plain quote. `expandSlotValueRaw` is the unchecked read the `setf` place
  needs. A RUNTIME slot name is checked too.
- **The name `%slot-read` carries is the slot symbol as declared** (`slotNameSpelling`): a slot
  declared in `zp` answers `cell-error-name` `ZP::DATA`, and an `(eql 'data)` written in `zp` matches.
- `unbound-slot` is seeded under `cell-error` with an `instance` slot and a Java-built `:report`
  (`ClosRegistry.unboundSlotReport`). `print-not-readable` likewise (SBCL's report text); the printer
  signals it (`.kb/pretty-printer.md`).

## `slot-unbound` / `slot-missing`
CL generics; the first method (or a mere call) synthesizes the SYSTEM default primary
(`synthesizeSlotProtocolDefault`) signalling what the program signals without the generic.
- **Routing is gated on the generic existing.** Compile paths: `%slot-read` calls `slot-unbound`
  only when the registry has it after the walk (`slotUnboundDefuns(routed)`); naming either generic
  forces the metaobject runtime. The interpreter always routes (its `%slot-read` is defined lazily,
  before a later `defmethod` could be seen).
- `missingSlotAccess` with `SLOT-MISSING` registered, else `missingSlotStub`.
- **Every operation asks it**, by a literal or a computed name, wherever the declaring classes hold the
  slot: `slot-boundp` answers the method's value as a boolean, `slot-makunbound` asks under its own
  name before its store would ask as a `setf`. The accessors of a name known at run time ask where the
  instance's layout has no slot of it (`runtimeSlotDefuns`), a stored unbound marker being a
  `slot-makunbound`.
- **A name the types place differently, or one allocates `:class`, asks in those accessors, never
  at the access** (`dispatchesOnSlotName`): the inline tag test lists every declaring type. 150 classes:
  a read 16 -> 3,338 bytes of JVM code, a `slot-makunbound` 21 -> 6,861; ANSI `objects` passed 64 KB in
  one lambda and did not compile.
- **A slot SOME other class declares**: with `SLOT-MISSING` registered, a literal-name access is guarded
  by `(%obj-is o <declaring tags>)` (`slotMissingGuardTags`), the miss going to `missingSlotAccess`. Without the generic the index is
  unguarded and reads or writes another class's position (`(slot-value b 'foo)` of a class lacking
  `foo` answers its slot 0): guarding every program's reads costs every `slot-value` a type test
  and changes every such program's bytes, for a program error. ANSI `slot-missing.1`/`.2`.
- **Without the generic a `slot-boundp` of no slot is an error too** (SBCL 2.2.9), by a literal or a
  computed name: its tag test stands there anyway, so only the miss changed, `nil` -> the report of
  `slot-value`. What must not signal, or is asked only where the slot exists, asks `%slot-held-p`, the
  same test without the report: the entry of `with-slots`, `mop-protocol.lisp`. A program naming no
  `slot-boundp` is byte-identical. ci-spec `runtime-type-dispatch-residue`.
- **An instance of a `:metaclass` class asks it too**, and none of the four generics of the slot-access
  protocol: `%slot-protocol-*` take the route of a name known at run time where the class has no slot
  definition (`slot-value-using-class` got a nil one, and the method of `slot-missing` three calls with
  wrong arguments). ci-spec `slot-access-protocol-methods`.
- ci-spec: standalone `clos-slot-unbound-and-slot-missing-methods` (a method reroutes every slot read
  of the program, so it stays out of the shared corpus).

## Slot shadowing, `:default-initargs`, `with-slots`/`with-accessors`, slot options
- **Duplicate checks are one place, `expandDefclass`'s `defclassFormProblem`**: a slot named twice,
  a single-occurrence slot option (`:initform`/`:type`/`:documentation`/`:allocation`) repeated, a
  default initarg named twice, a non-keyword slot option, a second `:documentation` class option or
  an unknown class option without `:metaclass` returns `(%program-error "DEFCLASS ...")` as the
  definition's only form -- nothing is registered (CLHS 7.5.1, SBCL 2.2.9; ANSI objects
  `defclass.error.*`). Repeated `:initarg`/`:reader`/`:accessor`/`:writer` stay legal. A hoisted
  nested definition's `%PROGRAM-ERROR` moves into its marker's runs
  (`placeClassDefinitionRuns`), so it signals where the form stands.
- **A type the standard names is refused the same way** (`ClosRegistry.namesStandardType`,
  `LispMacroExpander.standardTypeRefusal`), in a `defclass`, `define-condition`, `defstruct` and
  `deftype`: undefined consequences in CLHS 11.1.2.1.2, a package-lock error in SBCL. Registered, the
  definition was what every reader of the name found: after the ANSI suite's `defclass` of each CL type
  the interpreter ran no method on `integer`. A shadowing package's own `integer` is another symbol. One
  below the top level signals where it stands (`NestedClassDefinitions.hoist`): hoisted, it ran outside
  the `handler-case` around it.
- **What `defgeneric` refuses** (`MacroCallShapes`, `Pieces.DEFINED_GENERIC`): a default or `&aux` in the
  lambda list, an unknown option, one but `:method` and `declare` written twice, a precedence order that
  is not each required parameter once. A combination that does not exist is refused at registration
  (`registerDefgeneric`), which a `define-method-combination` of the program has to precede. All are
  `program-error`s, SBCL's class but for a combination's (a plain error there).
- **So is the name of a standard macro or special operator**, a `defmethod`'s too
  (`PackageRegistry.isStandardOperatorName`): the operator takes every call, so nothing reached the
  generic. The name of a function or a macro of the PROGRAM is not refused where SBCL signals
  (`defgeneric.error.1`/`.2`): the definition replaces the function, as a second `defun` does, and a
  built-in function's is an extension ("A user method on a BUILT-IN name").
- **A subclass may re-declare an inherited slot** (CLHS 7.5.3): STORAGE stays the inherited slot
  (descendants keep the baked index); initform overrides, initargs and readers are the union
  (`shadowSlot`).
- **`(:default-initargs :arg form)` stands before the matching slot's initform where an instance is
  CONSTRUCTED** (`SlotSpec.constructionForm`, so `(error 'my-cond)` honors it), nowhere else.
- **A slot may name several initargs** (CLHS 7.1.1; leftmost supplied wins, 7.1.4): the constructor
  keeps one `&key` per slot, only a several-initarg slot adds a `&rest` scan; elsewhere
  `acceptsInitarg` / `initargTailScan`.
- **An initarg is any symbol** (CLHS 7.1.1; cl-vectors' `(rx :initarg rx)`): held as written,
  passed quoted (`initargForm`, `literalInitarg`; `.kb/lambda-lists.md`). Pinned by ci-spec
  `defclass-default-initargs`. `:initarg nil` declares none (`class-14.1`).
- **The initargs a call WRITES are judged**: a name without a value and one that is no symbol are
  `program-error`s where the `make-instance` or `change-class` runs (`BuiltinCallArity.INITARG_TAILS`),
  on every backend; an odd list refused the whole build before. A computed list, one of
  `reinitialize-instance` and its kind, and a call the compiled `eval` runs (`change-class.error.4`) are
  not: the check would stand in every constructor. ci-spec `clos-computed-change-class`.
- **`with-slots` resolves `defstruct` slots too** (`uniqueLayoutSlotIndex`, falling back to the tag
  dispatch).
- **A slot variable is a symbol macro**: `substituteSymbolMacros`, the shadow-aware walk of
  `symbol-macrolet` ([symbol-macrolet.md](symbol-macrolet.md)); a textual walk broke prove's
  `with-additional-indent` (an inner `with-slots` whose slot list took the outer substitution).
  Each path expands the body's macros first (`expandSlotVariables`). ci-spec
  `with-slots-variable-is-shadowed-by-an-inner-binding`.
- **`macroexpand-1` answers CL's shape instead** (`let` + `symbol-macrolet`,
  `LispMacroExpander.expandForWalker`), since a code walker expands the body after it:
  under cl-environments' walker generic-cl's `remove-from-lazy-seq` compiled a bare unbound `TAIL`
  otherwise. ci-spec `a-walker-expanding-with-slots-keeps-the-names-in-scope`.
- **`with-slots` binds a variable to an entry-time read only where the substituted body still
  mentions it** (a macrolet template, any quoted data; `mentionsBesideReads`). A dead one is not free: a
  two-slot body is 2,308 -> 2,171 bytes without them (gzip 1,380 -> 1,312), hello-ningle's Worker
  461,681 -> 460,209 (236,769 -> 236,080), httpbin-ningle's component 660,111 -> 658,661. Under the
  slot-access protocol it is also a call the program sees (ci-spec `slot-access-protocol-methods`).
- **That fallback binding is BOUNDNESS-GUARDED** (`boundOrNil`). **Not
  cosmetic**: `with-slots` BINDS, never reads, so a body that only ASSIGNS an initform-less slot must
  not signal on entry (fast-io's `(with-slots (buffer) self (setf buffer ...))`). **`with-accessors`
  has no such binding**: an accessor has no boundness twin, and an unguarded read on entry refused a
  body only writing an unbound slot (Drei's views).
- **The instance temp is named PER FORM, so a NESTED `with-slots`/`with-accessors` cannot capture the
  enclosing one's** (`freshObjVar`): a pure function of the form, no counter
  (`.kb/emitted-output-determinism.md`); the outer substitution PLANTS its temp name in the body, so
  an inner form produced by a later macro expansion steps past it too.
- **A `slot-value` naming a slot NO registered class declares is a RUN-time error**
  (`missingSlotStub`), visible to `handler-case` like CL's `slot-missing`.
- **`:writer`** (`SlotSpec.writers`): `(setf place)` is stored pre-mangled as `%setf-place`; writers
  merge on shadowing and join the MI shifted-accessor synthesis.
- **`:allocation :class`** (`SlotSpec.sharedCellVar`): ONE global cell per DECLARING class; a
  subclass re-declaring with `:allocation :class` mints a new cell, one re-declaring WITHOUT reverts
  to `:instance` (CLHS 7.5.3). The slot KEEPS a layout index — a dead mirror — so index computations
  and `slot-exists-p` are untouched; every ACCESS routes to the cell (`checkedCellRead`,
  `classSlotAccessByTag`, `sharedCellArms`, the interpreter's `CellSlotRef`). Re-declared with no
  initform it takes the inherited one, a local slot's too. `make-instance` leaves a cell that
  `slot-makunbound` emptied unbound, as SBCL 2.2.9's does; `shared-initialize` fills it.
  **Residual**: the instance PRINTER shows the mirror; `equalp`/`%obj-slots` walk mirrors.
- **A literal-name access whose cell or index depends on the type is a call on the compile paths**:
  one `%class-slot-read-<name>`/`%class-slot-write-<name>` pair per such name, emitted after the walk
  (`classSlotAccessDefuns`, `ClosRegistry.outlinesClassSlotAccess`); the interpreter keeps the
  inline cond. Inlined, the cond grows with every class declaring the name: one lambda of 30
  accesses over 60 classes was 84,856 bytes on the JVM, ANSI `class-0303.1`'s 64,577 (2026-12-05).
  Messages unchanged (`The slot A is missing`); routing to `%slot-value-runtime` instead would
  change them, its miss differing per backend. Pinned by
  `JvmLispCompilerTest.aTopLevelFormOrAnInitializerPastTheMethodSizeLimitIsCut`.
- **`standard-class` as a type specifier**: `makeTypeTest` seeds the MOP classes
  (`ensureMopClassesSeededFor`); `structure-class` keeps its deliberate empty test.
- **`slot-definition-type` answers the slot's `:type` specifier as read** (`SlotSpec.type`
  is a `LispVal`): the type name's package is kept (a symbol imported into the defining
  package stays its home package's) and a compound specifier stays a list (`(or t2 null)`).
  Omitted is the symbol `t`. `clsql`'s `(eq type t)` and `jzon`'s `(subtypep ... type)` read
  it. Pinned by `closerMopShimAnswersOverClassMetaobjects` (interpreter, JVM, P1, component).

## `define-method-combination`
On all four backends (`macro/MethodCombinations`), for McCLIM's `values-max-min`; arnesi's
`wrapping-standard`/`cc-standard` and serapeum's `standard/context` are the other long forms in the
cached Quicklisp systems. No run-time part: what the body computes becomes the dispatcher's code.
- **An evaluator runs the body, once per dispatcher branch** (`expanderLambda`;
  `LispEvaluator.evalDefineMethodCombination`, `ClosRegistry.registerMethodCombination`). The short
  form is CLHS's long-form equivalent. The body gets a `standard-method` holding only the qualifiers
  (`methodObject`), and the answer's macros are expanded (arnesi's `closure-with-nextmethod`).
- **The compile paths** run the form in the macro-time evaluator and leave
  `(%define-method-combination 'name '#<function>)` (`UserMacroExpander.stripDefmacroDefinitions`),
  for one below the top level too: found in the expanded form (its text may stand in a macro call's
  argument that is data), it is replaced with its quoted name (`registerNestedDefinitions`), which
  replays it inside the constant bindings of the `let`s around it.
- **The effective method** (`definedCombinationEffectiveMethod`, `MethodCombinations.lowered`): the
  arguments are rebound to `%MC-ARG-n`, as the answer may bind a variable named like a parameter
  around a `call-method` (values-max-min's `max`). A signal of the function (an empty required
  group) becomes `(error message)` in the branch: CLHS computes the effective method per call, and a
  branch no call reaches must not stop the definition.
- **Qualifiers**: any atoms before the lambda list (`methodLambdaListIndex`),
  `GenericInfo.methodQualifiers`.
- **`:arguments`** (`ArgumentsLambdaList`): each section is matched to the generic's section, by the
  forms the dispatcher holds its parameters in; a missing optional or key takes its default, evaluated
  around the form (`Expander.around`). Two methods of one group with the same specializers are an error
  of the call but in a lone `*` group (`classification`, by the specializer index each method entry
  carries), as is an `:order` that is neither keyword.
- **The marker is a definition the walk already ran**: it goes out through `emitted`, or a definition
  guarded by a `handler-case` in a package without `rontolisp` names was unknown to the `defgeneric`
  beside it (28 rows of ANSI `objects`), and a `progn` holding it is evaluated member by member.
- Residuals: a call that a run-time `add-method`/`remove-method` is for signals ("The generic-function
  protocol"); a method object answers `method-qualifiers` only.
- A qualifier pattern list matches element by element, `*` anywhere (CLHS); SBCL 2.2.9 honors `*` as
  the tail only, so `(:a *)` misses `(:a :x)` there.
- Pinned by ci-spec `define-method-combination-long-and-short-forms` (SBCL 2.2.9 agrees).

## `print-object` — the printer consults it
A `defmethod print-object` makes the printing operators render that type through the generic.
**Gated on the program defining a method** (plus the condition and `*print-case*` gates below):
with none, every printing operator compiles exactly as before.

**The DIRECT call always works**: `synthesizePrintObjectDefault` registers CL's SYSTEM method when
the first method is defined or the program only CALLS the name (`synthesizeCalledSystemGeneric`).
- It renders through the RAW `%prin1-to-string`/`%princ-to-string`, not `%print-object-str`, as a
  **correctness requirement**: `printObjectTags` collects specializers from EVERY parameter while a
  dispatcher dispatches on the FIRST, so a method specialized on its STREAM parameter puts that
  class in the routed set and a routed default would recurse forever.
- **Two compile-path scans had to learn the name**: `expandTopLevelDefinitions`' fast path and
  `injectMvSpillGlobal`'s `*print-escape*` gate (without it the default read an unseeded global).
- `expandPrintObjectHook` rewrites the printing operators (and `%princ-piece`/`%prin1-piece`,
  `.kb/string-write-runtime.md`) onto `(%print-object-str x escape)`; `format`'s `~A`/`~S` need no
  case of their own.
- `%print-object-str` falls back to `%princ-to-string`/`%prin1-to-string` — INTERNAL ALIASES, else
  the fallback would re-enter the rewrite. The cycle guard is shared (`.kb/pretty-printer.md`;
  `%pos-walk`, `%pos-chain-stop` = Floyd).
- **`*print-escape*` is BOUND around the method call** (`printObjectCall`). The compile path's
  `(defvar ...)` comes from `injectMvSpillGlobal`, which runs AFTER `expandTopLevelDefinitions` and
  therefore sees the route's own reference. **That ORDER is load-bearing.**
- **Gate 2 is a condition's `:report`** (`.kb/error-handling.md`, `%condition-report-str`); a method
  on a condition class still wins. **Gate 3 is `*print-case*`** (`%print-cased`, UNDER the method
  route). There is exactly one place that decides what text a printing operator writes.
- **The method is consulted for a NESTED value too**: `%print-object-str` walks conses and general
  rank-1 vectors, `%print-object-leaf` routes. **The walk must reproduce the raw renderer byte for
  byte** for what it does NOT route. **The vector guard excludes what it cannot spell** (a string,
  rank != 1, a packed FLOAT array), written as "element type is not `single-float`/`double-float`",
  NOT "is `t`", since the general answer is a `T` SYMBOL in the interpreter and the `t` VALUE on the
  JVM; a packed INTEGER vector is deliberately walked. Emitted only when `programUsesGeneralArrayOp`.
  The interpreter regenerates the defun pair whenever the routing moves
  (`ensurePrintObjectRuntimeLoaded`), so a method defined AFTER the first print takes effect.
  **Still not walked (trigger)**: a hash table, an array of rank != 1. **Cost: linear** -- a
  walked value is written to one string stream (`%pos-text`), every write through `%pos-put`
  (a `write-string` to a stream value is expanded where written: ~90 B of JVM code a site,
  a frame at each branch). Concatenated, a 20,000-element list in a program that can build a
  condition printed in 32.8 / 14.9 / 5.5 s (wasm / JVM / interpreter), 0.10 / 0.16 / 1.4 s
  written (2026-12-05); `WasmLispCompilerIntegrationTest#compileAndRunPrintObjectForANestedObject`
  holds it to 20 s. `%pc-walk` writes the same way (`.kb/pretty-printer.md`).
  **Not the native printers calling the leaf** (the lead that would drop the walk from a
  compiled program): wasm's `_princ_to_str` captures into linear memory at `HEAP_PTR` under one
  global flag, so Lisp code run mid-capture (a method, a report) restarts and clears the
  capture and may allocate over it; the capture has to be reentrant first.
- **An instance's slots are walked** (`%pos-instance`, frame from `%obj-print-frame`,
  `.kb/instance-syntax.md`), so a method applies in a slot at any depth (sento logged 353876
  characters for one idle actor otherwise). Honors `*print-level*`/`*print-length*` as SBCL 2.2.9
  (`#S(ITEM :A # :B #)`). A pathname or stream has no frame. Gate: `printObjectStrDefuns`'
  `walkInstances` (`ClosRegistry.definesInstanceTypes`), so a program with only seeded conditions
  keeps its two-argument leaf. Pinned by ci-spec `print-object-nested`.
- **`print-object`'s system method walks too** (`%print-object-default` -> `%pos-default`), but does
  not route the instance it was handed (the STREAM-parameter recursion above). Of a condition it writes the report
  under a nil `*print-escape*` (`ClosRegistry.printObjectDefaultReports`), which costs only a program that calls or
  names `print-object` or has a method a condition runs that is not the last: `call-next-method`, `:before`,
  `:after`, `:around`. `%pos-defaults`
  makes a cycle through a method end in `#` (SBCL exhausts the stack).
- **A `print-object` method defined BELOW its first use renders the built-in text for the earlier
  print on all four backends** (pinned by the per-backend `*PrintObjectMethodDefinedBelowItsFirstUse`
  tests and `clos-print-object-method-defined-below-its-first-use`): the branch guard skips the
  not-yet-assigned body and the hoisted system default renders the raw text, as the interpreter and
  CL answer. no-applicable-method was rejected because the repro must PRINT; the NPE / wasm cast
  trap it replaced is a condition no program can act on.
- **`print-unreadable-object` expands in Pass 2, after the prelude's selection**: the name `:type` writes
  is the prelude's `%printed-type-name`, selected by the surface form
  (`LispPreludeLibrary.referencedBySurfaceForm`: a `:type` that is no literal nil, or the generic-function
  protocol, whose `print-object` methods write one) and rooted by `LibraryDefunPruner.SYNTHESIZED_ENTRIES`.
  - `:type`, then `:identity`, are evaluated once, whichever is written first, behind the object and the
    stream and before the stream is refused or anything is written (SBCL 2.2.9); of two, the first counts. A
    literal option is read at expansion.
  - The separating space is written only when the form has a body (SBCL writes `#<D >`, against CLHS);
    `:identity` prints NO address. **What is written is `type-of`'s answer, printed as the value it is**
    under `*print-escape*` (`%pc-type-name`, `.kb/pretty-printer.md`): `#<|a b| ...>`, `#<QURI:URI ...>` under
    `prin1` and `#<URI ...>` under `princ`, `#<(SIMPLE-VECTOR 3) ...>`.
  - **The defun has three forms, by the values it can meet** (`LispPreludeLibrary.printedTypeNameSource`):
    `%obj-type` where every such form is over an instance (`LispMacroExpander.mayWriteTypeNameOfAnyObject`: the
    unchanged parameter of a method on a class with no other values), the designator for any value, and
    `type-of` where the program can also come to hold an array (`mayHoldAnArray`: it reads, or names an array
    type, an array operator or a library function answering one). The array arms of `type-of` are 1.4 KB
    of a `--no-wasi --optimize=size` module and 3 KB at the default level; in a program evaluating quoted forms
    8 and 18 KB, since they name the array operators whose wrappers it then carries. An array a host hands to a
    program with none of these prints as `T`, but on the interpreter. Pinned by
    `LispPreludeLibraryTest#anUnreadableObjectsTypeIsReadByWhatTheObjectMayBe`.
  - **One defun, not the name's code at each site** (2026-12-25, raw / gzip -9): one typed site 28,486 /
    10,874 -> 23,393 / 9,091 (`--no-wasi --optimize=size`: 17,918 / 7,913 -> 14,222 / 6,367), three 32,144 /
    11,426 -> 25,070 / 9,606.
  - **The type's symbol, not a text cut off the tag's** (same day; default level, then
    `--no-wasi --optimize=size`): one typed site 21,364 / 8,719 -> 20,358 / 8,271 and 12,970 / 5,977 ->
    11,244 / 5,144, a program calling `type-of` 38,821 / 13,820 -> 35,655 / 12,561 and 25,686 / 12,231 ->
    23,648 / 11,087; the hello-clack Worker 400,038 / 189,903 -> 399,854 / 189,813, hello-ningle 847,317 /
    380,062 -> 846,756 / 379,767, httpbin 101,293 / 50,906 -> 101,144 / 50,837, `spring-di` at size 1,130,367 /
    637,907 -> 1,130,123 / 637,826. A program holding no instance keeps its bytes. Grown: one whose
    typed site can meet an array, by the array arms, 12,971 / 5,418 -> 13,749 / 5,624 and 12,581 / 5,285 ->
    13,230 / 5,506, and one that switches packages too, 49,047 / 21,566 -> 49,559 / 21,944 and 36,505 / 19,362
    -> 36,882 / 19,716.
  - **Trap: a `char` in spliced Lisp** makes a program evaluating quoted forms carry the wasm array wrappers
    (+17,494 B, +7,592 at `--optimize=size`); `%string-code`, `%substring` and `string=` do not.

## Short-form `:method-combination`
NAME in `ClosRegistry.SHORT_FORM_COMBINATIONS`, or one `define-method-combination` defined; any
other is REJECTED at `defgeneric` time. `registerDefgeneric` records the option BEFORE the inline
`(:method ...)` clauses expand.
- Legal qualifiers: the NAME and `:around`; short-form primaries have no `call-next-method`
  (CLHS); an `:around`'s next is the combined form (`shortFormEffectiveMethod`). **A qualifier
  the combination does not recognize is judged AT CALL, not at `defmethod`** (`invalidQualifierMethod`
  in the dispatcher's branch): `:before`/`:after`/an unqualified method under a short form and any
  unknown qualifier under either combination are accepted where defined; a call whose applicable
  methods include one signals `error` (SBCL 2.2.9; ANSI objects
  `defgeneric-method-combination.*.10-.13`), an inapplicable one is ignored. `combines()` includes
  every short-form generic for this. Residual: SBCL also signals for an inapplicable invalid method
  on a built-in TYPE specializer (`(fixnum)`); here applicability decides.
- No applicable primary method is the ordinary error, NOT an empty `(progn)`: an empty `(and)`
  answers `t` and an empty `(+)` zero, hiding a missing method. The error comes **before any
  `:around` method runs** (CLHS 7.6.6.2; SBCL `no-primary-method-error`).

## MOP boundary — what is IN
`find-class` AND `class-of` answer a memoized `standard-class` or `built-in-class` instance on all
four backends, `eq` to each other.
- **Interpreter**: `ClosRegistry.classMetaobject` / `builtinClassMetaobject`. Seeding is lazy
  (`ensureMopClassesSeeded()`) — **NEVER seed unconditionally**: that joins every runtime dispatch
  table and once pushed the ci-spec corpus over the JVM 64 KB method ceiling.
- **A class defined again keeps its class object** (CLHS 4.3.6): the interpreter's `outdateMetaobject`
  sets it aside and the next `classMetaobject` refills it in place; the compile paths have only the
  last definition's. ci-spec `defclass-answers-the-class-object`. Slots and instances: "A class
  defined again".
- **Compile paths**: gated on the program referencing `find-class` OR `class-of`, the chunked
  `%class-meta-table%` plus `%find-class`. The public `find-class` defun is injected only when the
  program references it without defining it.
- The internal `%class-designator` serves the light consumers (`type-of`,
  `print-unreadable-object :type`, the no-applicable-method message, `%json-out-instance`), which
  drag no metaobject runtime in.
- **On wasm the type tests of `%class-designator` are one function a program shares**, and so is
  what `class-of` does with their answer: `%class-designator-runtime`, `%class-of-runtime`
  (`LispMacroExpander.classDesignatorRuntimeWrapper`, `classOfRuntimeWrapper`), injected where the
  program spells two sites of either operator, two of `class-of`, as `%close-runtime` is. The gate
  counts dead sites too, so a helper left with one caller goes back into it whatever its size, at
  every level (`WasmInliner`'s `shared`); a program of one site compiles to the same bytes. The
  JVM's sites keep the tests.
  - Measured 2026-12-25, raw / gzip -9: a site, five against four in one defun, `class-of` 146 ->
    2 B and `%class-designator` 50 -> 2. The Workers: httpbin 111,744 / 52,634 -> 111,424 /
    52,443, hello-clack 461,773 / 199,258 -> 460,576 / 198,612, hello-tiny-routes 480,428 /
    207,637 -> 479,176 / 207,058, httpbin-clack 468,803 / 202,582 -> 467,349 / 201,900,
    hello-ningle 973,900 / 399,974 -> 972,127 / 398,940, httpbin-ningle 982,096 / 403,899 ->
    980,299 / 403,163. The 35 ci-spec cases of two sites or
    more: 7,536,950 / 2,278,747 -> 7,508,094 / 2,270,873 at the default level, 3,885,597 /
    1,821,555 -> 3,872,124 / 1,815,467 at size.
  - Larger: `class-designator-keeps-the-tag-view` alone (3,373 -> 3,386 B, 3,405 -> 3,445 at size),
    four sites each over a value of a known class, where the fold left a name or two of the chain.
- **The built-in class set is TWO lists and ONE narrowing.** `BUILTIN_CLASS_NAMES` is what
  `class-of` can answer (incl. the standard stream classes, `.kb/gray-streams.md`, and
  `VALUE_LAYOUT_CLASS_NAMES`); `FIND_CLASS_ONLY_CLASS_NAMES` is the rest of the CL lattice, reachable
  by NAME only because every value has a narrower answer. The narrowing is ARRAYS:
  `%class-designator` answers `T`, `class-of` `string` for a character vector however it is held
  (fill pointer, adjustable, displaced), `bit-vector`, `vector` at rank 1 and `array` otherwise. Two
  emission sites, one dispatch: `LispMacroExpander.expandClassOf` and the interpreter's
  `classOfTypeName`; pinned by ci-spec `find-class-metaobject-substrate`.
  `type-of` is NOT this dispatch (still answers `(simple-vector 3)`).
- **`logical-pathname`, `restart`, `structure-class` are find-class-only classes no value is a direct
  instance of** (a logical pathname is the flat pathname, a restart a `(%restart ...)` record whose
  class is `cons` but whose `typep` is `restart`, a structure's class a `standard-class`;
  `structure-class` is a `standard-class` metaobject, as SBCL's). Each is a specializer, as are
  `random-state` and `readtable` (`isSupportedTypeSpecializer`). Why: ANSI's class lists name them,
  and one unknown name lost a whole form -- `class-precedence-list-foo` (a `defgeneric` with a
  `:method` per CL class: 71 `*-CPL` tests of `types-and-classes`, 66 passing since, interpreter
  included), `find-class.9`/`.10`, the aux `is-similar*` `random-state` method every chapter lost.
  On the compile paths the run-time `find-class` table and the run-time `subtypep` universe list
  the three only where the program QUOTES the name (`FIND_CLASS_QUOTED_ONLY_NAMES`): spelled was
  too wide (postmodern's variable `restart` grew its module 18 bytes), and a class `find-class`
  answers that the universe lacks made `(subtypep 'restart (find-class 'restart))` NIL T
  (`all-classes-are-type-equivalent-to-their-names`). ci-spec
  `standard-type-names-answer-literal-and-computed`.
- **`ClosRegistry.SUBTYPE_CLASS_NAMES` (`fixnum`, `simple-vector`, ...) are find-class-only classes
  too**, those of SBCL that `class-of` answers a wider one for: without them a method on one had no
  metaobject. "Quoted" is too wide for them, since the array and float runtime of nearly every program
  quotes them as type specifiers (hello-clack, httpbin-ningle): `askedClassNames` leaves out a type
  operator's operand, an `:element-type`, a compound specifier and the prelude's `type-of`. A specifier
  SBCL has no class of (`bit`, `unsigned-byte`, `base-char`, `atom`) stays a specializer without one.
- **The lattice is NOT copied into the metaobjects.** A built-in class metaobject has no slots and
  no superclasses; as a type specifier it means its NAME's set, so `typep`/`subtypep` hold the
  lattice once. Filling `direct-superclasses` would be a second copy that can drift, nest every
  built-in class's printed form four deep, and buy no ANSI test (`class-precedence-list` is ruled
  out by `.todo/715` §4).
- **`built-in-class` is a metaclass beside `standard-class`**: McCLIM's `record-presentation-type`
  asks `(typep (class-of x) 'standard-class)` to tell a CLOS class from a built-in one. SBCL's
  `system-class` and structure classes among the built-in names are `built-in-class` here.
  `ClosRegistry.isClassMetaobject`, `closer-mop:classp` and the name normalizations ask for `class`;
  `%slot-protocol-instance-p` asks for `standard-class`. `class` and `built-in-class` have no
  constructor.
- A count of ANSI ERROR lines naming a missing operator is an UPPER bound on the tests it wins:
  the built-in names were priced at 156 and won +41.
- **`typep`/`subtypep` take a class METAOBJECT wherever a type specifier is expected**: ONE rule
  ("an instance tagged as a `class` descendant continues as its slot-0 name"), three emission sites
  (`classMetaobjectDesignator`, AHEAD of the `t`/`nil` constant edges; `metaobjectNameNormalization`
  in `%typep-runtime` / `%subtypep-runtime`). A sequence result type reads one alike: `followedType` on
  the interpreter, the head of `%deftype-alias` compiled (emitted for a program that has class metaobjects
  and reads a sequence type at run time, a deftype or none; hello-ningle +19 B).
- `class` is a SEEDED class (`ClosRegistry.CLASS_NAME`), superclass of `standard-class`,
  `built-in-class` and `forward-referenced-class`, holding the five slots of every class
  metaobject. Never instantiated.
- **The method metaobject classes** (`ClosRegistry.METHOD_METAOBJECT_FAMILIES`): single-parent
  roots (AMOP's `metaobject`/`specializer` left out); `generic-function` descends from closer-mop's
  `funcallable-standard-object`. CL names are registered bare (`CL_TYPES`), closer-mop externals
  under `CLOSER-MOP:NAME` ("A RUNTIME class designator"). Each FAMILY seeds whole where a program
  names a member (`ensureMopClassesSeededFor`; compile paths: `seedMethodMetaobjectClassesNamedIn`,
  where a bare `method` counts only QUOTED -- a common variable name). `EMPTY_CLOS_REGISTRY` is never
  seeded.
  **Instances exist only under the generic-function protocol**: elsewhere a generic's value stays a
  plain function (trivia's `(etypecase fn (generic-function ...) (function ...))` takes the function
  arm), and `make-instance` of a seeded one is a run-time error, so a library carrying the call
  compiles -- but of `standard-method`, whose constructor joins alone (`makesMethods`: 8,558 -> 10,171
  raw where the protocol costs 170 KB, below). `funcallableTags()` is empty while every funcallable layout is seeded and the protocol is
  off. ci-spec: `clos-slot-options-and-metaobject-types`.
- **A trap from LAZY seeding**: a type SPECIFIER naming a MOP base class is itself a seeding trigger,
  or `(typep (find-class 'c) 'class)` as a first MOP form folds to nil.
- The built-in `T` class's name slot holds the boolean `t`, not the symbol, so the runtime `typep`
  universal-type arms match BOTH spellings (`universalTypeMatchTest`).
- **Metaobject slot order is a `%obj-ref` index contract** shared with the closer-mop shim — append,
  never reorder: class = name, direct-superclasses, direct-slots, effective-slots, finalized-p (the
  first superclass of a metaclass descending from `class` opens its layout whatever its place,
  `layoutPrefix`, for McCLIM's `(presentation-type-info standard-class)`); slot-definition = name,
  initargs, initform, type, readers, initfunction (5), writers (6), allocation (7: `:class` or nil =
  `:instance`; the compile paths' meta-table row carries it as an optional sixth element), `%location`
  (8, spelled apart from a user slot-definition class's own slots: "Slot locations").
- **Slot-definition classes**: `slot-definition` declares every slot; the children are slot-less, so
  the layout is unchanged. `standard-slot-definition` is the first superclass of both `standard-*`
  ones (`seedStandardSlotDefinitionClass`, AMOP's precedence; clsql typecases on it).
- **`:type`** reaches a driver-built definition as WRITTEN (`ParsedSlot.writtenType`, compound
  included: clsql's `(string 30)`), where the static `SlotSpec` keeps t. No `:type` written means no
  initarg, so a slot-definition class's `:around` reads nil as on SBCL.
- **`:initarg nil`** is accepted (clsql) and names no usable initarg: `(make-instance 'c nil 9)`
  leaves the slot unbound where SBCL fills it; `&key ((nil v))` is refused (`LambdaLists.parseKey`).
- **A plain view carries direct slots too**: the compile paths' 4th `%class-meta-table%` column,
  `(writers name)` referencing the effective row when the direct `SlotSpec` IS the effective one.
  Writers fill direct definitions only (AMOP 5.4.3; `ClosRegistry.slotWriters`).
- **`allocate-instance`**: every slot unbound, initargs ignored. Compile paths: `%obj-new` needs a
  LITERAL tag, so `allocateInstanceDefuns` (gated by `needsAllocateInstanceRuntime`) emits one arm per
  class, chunked into helper defuns. It does NOT seed the MOP classes; built-in and struct
  classes signal.
- `closer-common-lisp` is a resolver-level flat re-export (`.kb/packages.md`).

### Slot locations and methods on `allocate-instance` (McCLIM's dynamic slots)
McCLIM's `class-with-dynamic-slots` keeps a dynamic variable in each slot's storage, reached past
its own `slot-value-using-class`.
- **`slot-definition-location`** answers `%location`, the index `%obj-ref` takes; a class-allocated
  slot and a direct definition answer nil. `compute-slots` computes a new definition where an
  inherited one's location differs (the second superclass's slot under MI). Residual: a superclass
  added at run time (contextl's partial classes) changes `compute-slots`' order and not the static
  layout, so the location stops matching the storage.
- **`standard-instance-access`** is `%obj-ref` behind `%instance-location`: without the check a
  non-instance traps on WASM. An index past the slots stays unchecked (interpreter signals, JVM
  `ArrayIndexOutOfBounds`, WASM traps).
- **A method on `allocate-instance`**: the compile paths' generated defun moves to the stash's name
  (`builtinDefaultMethodName`) and becomes the dispatcher's fallback; otherwise it overrode the
  dispatcher and no method ran.
- **`make-instance`** calls `allocate-instance` when such a generic exists and the class has a
  `:metaclass` (`ClosRegistry.allocatesThroughGeneric`). Only McCLIM's and serapeum's
  `abstract-standard-class` define such methods in the cached Quicklisp systems, both on a user
  metaclass. Residual: a method on `standard-class` or an `eql` class is not reached from a class
  without a `:metaclass`; `class-prototype` calls the generic (SBCL's needs no allocation).
- `class-prototype` of a built-in class is a value of it. A defclass whose form seeds a class
  regenerates the class dispatchers BEFORE its driver runs (else `shared-initialize` had no arm for
  the seeded metaclass). A generic function or method instance never fills through the slot-access
  protocol (`fillsThroughSlotProtocol`).
- **`closer-mop:ensure-class`** is `(eval (defclass ...))`: on the compile paths the `eval` defines
  no class, so `find-class` signals — the class set is fixed there (`doc/**/find-class.md`).
- **`forward-referenced-class`** is a seeded metaclass beside `standard-class`; a class with one among
  its superclasses is not finalized (`%mop-waits-for-a-class-p`). Defined at last it stays the object
  its subclasses hold, also when moved to another name first (McCLIM's `record-presentation-type`):
  `%mop-existing-class`, `%mop-change-metaclass` (`change-class` on the interpreter, a no-op on the
  compile paths: `change-class` in the runtime would give every `:metaclass` program its arms),
  `ClosRegistry.moveDescendants`. Residual: a slot the definition brings is not in those
  descendants' layouts. SBCL 2.2.9 agrees.
- **A method on `compute-slots` adding a slot** (ESA's `modual-class`) gets storage
  (`absorbComputedSlots`, the `%ABSORBED-SLOTS` of "Layered classes"). A method on `make-instance`
  (`constructsThroughGeneric`) sees literal and computed calls. ci-spec standalone
  `compute-slots-and-make-instance-methods-of-a-metaclass`.
- **`closer-mop:class-default-initargs`** over `ClosRegistry.defaultInitargs` (helper defuns on the
  compile paths). Readable exports with no operator: `compute-effective-method`,
  `specializer-direct-methods`, `specializer-direct-generic-functions`,
  `compute-applicable-methods-using-classes`.
- Pinned by ci-spec standalone `slot-locations-and-allocate-instance-methods` (SBCL 2.2.9 `sb-mop`
  agrees) and `LispEvaluatorTest.closerMopShimAnswersOverClassMetaobjects`.

### The metaclass protocol (Phase B) and the MOP widening
A `defclass` with `(:metaclass M)` (`M` descending from `standard-class`) keeps its full static
expansion plus ONE `%ensure-class-with-metaclass` driver call as its last form. Unknown CLASS options
become metaclass initargs whose value is the option TAIL (AMOP, SBCL's `(cdr option)`): any symbol
as option name, a dotted tail allowed (contextl's deflayer). Unknown SLOT options ride the canonical
spec plist as `direct-slot-definition-class` initargs. ci-spec `defclass-metaclass-protocol`.
- The driver and system defaults are Lisp (`macro/mop-protocol.lisp`, `MopProtocol.forms()`),
  SELF-CONTAINED over the `%obj-ref` index contract, defMETHODs only so user hooks defined before
  OR after merge. `finalize-inheritance` runs EAGERLY at definition time (divergence).
- Compile-path gate (`usesMetaclassProtocol` / `namesMopBaseSuperclass`) PREPENDS the protocol
  before the reference scans, so the driver's own `find-class` switches the metaobject runtime on.
  `%register-class-metaobject` prepends so the driver-built instance shadows the plain view.
- **`ensure-class-using-class` routing**: the driver passes the EXISTING driver-built metaobject (nil
  first), so a user `:around` fires on REdefinition, per AMOP. `:direct-superclasses` crosses as
  NAMES, resolved after user `:around`s may munge the list. "Existing" is the protocol's own
  `%mop-ensured-classes%`, deliberately NOT find-class.
- **Metaobject instances fill through the chain**: mop-protocol.lisp's `shared-initialize`
  primaries make every metaobject class one `initializesThroughMethods` answers for, so a user
  `initialize-instance :around`'s MUNGED initargs take effect and a `:before`'s reset of a supplied
  slot (dao-class's `direct-keys`) is overwritten, as in CL.
- **Class REdefinition** reinitializes the SAME metaobject and re-finalizes. **Divergence**: the
  INTERPRETER redefines; the COMPILE paths keep the LAST definition in the static tables
  (`classDefunSlots` nil-s the earlier constructor: two same-name defuns in one class file are a JVM
  ClassFormatError) while BOTH driver calls run. A slot whose INDEX changes poisons `slotPositions`.
  The interpreter registers a redefinition with the PREVIOUS metaobject's class allocations
  (`withPreviousSlotAllocations`) before its driver runs (contextl's singleton
  `reinitialize-instance :after`; spx's `class1`: 1 vs SBCL 2 otherwise).
- **Slot-definition contract: index 5 = INITFUNCTION** (append-only). The driver builds each spec
  with `list` — fresh cells per evaluation, because mito's add-referencing-slots `rplacd`s into
  them. Materialized plain views answer nil (quoted data cannot carry a thunk).
  `class-direct-subclasses` on the interpreter reads the metaobject memo FIRST (a user `:around`
  may have INJECTED a superclass); compile paths: helper defuns.
- **Metaobject slots are read/written BY NAME, never by `%obj-ref` index**: a user slot-definition
  class may inherit the base with its own mixin FIRST (mito's `table-column-class`). The index
  contract holds only for code that CONSTRUCTS seeded-layout instances.
- **Injected direct superclasses reconcile the STATIC registration**: the driver-built metaobject is
  the truth, so `evalDefclass` re-registers from `widenDefclassToMetaobjectSupers` (injected supers,
  `:initarg`s an `:around` pushed onto specs that declare none, `:allocation :class` via
  `reconcileSlotAllocations`) and `UserMacroExpander.widenMetaclassDefclasses` rewrites the emitted
  form the same way on the compile paths. The `:around`'s contains-checks make re-running it
  idempotent. On the interpreter the re-registration comes AFTER the driver, so `evalDefclass`
  re-runs `finalize-inheritance` when allocations widened (`widensSlotAllocations`; contextl's
  `special-class`). The canonical spec passes `:allocation` ONLY when written
  (`ParsedSlot.allocation`: contextl's singleton `:around` would signal on an `:instance` default),
  and a class slot's initform is the WRITTEN one (`ParsedSlot.cellInitform`) for `:reinitialize t`.
  Residual: a plain view's `slot-definition-initform` of a class slot is the cell symbol.
- **A driver-built class with no direct superclasses defaults to `(standard-object)`** (AMOP);
  `standard-object` resolves through find-class ONLY. A `defclass` WRITING it as a superclass drops
  it (layout, ancestry, CPL unchanged) and refuses it ahead of another superclass (SBCL's precedence
  error) or twice. Residual: `class-direct-superclasses` of a plain class answers nil.
  `STANDARD-OBJECT`/`STANDARD-CLASS` are in `PackageRegistry.CL_TYPES`, since the compiled
  `%find-class` matches SPELLINGS.
- **The synthesized `shared-initialize` system default FILLS**: mito's `make-dao-instance` is
  `allocate-instance` + `(shared-initialize obj nil initargs)`.
- **`slot-exists-p`**: true when the layout declares the slot, regardless of boundness.
- **An AMBIGUOUS literal slot name outlines onto the shared runtime dispatch**
  (`expandAmbiguousSlotRead`/`Set`): six such reads in `finalize-inheritance` crossed the JVM 64 KB
  limit at ~250 layouts.
- The end-to-end `(ql:quickload '("mito-core" "dbd-postgres"))` + DAO CRUD run is manual on the
  interpreter, the JVM and the WASM component.

### Definition-time method construction (Phase C)
postmodern's `build-dao-methods`: `(funcall (compile nil `(lambda () ,code)))` with nested
`defmethod`s carrying a class METAOBJECT as a literal specializer.
- The evaluator's `compile` built-in folds the metaobject literals of a no-argument definition
  containing a defmethod (`macro/MopEvalCapture`). **Load-bearing ordering**: valid during
  finalization only because the driver registers the metaobject BEFORE `finalize-inheritance`.
- The compile paths' macro-time evaluator records the body (`setMopEvalSpliceSink`); the folded
  forms are spliced right after the triggering defclass.
- Run-time re-execution: the generated `compile` runtime (`macro/CompileRuntime` +
  `compile-runtime.lisp`, in the native-image resource-config) answers a do-nothing function for a
  defmethod-containing definition, else `eval`s — so a method-defining form built from RUNTIME data
  is silently absorbed, the one soft edge. `coercesBuiltLambda` (lisp-unit's `run-code`) counts as a
  compile reference; an ordinary `(coerce f 'function)` stays eval-free. A method under a false
  definition-time guard falls through like a nested method, matching the interpreter.

### Precompiled definitions (`CompiledTemplates`)
The compiled `eval` binds a runtime lambda's parameters positionally (`.kb/eval-runtime.md`), so
contextl's layered-function caller `(compile nil `(lambda (&rest rest) ...))` answered NIL. A
definition the program's own definitions compile is therefore compiled ahead:
- The macro-time `compile` records every method-free definition (`setCompiledTemplateSink`);
  `UserMacroExpander` emits `%register-compiled-template` ahead of the form whose REPLAY compiled it.
  The PATTERN has a hole for each non-literal datum and `(%template-gensym% k)` for other uninterned
  symbols (a match binds distinct k to distinct symbols, so definitions are alpha-equivalent). A bare
  symbol is spelled `cl-user::` unless `cl` owns it, since the registration is read in its package.
- compile-runtime.lisp's `compile` calls the first match's factory on the hole values (`%template-match`);
  anything else is still evaluated (`CompileRuntime.globals()`).
- Pinned by `ContextlE2eTest` on the three compile backends.

### Funcallable instances (`closer-mop:funcallable-standard-class`, djula's templates)
An instance of a `closer-mop:funcallable-standard-object` descendant IS a function (`functionp`,
`typep` of `function` and `compiled-function`, `function` specializer; a class specializer still ranks
first), and its class a `subtypep` of both, `generic-function` included. Against SBCL 2.2.9 identical
but for the printed instance and the condition an unset instance signals.
- **Seeding is lazier than the MOP base's** (`ensureFuncallableClassesSeeded`,
  `FUNCALLABLE_CLASS_SPELLINGS`, `seedMopClassesNamedBy`), under the names closer-mop exports, as the
  slot-definition classes are. **The closer-mop shim is no mention of them**: `namesFuncallableClass` skips its
  `set-funcallable-instance-function`, which tests `%obj-p` and `functionp` because a type test of the
  class would seed it in the walk. The two classes' table rows cost a program that only loads the
  library 2,296-3,083 B raw / 471-528 B gzip of wasm (ci-spec `classes-made-at-run-time`,
  `slot-access-protocol-methods`, 2026-12-25). Residual: a name forged at run time
  (`(find-class (intern "FUNCALLABLE-STANDARD-OBJECT" :closer-mop))`) finds the class on the
  interpreter alone, as `standard-method`'s family does.
- A metaclass descending from FSC APPENDS FSO to the superclasses (AMOP's default), after the
  declared ones so the layout prefix stays.
- **Storage**: `LispLayout.asFuncallable()` adds two cells past the declared slots,
  `FUNCALLABLE_CELL` (-2) and `TAIL_CELL` (-1, a Gray input stream's pushback), counted from the end
  so a change-class target's reserved room keeps the index; `becomeLayout` carries the last TWO cells.
- `set-funcallable-instance-function` wraps a funcallable instance in a lambda, so the cell always
  holds a plain closure and every backend unwraps ONE level.
- **Calls**: interpreter `LispEvaluator.apply`; JVM `JvmFuncallableInstances` (tested only on the
  not-a-function path, so a function value pays nothing); WASM `WasmFuncallableInstances` (prologue
  arm after the closure test; `_apply` needs none). Every arm is gated on
  `ClosRegistry.funcallableTags()`, so a program with no funcallable class is byte-identical.
- Residual: an unset instance signals the not-a-function type-error (SBCL
  `unset-funcallable-instance-function`).
- Pinned by ci-spec standalone `funcallable-instances-call-their-installed-function` (standalone: the
  arm joins every dispatcher of its program).

### Classes made at run time (contextl's layer contexts)
A class metaobject made AFTER the static tables were built (contextl's `adjoin-layer-using-class`)
has no tag, layout or ancestor set. Works on all four backends:
- **Its instances** are `%DYNAMIC-OBJECT%`s (`ClosRegistry.DYNAMIC_OBJECT_TAG`, LAYOUT ONLY):
  slot 0 the class metaobject, slot 1 its memoized CPL. No slots of their own.
- **"Made at run time"** = a metaobject `find-class` does not answer for its own name
  (`ClosRegistry.isDynamicClassMetaobject`); an anonymous one is the EMPTY type to the type tables.
- **The runtime** is Lisp (`macro/dynamic-classes.lisp`, `DynamicClasses.forms()`), prepended on the
  compile paths when the program has a `:metaclass` defclass AND an `allocate-instance` reference
  (`ClosRegistry.enableDynamicClasses()`); the interpreter loads it at the first such class
  (`ensureDynamicClassesLoaded`). Every other program is byte-identical. It uses no prelude defun (a
  prelude splice ran before the prepend).
- **Dispatch** (`withDynamicDispatchArm`, standard combination only): with a dynamic argument each
  method's entry is computed at run time (`dynamicMethodEntry`) and `%dynamic-dispatch` combines:
  one insertion sort (`%dynamic-sorted`), one fold into a function (`%dynamic-effective-method`).
  The entry's `(%find-class 'C t)` names the REGISTERED spelling (`registeredClassSpelling`): the
  normalized `PKG::NAME` is absent from the compile paths' table for an exported name. Not the public
  `find-class`: `(setf find-class)` changes no specializer. The interpreter has `%find-class` from
  the load of this runtime on only: a row in `InternalCallShapes` would cost every compiled program
  that function's tail calls.
- **class-of** reads slot 0; class tests and both runtime typep shapes consult the CPL;
  **subtypep** goes to `%dynamic-subtypep`; **print-object** routes the dynamic tag when a method has
  a class specializer (`ClosRegistry.printObjectTags`).
- Residuals: `make-instance` of such a class and its slots are out; a short-form combination generic
  has an arm under the generic-function protocol only; a `call-next-method` past the last user primary does not reach a built-in default.
- Pinned by ci-spec standalone `classes-made-at-run-time` (standalone: the arm joins every dispatcher
  with a class method).

### The slot-access protocol (contextl's special slots)
AMOP 5.5 on all four backends: with a method on (or a call of) `closer-mop:slot-value-using-class`,
its `setf`, `slot-boundp-using-class` or `slot-makunbound-using-class` (`SlotProtocol.isProtocolGenericName`;
ci-spec `slot-access-generics-called-with-no-method`), slot access and the accessors of an instance of
a `:metaclass` class call the four generics.
- **The runtime** is Lisp (`macro/slot-protocol.lisp`, `SlotProtocol.forms()`). The system methods
  read storage through `%slot-value-runtime`/`%slot-value-set-runtime`, NEVER through `slot-value`,
  whose expansion would route back. Compile-path gate `namesSlotProtocolGeneric`
  (`ClosRegistry.enableSlotProtocol()`); the interpreter loads it at the first such `defmethod` or
  stub call (`ensureSlotProtocolLoaded`, `SlotProtocol.ENTRY_NAMES`). Every other program is
  byte-identical.
- **Routing** (`slotProtocolRoute`): the static half is the `...Direct` builder, never the surface
  form again (that would expand forever). Generated accessors of a `:metaclass` class route
  (`protocolReadBody`/`protocolWriteBody`) when the gate is on as the class is defined.
- **Construction** (`ClosRegistry.fillsThroughSlotProtocol`): CLHS 7.1.4 through the protocol, in
  SBCL's order (`%slot-protocol-fill`). With an initialization generic it is the CHAIN FILL, so a user
  `shared-initialize` that never calls the next method (contextl's on `special-object`) is the only
  fill, as in CL.
- **An inherited initform**: a plain superclass's slot is a plain view with no initfunction, so a
  protocol-filled class runs `%slot-protocol-inherit-initfunctions` after its driver. SBCL 2.2.9 agrees.
- Residuals: a class with `:default-initargs` in its precedence list keeps the constructor fill
  (`markDefaultInitargs`; driver-built initfunctions know no default initargs) then re-fills (extra
  writes, same values); a COMPUTED-class `make-instance` with no initialization generic keeps the
  constructor in its compiled arm; `slot-exists-p` is not routed; an interpreter accessor defined
  before the first protocol method is not routed; an inherited plain class's accessor is not routed
  for a `:metaclass` subclass instance.
- Pinned by ci-spec standalone `slot-access-protocol-methods` (SBCL 2.2.9 `sb-mop` agrees) and
  `ContextlE2eTest` (special slots, `dletf`, captured dynamic environments).

### The generic-function protocol (method metaobjects at run time)
On all four backends (`macro/generic-functions.lisp`, `GenericFunctions`): `ensure-generic-function`,
`add-method`/`remove-method` (generics, so contextl's `:after` methods merge), `find-method`,
`compute-applicable-methods`, `ensure-method`, the readers, `intern-eql-specializer`.
- **The decision**: first-class generic function and method METAOBJECTS with a run-time method table
  the existing dispatchers consult, NOT a narrow `ensure-method` over the dispatcher. The consumers
  settled it: contextl makes generics with `:generic-function-class`, reads
  `generic-function-method-class` and applies the generic object; its layer GC is an `add-method
  :after` reading `method-specializers`; mito and rutils `add-method` a `(make-instance
  'standard-method :function <closure>)`, which no definition-time capture can serve. Every
  generic's value stays the compiled dispatcher.
- **Gate** (`usesGenericFunctionProtocol`): a program naming an operator (quoted data included:
  `(fboundp 'find-method)` answers t as on the interpreter) or a `defgeneric` with
  `:generic-function-class`/`:method-class`. Nothing smaller may open it: computed `fdefinition`,
  `find-class` and `make-instance` keep every function and class (one generic and one call 1,571 ->
  375,773 raw, `--optimize=size` 1,589 -> 173,773; 2026-12-25). The interpreter loads the runtime at
  the first operator or literal `make-instance` of a class it instantiates
  (`makesMethodMetaobject`); its loading stubs (`ENTRY_NAMES`) are
  unbound before that, or `add-method`'s dispatcher would stash a stub as its built-in
  default and recurse.
- **A generic function metaobject** is a funcallable instance memoized by name (`%gf-metaobjects%`);
  `%STATIC` holds the compiled dispatcher, and so does its function cell: a call through it costs the
  dispatcher's (interpreter, 2.7 vs 2.6 us; through a closure reading the slot 21). Interpreter:
  `defineDispatcher` puts each later dispatcher there, but where `set-funcallable-instance-function`
  installed another function (`metaobjectDispatchers`); SBCL's next method definition replaces that
  one too. `ensure-generic-function` installs it as the name's
  function, so a COMPUTED `fdefinition` answers it; the compile paths' direct calls, `#'g` and a
  literal `fdefinition` keep the compiled function.
- **Dispatch** (`withDynamicDispatchArm`): every dispatcher reads `(%gf-runtime-methods 'G)` first;
  nil keeps the compiled body. Otherwise entries are computed (`%class-key`, `%gf-runtime-entry`,
  `BUILT_IN_TYPE_RANKS` via `classKeyRanksForm`), `%gf-applicable` applies the row and
  `%dynamic-effective-method` combines. A run-time method's function is AMOP's `(args next-methods)`
  with method metaobjects as next methods (`%gf-next-method`).
- **The effective-method memo** (`%gf-effective-methods%`, `%gf-remembered`, `%gf-effective-method`):
  the function a call applies, in a tree by the generic and then each required argument's
  `%gf-argument-key`: the tag or type `%class-designator` names, or a `%DYNAMIC-OBJECT%`'s precedence
  list.
  - **Never remembered** (`LispMacroExpander.remembersEffectiveMethods`): a generic with a specializer
    that key does not decide (`eql`; `fixnum`, `vector`, `array`, `package`, the floats' subtypes: all
    outside `ARGUMENT_KEY_TYPES`), with a method below the top level or with a method combination, and
    every generic of a program defining a class twice. An `eql` specializer or a built-in class of a
    RUN-TIME method is met while the entries are computed: it makes a new `%gf-by-value%`, and what
    was computed meanwhile is not stored.
  - **What drops it**, whole (`%gf-forget`): `add-method`, `remove-method` and a `defmethod` after
    either (`%gf-table-set`); a `defmethod` or `defgeneric` at its place in the program (compile
    paths: behind the flags of `MethodGenerations.placeFlags`; interpreter: `defineDispatcher`); a
    class defined, defined again or finalized (`%mop-class-finalized`; interpreter: also after every
    `defclass`, `define-condition` and `defstruct`, `forgetClassPrecedenceLists`);
    `reinitialize-instance` of a generic, whose argument precedence order a generic made at run time
    asks for (a program naming it, `GenericFunctions.forms`). `change-class` drops nothing: the key is
    the instance's class of the moment.
  - **Order** is what keeps it right under re-entry and threads: a call reads the tree, THEN the row,
    then computes; a change writes the row, then leaves the tree behind. A call that began before the
    change stores where no later call looks; two that store at once lose a cell, never an answer.
  - Trap: the variable starts as nil, not as `(list nil)`. A top-level form that is not quiet
    (`compiler/RedefinedDefuns`) ahead of the definitions makes each later generic test whether its
    name still holds it, 2.3-2.9 KB of wasm.
  - Measured on contextl's figure editor, CPU per run (200 updates) of each half, 2027-01-01: JVM
    130-150 -> 10-11 ms, wasm 174-196 -> 27, interpreter 1060-1440 -> 184-260; 1000 runs of a half take
    10, 27 and 250 s. Sorting was not the cost: 85% of the JVM's time was `%find-class` under the
    runtime's own `slot-value`s of metaobjects, which the slot-access protocol routes. So no dispatch
    reads a metaobject by name on the way to the memo, and `%slot-protocol-instance-p` asks the
    metaclass's tag (2.7 times on its own). What is left is the program's slot access, `class-of`'s scan
    of the class table first.
  - Wasm got smaller with it (default level, raw): `fe` 584,886 -> 567,797 (gzip 179,838 -> 178,482),
    ci-spec `generic-function-protocol` 230,454 -> 222,979, `classes-made-at-run-time` 171,958 ->
    168,782.
- **Method combinations** (`hasDynamicDispatchArm`): under a short form the arm answers the whole call
  (`%gf-short-form-dispatch`), errors included, so nothing falls through to the compiled body;
  `and`/`or`/`progn` run one method after the other, any other operator is the function the entries'
  values go to. One `define-method-combination` defined (a short-form definition too) runs its function
  where the dispatcher is generated: `add-method`/`remove-method` record, and a call one of the recorded
  methods applies to signals (`withRuntimeMethodsRefused`, `%gf-check-combination`), any other runs the
  compiled body.
- **One method per qualifiers and specializers, whichever came last** (AMOP `add-method`: an agreeing
  method is removed first; CLHS `remove-method`). A compiled method cannot leave its dispatcher, so the
  generic's ROW (`%gf-runtime-method-table%`) says it is out: `METHOD` added, `(METHOD)` the compiled
  one of its qualifiers and specializers out, `(METHOD . t)` added where there may be one. Out is
  recorded by qualifiers and specializers, not by method: over ONE call, entries of one qualifier and
  equal keys have the same specializers, so the arm needs no table of the compiled methods and a program
  naming neither `find-method` nor `compute-applicable-methods` stays without one. That holds only while
  a key is a class's position: a struct specializer takes `%class-key` too once a row is there (its
  static rank says nothing of an ancestor's).
  - An out method with nothing left to run: the arm answers `%gf-no-applicable-method` itself, the
    compiled body would call what is out; a shadowed built-in is the arm's least specific entry
    (`fallbackEntry`) for the same reason.
  - **A `defmethod` that runs after a change is the generic's method again**: `%gf-method-defined` drops
    the row's elements of its qualifiers and specializers. The interpreter runs it at each `defmethod`
    once the protocol is loaded; the compile paths behind a definition that a form naming
    `METHOD_SET_CHANGERS` can precede (`MethodGenerations.definedAfterRuntimeChanges`), and in place for
    one below the top level (`ClosRegistry.methodSetChanges`), so other protocol programs carry none.
  - `%STATIC-KEY` holds the NAME of the generic whose compiled dispatcher has the method, nil once it was
    removed or added again: that is what `method-generic-function` and `remove-method` of a `defmethod`'s
    value go by. The slot keeps its name: `METHOD_SLOTS` is in every program naming `standard-method`.
  - A writer generic is found under `%gf-key`'s `%setf-` symbol, never by the `(setf g)` list, which a
    compiled `fboundp` resolves only in a program that computes such names itself.
- **A `defmethod` reaching `add-method`**: on a generic whose `defgeneric` named a metaobject class,
  each `defmethod` is followed by `%gf-static-method-added` (`LispMacroExpander.staticMethodAdded`),
  which clears the row for it instead of joining it. contextl's layer GC clears its caches there.
- **An eql-selected argument takes the run-time combination** whenever the arm exists and the
  generic combines: the static branch of a COMPUTED eql value admits only same-specialized methods,
  so contextl's `(eql (find-layer-class 'bar))` `:before` lost the class primary.
- **`make-instance` with a user method**: on the compile paths its dispatcher defaults to
  `%mop-make-instance`; `make-instance` is `NOT_SHADOWABLE`, so nothing else gave it a default.
- **A method function from a lambda expression** (`%gf-method-function`): its variables are gensyms
  and `%gf-call-next` goes in as a function OBJECT, so the definition spells no symbol of this
  runtime, which a precompiled definition would read in the program's package ("Precompiled
  definitions").
- **`find-method`, `add-method` and `remove-method` take the generic's function** (`%gf-designated`,
  `%gf-of-function`; Drei's `lisp-syntax-swine.lisp` removes a method through `#'name`). A compiled
  program without the table below finds the generic by the names of those it takes with `#'` (all where
  it asks for a function by name): `%gf-generic-names`, nil in any other. Both methods on `function`
  take a `standard-method` only: a metaobject is a `function` too, and `(add-method gf 5)` called itself
  forever. `find-method`
  searches `%gf-methods`: the metaobject's methods, then the `defmethod`s the dispatcher was generated
  from (`%gf-static-table`) but for those out, and signals on a specializer count that is not the
  generic's (CLHS; ci-spec `generic-function-protocol`). One such form in the ANSI suite's
  `universe.lsp` stood ahead of `*UNIVERSE*`: 491 tests in 16 chapters errored behind it (interpreter,
  2026-12-25).
- **`compute-applicable-methods`** sorts as `%dynamic-dispatch` does, newest first between equals as
  SBCL. `%gf-static-methods` (`LispMacroExpander.staticMethodsForm`) has arms only in a program
  naming `compute-applicable-methods` or `find-method` (they keep every generic alive). No dispatcher consults it, so
  a method on it changes only what its caller sees (McCLIM's `:around`, "Out of scope"). Once `ensure-generic-function` has installed the metaobject as the name's function, `#'name` is no longer the dispatcher the `%gf-static-methods` arms test with `eq`, so the Lisp side asks with the metaobject too (ci-spec `compute-applicable-methods-of-a-generic-with-a-run-time-method`). A function
  that is no generic answers nil where SBCL signals. Trap: the walk records a dispatcher under the
  normalized `PKG::NAME` while an exported generic keeps `PKG:NAME` (fset's `compare` answered 0
  when the two missed each other).
- **`:argument-precedence-order`** (`GenericInfo.precedenceIndexes`) orders both the static
  dispatchers and the run-time keys; contextl puts the layer argument LAST. Pinned by ci-spec
  `clos-defgeneric-defmethod-eql-dispatch` (`clos-apo`, SBCL agrees).
- **A `defmethod`'s value is its method's metaobject** (CLHS), the one `compute-applicable-methods`
  answers (`%gf-static-method`'s, one per method function). Compile paths: only under the protocol
  gate and only for a `defmethod` below the top level whose value can be used
  (`expandNestedDefmethod`, `effectBodyStart`: a `progn`/binding/`when` body's non-last form, a
  `tagbody`'s or `dolist`'s body and the top level discard it), so every other program is
  byte-identical; without the gate a compiled `defmethod`'s value is the method function, which
  nothing can tell apart but `print`. Interpreter: every `defmethod` answers one
  (`LispEvaluator.definedMethodObject`): a `standard-method` holding what needs no evaluation
  (qualifiers, lambda list, generic's name) until the protocol is loaded, which fills it
  (`pendingMethodObjects`), and a whole one from then on. **Trap: no Lisp evaluation at the
  `defmethod` before that.** Loading the
  protocol there gives every interpreted CLOS program the run-time dispatch arm, and evaluating its
  code moves the macro-time evaluator's expansion counters (`__mvN`), so a compiled program that
  names `method-qualifiers` and defines methods at macro time (ci-spec's
  `define-method-combination` and metaclass cases together) changed bytes. The interpreter's
  `%gf-static-method` memo is an identity map (`staticMethodObjects`), not the runtime's list. The suite's
  `(defparameter *m* (defmethod ...))` (`objects`, `find-method`, `compute-applicable-methods`)
  was a refusal naming no position until 2026-12-03 (the method body's global was missing: a
  `defun` in a definer's initform, [core-representation.md](core-representation.md)).
- **A `defgeneric`'s value is the generic function** (CLHS): its metaobject under the protocol, else
  `#'name` (`expandNestedDefgeneric`; one top-level form 1,663 -> 1,571 raw, the quoted name kept the
  function table). Only a value that can be used is emitted, as with `defmethod`'s, so other programs
  are byte-identical. Interpreter (`definedGenericFunction`): of a top-level form `#'name` even with the
  protocol loaded, since only a REPL reads that value.
- Residuals: a `defgeneric`'s value taken outside the protocol is no `(typep v 'generic-function)`, and
  the interpreter's taken before the protocol is loaded is not the later metaobject (`eq`; every
  operator takes it); a standard
  generic's `generic-function-methods` lists only run-time methods; a method on a type `find-class` has no class for
  (`unsigned-byte`, `atom`) has no metaobject, and asking a generic with one for its methods signals.
- Pinned by ci-spec standalone `generic-function-protocol`,
  `methods-added-and-removed-without-a-method-table` and, for the memo,
  `a-run-time-dispatch-answers-anew-after-every-change` (SBCL 2.2.9 + closer-mop agrees),
  `LispMacroExpanderTest#theRunTimeDispatchIsRememberedWhereTheArgumentsClassesDecideIt`,
  `LispEvaluatorTest#aClassDefinedAgainOrdersTheMethodsOfARunTimeDispatchAnew` and `ContextlE2eTest`
  (contextl's `test/layer-gc.lisp`).

### Layered classes (contextl's `define-layered-class`)
On all four backends: layered accessors, partial classes, special slots a later definition adds.
- **Partial classes**: each `define-layered-class C :in L` puts an ANONYMOUS slot-carrying class per
  layer in front of C's direct superclasses. `widenDefclassToMetaobjectSupers` reconciles the static
  side: `%ABSORBED-SLOTS` and `%STATIC-SUPERCLASSES` (also mito's injected superclasses). **The
  driver keeps the WRITTEN superclasses**: handing it the widened list gave contextl
  `(partial-object)` instead of `(info-mixin)` and lost the class a layer adds.
- **The metaobject side** (mop-protocol.lisp): `finalize-inheritance` finalizes an unfinalized
  superclass first and takes `compute-slots` (a generic; merges a slot two classes define, CLHS
  7.5.3); `%mop-refinalize`. A redefinition re-primes the `find-class` memo BEFORE
  `reinitialize-instance`, else `class-of` answered the plain view and contextl's singleton `:after`
  wrote a special slot's cell directly (spx's `layer3`).
- **`:default-initargs`** (CLHS 7.1.3) along the precedence list (`%MMI-APPEND-DEFAULTS`).
- **`slot-definition-name` is the slot's own symbol**, not the base name homed in `cl-user` (a
  precompiled accessor's `'name2` never matched). Pinned by ci-spec `slot-access-protocol-methods`
  (`sap-other::v`).
- **MI refinement over an exported class name**: `miBranchRep` keys normalized names.
- **`call-next-method` a macro builds**: the interpreter expands the body's user macros first when
  it names `call-next-method`/`next-method-p` (`withNextMethodMacrosExpanded`). `#'call-next-method`
  as a VALUE is a closure; it, `funcall` and `apply` of it pass the original arguments when given
  none, as in SBCL.
- Residuals: a layered class defined inside a function or an `eval` (no static side on the compile
  paths).
- Pinned by `ContextlE2eTest` (demo3's classes, a special slot added to an existing instance,
  `slot-value-using-layer`, the figure editors' `call-next-method`).

### A class defined again (CLHS 4.3.6)
- **The classes below it are expanded again right behind it**, superclasses first, from their last
  `defclass` form (`ClosRegistry.outdateDescendants`, `nextOutdatedDefinition`); an accessor a method
  of the program replaced keeps that method (`outdatedClassForms`), and the metaobject of a class with
  a `:metaclass` is left to `%mop-refinalize`. An accessor only the earlier definition made is removed
  (`removeReplacedAccessors`), known by its parameter `__obj`.
- **Only another storage makes instances obsolete** (`ClassInfo.sameStorageAs`: the same slots in the
  same order, each local or shared in both), as in SBCL: a new initform, superclass or default calls no
  `update-instance-for-redefined-class`.
- **Interpreter**: an instance is updated where one of its slots is next accessed
  (`LispEvaluator.upToDate`, by the layout object a definition replaced), so several definitions update
  it once, as in SBCL. The dispatchers are defined once for all the classes below
  (`defineClassDispatchers`): 100 subclasses under 200 generics, 6.9 s -> 2.4 s. **Residual**: the raw
  printer (`LispInstance.render`) updates nothing, so an instance no access has reached since the
  definition prints its old slots, `#<CA :C 3 :B 5>` for the compile paths' `#<CA :E 7>` (2026-12-26);
  `%obj-print-frame` and `%slot-values` do update.
- **Compile paths: an earlier definition is a hidden subclass of the class** (`ClassGeneration`,
  `NAME%GENERATION-n`), so an access compiled for a layout is right whichever instance it meets; no
  single layout has the slots of both. The later definition sets a flag as it runs, whatever makes an
  instance picks the definition by it (`byGeneration`: `make-instance`, `allocate-instance`,
  `change-class`), and the definition moves the instances recorded so far (`%GENERATION-INSTANCES%`)
  over, oldest first, one definition at a time. A slot name some definition lacks has no place of its
  own (`isGenerationalSlot`): the instance's layout, its own definition's, has it or not, and a
  class-allocated one goes by the tag (`classSlotReadDispatch`); a class-allocated slot shared again behind a
  definition that did not share it has a global of its own (`sharedCellVar`), so it starts anew.
- The hidden class prints and answers `class-of` / `type-of` as the class, stays out of every table
  keyed by a class's NAME, and has an exact-tag dispatch branch where its precedence list selects other
  methods (`miRefinement`). Dispatch narrowing is off in such a program. `%class-designator` answers the
  class's NAME for its instances, as for a stream, never the class's tag: a reader takes a designator that
  is not the instance's `%obj-tag` for a type name (`type-of`, `print-unreadable-object`).
- **A definition below the top level**: no place in the program separates it from the earlier one, so
  the accessors find their slot by name (`accessorsServeBothDefinitions`), one only the earlier
  definition has stays and signals once the slot is gone, and a definition further on updates the
  instances of every one it may meet (`generationsLiveAt`). The flags only go forward: a form run again
  after a later one does not bring its slots back. Until the form runs, `%GENERATION-INSTANCES%` holds
  every instance, for good if it never does.
- **The last definition holds from the start**, its accessors too (`holdsFromTheStart`), for a
  condition, a `:metaclass` class (below), a class that waited for a superclass, a funcallable one and
  a class below any of them; the metaobject and `subtypep` answer it for every class, and so does the
  run-time dispatch, whose keys are positions in the metaobject's precedence list.
- **SBCL 2.2.9 differs from CLHS 4.3.6.1, which this follows**: it fills an unbound slot both
  definitions have and lists it as added, and leaves an unbound dropped slot out of the discarded ones;
  and it removes the accessor's method even where a `defmethod` of the program replaced it.
- A program that defines no class twice compiles to the same bytes. One that does (two classes, one
  redefinition, `--optimize=size`): wasm 4,186 -> 5,458 raw, 2,170 -> 2,700 gzip -9; jar 11,310 ->
  14,074 (2026-12-25).
- Pinned by ci-spec standalone `a-class-defined-again` (SBCL 2.2.9 agrees) and
  `json-of-slots-the-instance-does-not-hold`.

### Instance updating of a `:metaclass` class
A redefinition changing such a class's local slots, or `make-instances-obsolete`, updates existing
instances through `update-instance-for-redefined-class` (contextl's special slots).
- **Interpreter**: `LispEvaluator.trackInstance` weakly tracks every instance of a `:metaclass`
  class; after the outermost `defclass` (`classDefinitionDepth`) affected instances move by slot name
  (`LispInstance.replaceStorage`). Added slots are the LOCAL ones.
- **Compile paths**: a class has its LAST layout from the start, so what an earlier instance lacks is
  the initialization. A `:metaclass` class defined more than once at top level
  (`trackRedefinedClassInstances`) records its instances at allocation until its last definition has
  run (`%end-instance-tracking`); `%update-tracked-instances` (CLHS 4.3.6.1). Its property list is
  EMPTY: a dropped slot never had storage there.
- **`update-instance-for-redefined-class` is a system generic** (`CALLABLE_SYSTEM_GENERICS`,
  `synthesizeUpdateInstanceDefault`); as a prelude `defun` a user `:before` method shadowed it.
- **`%mop-class-finalized`** is a generated hook (`mopClassFinalizedDefun`): a `(boundp
  '%dynamic-cpls%)` probe in mop-protocol.lisp put the eval runtime into every `:metaclass` program,
  since a `boundp` the injected runtime carries escapes `CompileTimeBoundp`.
- **Scoped out on the compile paths, by measurement**: `make-instances-obsolete` stays a no-op and an
  `eval`'d `defclass` defines no class. Their one consumer, contextl's `special-slots-1/2/3`,
  produces no output in 120 s on the JVM (the handler's `continue` re-enters the `dletf`'s check);
  nothing in contextl makes a slot special by a top-level redefinition.
- Pinned by ci-spec standalone `instance-updating-of-a-redefined-metaclass-class` (SBCL 2.2.9 agrees)
  and `ContextlE2eTest` (all four),
  `anEvaluatedRedefinitionMakesAnExistingInstancesSlotSpecial` (interpreter).

### Registry-growth lesson
An inline per-site RUNTIME-slot-name dispatch grows with every layout times its slots; five extra
ci-spec classes pushed a corpus body past the JVM's SIGNED 16-BIT branch encoding (32 KB, hit before
the 64 KB method cap). Outlined into shared defuns, CHAINED-CHUNKED by cons-node budget
(`chainedDispatchDefuns`); a dispatch that fits stays one defun. Top-level compile crashes name the
offending form (`JvmLispCompiler` chunk-loop wrapper).

## Out of scope / known gaps
- A method on a COMPUTED `(eql form)` (a variable, a call, a complex or a string literal) combines
  only with the methods of that same specializer + the default method: the value's class is unknown
  where the dispatcher is generated.
- Still OUT of the MOP (classes are compile-time-static; `--optimize` DCE and the dispatch tables
  depend on it): runtime class construction beyond `make-instance` of a metaclass ("Classes made at
  run time": `ensure-class` from computed data, a run-time class with slots). IN: a literal
  `defclass` below the top level, methods made at run time ("The generic-function protocol"), class
  REdefinition of a statically-known name; redefinition from computed data is out.
- **Known static-model seam**: on the compile paths `find-class`/`class-of` see the WHOLE program's
  classes regardless of form order; the interpreter only those already defined. `change-class` is
  the ONE runtime exception and is not MOP.
- **A generic's VALUE is still a plain function** (`#'g`, a literal `fdefinition`) outside the
  generic-function protocol: access's `etypecase` takes the function arm, trivia's
  `unary-function-p` its test-call arm. Unserved consumers in the local Quicklisp cache:
  moptilities' method side, cl-store, trivial-arguments, documentation-utils, clunit2, in-nomine.
- **McCLIM (interpreter)**: `(ql:quickload :clim)` loads (`clim-core`, `drei-mcclim`) in under 3
  minutes and a 46-form exercise answers as SBCL 2.2.9 but for addresses and five error wordings;
  nothing needing a port was run. Its `compute-applicable-methods :around` has no effect (harmless
  for Core's one such method). A `macrolet` body runs as top-level forms
  (`LispEvaluator.evalMacroletForm`, CLHS 3.2.3.1).
- **contextl**: loads on all four backends (`ContextlE2eTest`, vendored contextl + lw-compat, in
  `contextl-user`). `--feature cx-disable-layer-gc` is the spelling of its documented switch: a
  `(push :cx-disable-layer-gc *features*)` in the program reaches only that program's own `#+`
  (`.kb/reader-features.md`), never a loaded system's files. Its `test/` passes whole on the
  interpreter (figure editors `fe`/`fe2` at 3 runs instead of 1000) and on the three compile backends
  but for `special-slots-1/2/3` ("Instance updating"). The full 1000-run `fe` is a benchmark ("The
  effective-method memo"). `dynenv` on the compile paths needs `assert`'s default message to double
  the tildes of the test it quotes (`.kb/pure-builtin-fold.md`).
- **lisp-binary**: loads on all four backends, the WASM pair with `--feature lisp-binary/no-cffi`
  (cffi needs `ffi:`, which no `.wasm` has).
- **`(setf class-name)`** renames the METAOBJECT (AMOP) and leaves the class table alone: a later
  `defclass` of the old name redefines the class, where SBCL makes another (`class-0309.1`,
  `class-0310.1`, `class-0311.1`). ci-spec `classes-made-at-run-time`.
- **A slot-definition metaobject's name is the slot's SYMBOL** (`SlotSpec.name`), not `baseName`
  (`ClosRegistry.slotDefinitionInstance`, `LispMacroExpander.slotDataRow`): lisp-binary's
  `bind-class-slots` binds those names. Slot LOOKUP stays by base name. Pin: ci-spec
  `slot-value-with-a-package-qualified-runtime-slot-name`.
- eql specializers on strings. The `:type` slot option is RECORDED only (`SlotSpec.type`). Compiled
  runtime `eval` cannot define classes/methods or use `make-instance`/`slot-value`
  (doc/en/guides/eval-limitations.md). `--no-gc` rejects via its generic top-level error.
- **What the ANSI `objects` chapter still finds is decided** (863 tests, 2027-01-01: the interpreter
  passes 803, the JVM and wasm 773, no form lost). On every path: a generic's value is no
  `generic-function` and `#'(setf class-name)` no function (18), `compile-file` (15), an initarg
  nothing declares and a keyword no method takes are accepted (11), `ensure-generic-function` checks
  no name, no odd or incongruent keyword list, and reorders no precedence of a generic with static
  methods (6), the renamed classes above (3), `defgeneric.error.1`/`.2` and
  `call-next-method.error.1`/`.2` (both above), `allocate-instance` of a structure's class,
  `:initarg nil`, and `class-04.error.3`, which calls a function the suite does not define. On the
  compile paths also a definition or a call `eval` is handed computed (29), and two literals: one is
  compiled ahead of the form it stands in and does not see what that form defined before it
  (`defgeneric.error.22`), one of an uninterned name is not compiled ahead (`defgeneric.34`).
- `defclass`/`defgeneric`/`defmethod` are in `PackageRegistry.CL_SPECIAL_FORMS`;
  `make-instance`/`slot-value`/`with-slots`/`with-accessors`/`change-class` in `CL_MACROS` — pinned in
  ci-spec (`rontolisp-package-introspection`), the three backend tests and the doc pages; update all
  together.

## Tests
Core: `LispEvaluatorTest#defgeneric*`/`defclass*`/`defmethod*`/`closInUserPackage`,
`JvmLispCompilerTest#compileAndRunDefgeneric*`/`compileAndRunDefclass*`/
`compileAndRunMacroCallingGenericAtExpansionTime` and the WASM twins,
`UserMacroExpanderTest#defmethodLambdaListStaysVerbatim*`/`defclassKeepsNamesAndOptions*`/
`macroBodyMayCallAGenericFunctionAtExpansionTime`,
`LispMacroExpanderTest.theDispatcherLastResortIsOneCallOfTheSharedNoApplicableMethodSignal`,
`WasmLispCompilerTest.aSlotAccessorDispatcherDoesNotCarryItsOwnCopyOfTheNoApplicableMethodTail`, the
`applyAlignedVariadicTarget`, `PackageIsADefmethodSpecializer` and
`defmethodEqlSpecializerNamingAConstant` pairs, plus `aCapturedGenericFunctionValueSeesLaterMethods`
and `initProtocolGenericsAreSharedAcrossPackages`. Congruence: `LambdaListCongruenceFixture`
(SBCL-classified) in `LispEvaluatorTest`, `JvmLispCompilerTest` and
`WasmLispCompilerIntegrationTest` (P1 + component), ci-spec `clos-defmethod-lambda-list-congruence`
and standalone `uncaught-defmethod-lambda-list-refusal`.

Feature trios (interpreter + `JvmLispCompilerTest` + `WasmLispCompilerIntegrationTest`): multiple
inheritance / diamond / inconsistent precedence, setf methods, `setfFindClass`,
`defmethodOnABuiltinName`, computed `typep` and `error` types, runtime class designators, computed
`change-class`, `withSlots` write-only + nested capture, writer / class-allocation / `standard-class`
typecase, short-form method combination, `*FindClass*` / `*CloserMopShim*` / `classOf*` /
`allocateInstance*` / metaobject type specifiers / `defclassMetaclass*` /
`compileCoercesALambdaExpressionToAFunction` / `compileInterceptsDefinitionTimeMethodConstruction` /
`defclassMetaclassEnsureClassUsingClassAndInitargMunging` (sharing
`MopWideningFixture.MITO_SHAPE_SOURCE`),
`*PrintObjectMethodDefinedBelowItsFirstUse` / `*NestedDefmethodCallBeforeItsFormFallsThrough*`. Plus
`ShadowedBuiltinsTest`, `FastIoCircularStreamsE2eTest`, `JzonE2eTest`, the PostmodernE2eTest DAO leg,
`ContextlE2eTest` (the MOP protocols, layered classes, instance updating, precompiled definitions).

ci-spec: `clos-defgeneric-defmethod-eql-dispatch`, `clos-defclass-slots-inheritance-and-dispatch`,
`clos-method-qualifiers-and-call-next-method`, `clos-multiple-inheritance-cpl-slots-and-dispatch`,
`clos-setf-methods-and-setf-generic`, `clos-computed-change-class`, `clos-reinitialize`,
`an-initialization-method-runs-before-the-fill`, `clos-slot-options-and-metaobject-types`,
`clos-defmethod-eql-specializer-over-a-constant`, `clos-defmethod-bit-vector-specializer`,
`clos-print-object-method-defined-below-its-first-use`,
`classes-and-methods-defined-below-the-top-level`, `package-defmethod-specializer`,
`defmethod-on-a-builtin-name-keeps-the-builtin`, `defgeneric-short-form-method-combination`,
`find-class-metaobject-substrate`, `defclass-metaclass-protocol`, `mop-widening-for-mito`,
`compile-definition-time-method-construction`, `runtime-type-dispatch-and-symbol-designators`,
`runtime-type-dispatch-residue`, `runtime-class-designator-spellings`,
`with-slots-write-only-unbound-slot-and-missing-slot`, `array-operations-enablement-language-group`,
`mito-core-enablement-language-group`, standalone `funcallable-instances-call-their-installed-function`,
`classes-made-at-run-time`, `slot-access-protocol-methods`, `generic-function-protocol` and
`instance-updating-of-a-redefined-metaclass-class`. Plus the five `doc/*/reference/**` pages via
`DocExamplesTest`.
