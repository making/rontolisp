# Object system: a program's method on `change-class` is never called, and other protocol gaps

Difficulty: Medium

What the ANSI `objects` chapter (suite `ca06bd9`, 2026-12-25) and probes against SBCL 2.2.9 still
find, without what `.kb/clos.md` ("Out of scope") decided against. Same answer on the interpreter,
the JVM and wasm unless said.

| what | here | SBCL | rows |
|---|---|---|---|
| **a method on `change-class`, any qualifier, is accepted and never called** | `(defmethod change-class :before ((o a) (c standard-class) ...))` has no effect, no warning | runs | `change-class.5`/`.6.*`/`.7.*`/`.8.*` (11) |
| a method on `update-instance-for-different-class` is never called (documented on `change-class`'s page) | no effect | runs | 7 |
| **`change-class` of an object that is no standard instance is not checked** | wasm: a number ends the program (`cast failure`); the JVM accepts a cons; the interpreter and the JVM accept a structure, a condition, a class object | an error for each | `change-class.error.6` |
| `(shared-initialize obj t)` applies the class's `:default-initargs` | the slot is bound to the default | unbound: they are `make-instance`'s (CLHS 7.1.3) | `shared-initialize.2.1`/`.2.5`/`.2.6`/`.4.3`-`.4.5` |
| `shared-initialize` of a slot with `:allocation :class` | not filled from its initform | filled when unbound | `shared-initialize.5.1`-`.5.3` |
| `slot-missing` under `slot-boundp` | nil whatever the method answers | `t` for a true answer | `slot-missing.4` |
| `slot-missing` under `slot-makunbound` | **interpreter: `SLOT-MAKUNBOUND: no such slot`, the method not asked; JVM, wasm: asked** | asked | `slot-missing.3`/`.7` |
| `slot-missing` with the slot's name in a variable | not asked: `unknown slot NOPE`, wasm `unknown runtime slot name` | asked | `slot-missing.5`/`.6` |
| a class defined again | **interpreter: `(eq old (find-class 'c))` is nil; JVM, wasm: `t`** | the same class | `class-redefinition.1`-`.3` |
| `#'next-method-p` | undefined function | a function | `next-method-p.6`-`.9` |
| a method that calls `call-next-method` only through a macro, `(defmacro hidden () '(call-next-method))` | **interpreter: `The function CALL-NEXT-METHOD is undefined`; JVM, wasm: calls the next method** | calls it | none |
| a slot, a slot option or a default initarg given twice in a `defclass` | accepted | `program-error` | `defclass.error.1`-`.8` |
| `(eval '(defmethod g ((x t)) ...))` that breaks the generic's short-form combination or has an unknown qualifier | interpreter: the program ends, no handler sees it | signals where the generic is called | `defgeneric-method-combination.*.10`-`.12` (27) |
| `call-next-method` with arguments of other classes than the method's | accepted | signals | `call-next-method.error.1`/`.2` |

Documented and not a gap here: an initarg no slot and no method declares is accepted
(`make-instance.error.2`-`.4`, `change-class.error.3`, `reinitialize-instance.error.1`), a `&key` method
rejects no keyword.

## On the compile paths only (60 rows, JVM and wasm alike)

- `define-method-combination` inside a `handler-case` or a `let`, then a `defgeneric` using it: the build
  stops (`:method-combination supports the CLHS short forms only`). 28 rows, `define-method-combination-0*`
  and `-long.*`; at the top level the same definitions work.
- `(eval (make-load-form-saving-slots x))`: `The function %OBJ-NEW is undefined`
  (`make-load-form-saving-slots.1`-`.12`, 11).
- `(eval '(defmethod ...))` with a malformed lambda list signals nothing (`defmethod.error.1`-`.13`), an
  `eval`'d `defclass` whose superclass is defined later (`defclass.forward-ref.*`, 4).

## Order

1. `change-class`: at least a `program-error` or a compile warning for a method nothing calls; then the
   method. `change-class` expands inline, so a program with such a method (or one on
   `update-instance-for-different-class`) would take the generic path and every other one stays
   byte-identical, the gate `slot-unbound` uses (`isSlotProtocolGeneric`).
2. The two rows where the interpreter and the compiled program differ.
3. `shared-initialize`: which defaults it applies, and the class-allocated slots.
