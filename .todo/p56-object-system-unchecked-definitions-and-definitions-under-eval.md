# Object system: definitions that are not checked, and definitions under `eval`

Difficulty: Medium

What the ANSI `objects` chapter (suite `ca06bd9`) and probes against SBCL 2.2.9 still find, without what
`.kb/clos.md` ("Out of scope") decided against. Measured 2026-12-25: the interpreter passes 675 of 846
(634 before the methods on `change-class`), the JVM and wasm 648 of 862 (609), failing the same names.

| what | here | SBCL | rows |
|---|---|---|---|
| **a slot added by defining a class again, read through a subclass**: `rc` with `(a :initform 1)`, `rc2` below it, `rc` again with only `(c :initform 3)` | `(slot-value (make-instance 'rc2) 'c)` is 1, the value of `a`; `slot-exists-p` is nil | 3; `a` is missing | none |
| a slot only an EARLIER definition of the class has | JVM, wasm: reading it before the class is defined again ends the program (index out of bounds): the layout is the last definition's | the definition in force answers | none |
| a method that calls `call-next-method` only through a macro, `(defmacro hidden () '(call-next-method))` | **interpreter: `The function CALL-NEXT-METHOD is undefined`; JVM, wasm: calls the next method** | calls it | none |
| `change-class` of a class object | accepted | an error | none |
| `make-instance` of a class whose class-allocated slot was made unbound | the slot stays unbound (`shared-initialize` fills it) | filled from its initform | none |
| `(eval '(defmethod g ((x t)) ...))` that breaks the generic's short-form combination or has an unknown qualifier | interpreter: the program ends, no handler sees it | signals where the generic is called | `defgeneric-method-combination.*.10`-`.12` (27) |
| a slot, a slot option or a default initarg given twice in a `defclass` | accepted | `program-error` | `defclass.error.1`-`.8` |
| `call-next-method` with arguments of other classes than the method's | accepted | signals | `call-next-method.error.1`/`.2` |
| `define-method-combination`, long form and options, as the suite writes it | the variable or generic its set-up form makes is missing, or another order of methods | defined | 32 |

Not probed: `slot-missing` in a program that also uses closer-mop's slot-access protocol.

Documented and not a gap here: an initarg no slot and no method declares is accepted
(`make-instance.error.2`-`.4`, `change-class.error.3`, `change-class.1.11`, `reinitialize-instance.error.1`),
a `&key` method rejects no keyword. `change-class.1.11` passed on the JVM and wasm only while every
`eval`'d `change-class` failed in a program with a method on it.

## On the compile paths only (32 rows, JVM and wasm alike)

- `(eval '(defgeneric ...))`, `(eval '(defmethod ...))`: `The function DEFGENERIC is undefined`
  (`defmethod.error.1`-`.13`); `(eval '(defclass ...))` the same (`defclass.forward-ref.*`, 4).
- `(eval (make-load-form-saving-slots x))`: `The function %OBJ-NEW is undefined`
  (`make-load-form-saving-slots.*`, 11).
- `change-class.error.4`, `defgeneric.35`, `defgeneric.error.22`, `setf-class-name.2`.

## Order

1. A class defined again: the wrong value through a subclass (every backend), then the dropped slot.
   The macro-hidden `call-next-method`, where the interpreter and the compiled program differ.
2. The `eval`'d `defmethod` whose error ends the interpreter.
3. `defclass`'s duplicate checks, one place for every backend.

Compare the chapter by test NAME on all three runs. The total hid 22 regressions behind 32 fixes once.
