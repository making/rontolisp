# n71. Compile-path gaps a literal form compiled ahead meets

Difficulty: Medium

A literal form handed to `eval` or `compile` that the compiled `eval` cannot run is compiled with
the program (`.kb/eval-runtime.md`, "Literal forms compiled ahead"). A site the compile paths
refuse is left to the compiled `eval`, so none of these refuses a program, but each keeps a form
from being compiled ahead or compiles it wrong. Measured on suite `ca06bd9` (2026-12-03).

| shape | where | effect |
|---|---|---|
| a method on `class-name` (`(defmethod class-name ((x c)) 'silly)`) | the MOP's `class-name` is a prelude defun (`LispPreludeLibrary`), not a built-in the method's generic takes as its default (`.kb/clos.md`, "A user method on a BUILT-IN name": only a Java-backed function is stashed) | every other class then has "No applicable method", on every backend, the interpreter included; a site defines it from the start, so ANSI `class-name.1`, `class-0201.1`, `class-0202.1`, `slot-unbound.1`, `.2` fail before the `eval` would have run |
| a named literal `compile` (`(compile 'f '(lambda ...))`) | handed the compiled function, but through the run-time `compile` | the program still carries the compile runtime and with it the compiled `eval` (a `(compile nil ...)` program carries neither) |
| `slot-value` of a literal slot name many classes share | the JVM inlines a dispatch over every class having the slot per call | ANSI `objects` on the JVM: with its sites' classes static, one test's lambda (`class-0303`, 21 `slot-value`s of `a`/`b`) passes the 64 KB method limit, which the outliner does not cut for a lambda; the rerun leaves every class-defining site to the compiled `eval` |
| a wasm lambda's compile failure | `WasmLispCompiler`'s lambda loop knows its owner only under `--report-locations` | not marked with its site (`CompiledAheadSite`): the compile reruns with every site left unless the failure's position places it |

The first row needs a prelude function a program defines a method on to become that generic's
default method on every path (the compile paths' `ShadowedBuiltins` forwarder covers Java-backed
built-ins only). A literal lambda handed to `coerce` was a row: `(coerce '(lambda ...) 'function)`
is already `#'(lambda ...)` (`LispMacroExpander`'s coerce expansion), on all four backends.

Each is a fix in the expansion or the lowering named, pinned on all four backends (a ci-spec case
first), and the ANSI chapter it names re-measured as a name diff.
