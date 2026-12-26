# A `store-value` restart and uiop's modify macros miss a setf expander of the program when compiled

Difficulty: Medium

What is left of the places of [`.kb/user-setf-places.md`](../.kb/user-setf-places.md). Probed on 2026-12-26 against
SBCL 2.2.9, wasm is Preview 1. `acc` is a function with a `defsetf`, `sec` is known to its `define-setf-expander` alone,
`fixing` is a `handler-bind` that invokes `store-value` with a symbol.

| form | interpreter | JVM | wasm |
|---|---|---|---|
| `(fixing (check-type (acc l) symbol))`, of `(getf (acc l) :a 5)` too | right | `(SETF ACC)` undefined | the same |
| `(fixing (ccase (acc l) ...))`, `ctypecase`, `assert` with the place `(acc l)` | right | undefined | the same |
| `(uiop:appendf (acc l) (list 3))`, `(uiop:latest-timestamp-f (acc l) 9)` | right | undefined | the same |
| `(uiop:appendf (sec l) (list 3))` | `SEC` undefined | the same | the same |
| `(uiop:appendf (car (once l)) (list 3))`, no expander | calls `once` twice | the same | the same |

SBCL calls `once` once and stores in every row, but for `assert`, which offers `continue` and no `store-value` there (a
stated deviation). A program that uses no restart is right in the first two rows: nothing is stored.

## Where

The backends write the `(setf place ...)`, behind the walk that has the expanders (`UserMacroExpander`):
`LispMacroExpander`'s restart-mode expansions of the four operators, and `expandUiopModifyMacro`, which also writes the
place twice.

## Plan

1. `uiop:appendf` and `uiop:latest-timestamp-f` become `(%modify place 'function argument...)`, which the walk lowers and
   the interpreter dispatches as a `define-modify-macro` macro's call: a user place goes through `UserPlaces`, and a
   subform evaluates once. Record the bytes: a program that uses one of them changes.
2. The four operators: whether the program is in restart mode (`usesRestartSystem`) is known behind the walk only, and an
   expansion that always carried the restart would bring its runtime into programs with none. Hand the store the walk
   makes of a user place to the restart-mode expansion, or settle the mode before the walk. A program out of restart
   mode, and one with no expander, stays byte-identical.
3. Extend ci-spec `user-setf-expander-and-defsetf` and `correctable-operators-store-value-restart`. The page of
   `define-setf-expander` (en, ja) states both limits.
