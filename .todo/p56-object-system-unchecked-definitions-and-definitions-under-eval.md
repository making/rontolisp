# Object system: unchecked definitions and definitions under `eval` (rest)

Difficulty: Medium

What the ANSI `objects` chapter (suite `ca06bd9`) and probes against SBCL 2.2.9 still find, without what
`.kb/clos.md` ("Out of scope") decided against.

Measured 2026-12-30, by test name on all three runs, no regressions: interpreter 673 / 863 (was
625), JVM and wasm 719 / 863 (was 670). Done and removed from the table:

- the macro-hidden `call-next-method` (the interpreter now expands every defmethod body's macros
  at definition);
- the `eval`'d defmethod/defgeneric with an invalid qualifier: accepted where defined, error when
  a call's applicable methods include it, an inapplicable one ignored; a short-form call with no
  applicable primary signals before any `:around` runs (`defgeneric-method-combination.*.10-.13`,
  28 rows on all three);
- `defclass` duplicate slot names, repeated single-occurrence slot options, duplicate default
  initargs, non-keyword slot options and unknown class options absent `:metaclass`
  (`defclass.error.1-.11`, `.13-.21`, 20 rows; `.22` stays compile-path only).
  Pins: ci-spec `clos-method-qualifiers-and-call-next-method`, `LispEvaluatorTest`
  `callNextMethodChainsPrimariesAndNextMethodP` / `evalShortFormMethodCombination*` /
  `defclassUnsupportedSlotOptionSignals`. Residual: SBCL also signals for an inapplicable invalid
  qualifier on a built-in TYPE specializer; here applicability decides.

| what | here | SBCL | rows |
|---|---|---|---|
| `(slot-boundp x 'n)` where the class of `x` has no slot `n` | `nil` | an error (`slot-missing`) | none |
| `change-class` of a class object | accepted | an error | none |
| `make-instance` of a class whose class-allocated slot was made unbound | the slot stays unbound (`shared-initialize` fills it) | filled from its initform | none |
| `call-next-method` with arguments of other classes than the method's | accepted | signals | `call-next-method.error.1`/`.2` |
| `add-method` of a method whose lambda list is not congruent with the generic's (a `defmethod` is refused) | accepted | `program-error` | `add-method.error.7`/`.8` |
| `define-method-combination`, long form and options, as the suite writes it | the variable or generic its set-up form makes is missing, or another order of methods | defined | 32 |

Not probed: `slot-missing` in a program that also uses closer-mop's slot-access protocol.

Documented and not a gap here: a literal slot name one class of the program has, on an instance of a
class without it, reads and writes the slot at that place (`slot-value.md`: the object is not checked);
an initarg no slot and no method declares is accepted
(`make-instance.error.2`-`.4`, `change-class.error.3`, `change-class.1.11`, `reinitialize-instance.error.1`),
a `&key` method rejects no keyword. `change-class.1.11` passed on the JVM and wasm only while every
`eval`'d `change-class` failed in a program with a method on it.

## On the compile paths only (JVM and wasm alike)

- `(eval '(defgeneric ...))`, `(eval '(defmethod ...))`: `The function DEFGENERIC is undefined`
  (`defmethod.error.1`-`.13`, `ensure-generic-function.7`, `.9`-`.14`); `(eval '(defclass ...))` the same
  (`defclass.forward-ref.*`, 4).
- `(eval (make-load-form-saving-slots x))`: `The function %OBJ-NEW is undefined`
  (`make-load-form-saving-slots.*`, 11).
- `change-class.error.4`, `defclass.error.22`, `defgeneric.error.22`, `setf-class-name.2`.

## Order

Compare the chapter by test NAME on all three runs. The total hid 22 regressions behind 32 fixes once.
