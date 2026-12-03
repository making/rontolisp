# n71. Compile-path gaps a literal form compiled ahead meets

Difficulty: Medium

A literal form handed to `eval` or `compile` that the compiled `eval` cannot run is compiled with
the program (`.kb/eval-runtime.md`, "Literal forms compiled ahead"). A site the compile paths
refuse is left to the compiled `eval`, so none of these refuses a program, but each keeps a form
from being compiled ahead or compiles it wrong. Measured on suite `ca06bd9` (2026-12-03).

| shape | where | effect |
|---|---|---|
| a `go` out of a local function inside an `&optional` default, to a `tagbody` around it | `CrossLambdaExitLowering` does not reach a lambda-list default | compiled to the run-time error "GO tag ... has no lexically enclosing tagbody": ANSI `misc.277`, `.311`, `.313` fail since their `compile` is compiled ahead (the compiled `eval` ran them) |
| a `deftype` below the top level | the compile paths do not register it | `(defun f () (deftype my-int () 'integer)) (f) (typep 1 'my-int)` answers NIL on the JVM, wasm and the component, T on the interpreter: a silent wrong answer; a site holding one stays the compiled `eval`'s (`TOP_LEVEL_ONLY`) |
| `defstruct` slots named by keywords (`(defstruct s :a)`) | the constructor's `&key` parameter is the keyword | `Parameter must be a symbol: :A` refuses the program; a site is left to the compiled `eval` (ANSI `struct-test-64`) |
| a `defstruct` named by a keyword below the top level | `NestedClassDefinitions.structName` takes no keyword | refused ("DEFSTRUCT is only supported as a top-level form"); ANSI `struct-test-63` |
| `:initial-offset`, `:include` of a `:type` structure | unsupported on every path | the interpreter raises a Java exception `handler-case` does not catch (`(handler-case (eval '(defstruct (s (:initial-offset 2)) a)) (error () :caught))` dies); 11 ANSI `structures` sites left to the compiled `eval` |
| a method on `class-name` (`(defmethod class-name ((x c)) 'silly)`) | the MOP's `class-name` is a defun, not a built-in the method's generic takes as its default (`.kb/clos.md`, "A user method on a BUILT-IN name") | every other class then has "No applicable method", on every backend, the interpreter included; a site defines it from the start, so ANSI `class-name.1`, `class-0201.1`, `class-0202.1`, `slot-unbound.1`, `.2` fail before the `eval` would have run |
| `(slot-value obj 'foo)` of a slot `obj`'s class lacks while another class has it | the static slot table answers the other class's position | "The slot FOO is unbound" instead of `slot-missing`, on every backend, the interpreter included; a class a site defines is there from the start, so ANSI `slot-missing.1`, `.2` fail on wasm (the JVM leaves its class-defining sites, next row) |
| a literal lambda expression coerced to a function (`(coerce '(lambda (&optional (a 7)) a) 'function)`) | `CompiledAheadForms` takes `eval` and `compile` only | still the compiled `eval`'s, which binds the parameters positionally |
| a named literal `compile` (`(compile 'f '(lambda ...))`) | handed the compiled function, but through the run-time `compile` | the program still carries the compile runtime and with it the compiled `eval` (a `(compile nil ...)` program carries neither) |
| `slot-value` of a literal slot name many classes share | the JVM inlines a dispatch over every class having the slot per call | ANSI `objects` on the JVM: with its sites' classes static, one test's lambda (`class-0303`, 21 `slot-value`s of `a`/`b`) passes the 64 KB method limit, which the outliner does not cut for a lambda; the rerun leaves every class-defining site to the compiled `eval` |
| a wasm lambda's compile failure | `WasmLispCompiler`'s lambda loop knows its owner only under `--report-locations` | not marked with its site (`CompiledAheadSite`): the compile reruns with every site left unless the failure's position places it |

Each is a fix in the expansion or the lowering named, pinned on all four backends (a ci-spec case
first), and the ANSI chapter it names re-measured as a name diff.
