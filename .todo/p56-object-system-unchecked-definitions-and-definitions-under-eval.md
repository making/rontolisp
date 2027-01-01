# Object system: unchecked definitions and definitions under `eval` (rest)

Difficulty: Medium

What the ANSI `objects` chapter (suite `ca06bd9`) and probes against SBCL 2.2.9 still find, without what
`.kb/clos.md` ("Out of scope", "Arguments of other classes") decided against.

Measured 2027-01-01, by test name on all three runs, no regressions: interpreter 799 / 863 (was 673),
JVM and wasm 771 / 863 (was 719).

| what | here | SBCL | rows |
|---|---|---|---|
| `add-method` of a method whose lambda list is not congruent with the generic's (a `defmethod` is refused) | accepted | `program-error` | `add-method.error.7`/`.8` |
| `defgeneric`, `defmethod` or `ensure-generic-function` of the name of an ordinary function, a macro or a special operator | replaces it | `program-error` | `defgeneric.error.1`-`.3` |
| an initarg list of odd length, or with a key that is no symbol | the interpreter accepts it; the compile paths refuse the whole build where it is written, accept it where it is computed | `program-error` | `change-class.error.4` |
| `allocate-instance` of a structure's class | an error | the structure | `allocate-instance.5` |
| a slot's `:initarg nil` | no initarg | an initarg | `class-14.1` |
| `defclass` of a class whose proper name `(setf class-name)` changed | redefines it | a new class | `class-0309.1`, `class-0310.1`, `class-0311.1` |

Not probed: `slot-missing` in a program that also uses closer-mop's slot-access protocol.

Documented and not a gap here: a literal slot name one class of the program has, on an instance of a
class without it, reads and writes the slot at that place (`slot-value.md`: the object is not checked);
an initarg no slot and no method declares is accepted
(`make-instance.error.2`-`.4`, `change-class.error.3`, `change-class.1.11`, `reinitialize-instance.error.1`,
`shared-initialize.error.3`/`.4`), a `&key` method rejects no keyword (`defgeneric.error.20`/`.21`,
`defmethod.error.14`/`.15`). `change-class.1.11` passed on the JVM and wasm only while every
`eval`'d `change-class` failed in a program with a method on it.

## On the compile paths only (JVM and wasm alike)

- `(eval (list 'defgeneric ...))`, `defmethod` and `defclass` of a form the program computes:
  `The function DEFGENERIC is undefined` (`defmethod.error.1`-`.13`, `ensure-generic-function.7`,
  `.9`-`.14`, `defclass.forward-ref.*`, `defclass.error.22`, `setf-class-name.2`; 26). Documented
  (`doc/en/guides/eval-limitations.md`). A generic made at run time needs the generic-function protocol:
  one generic and a call of it 1,571 -> 375,773 raw, `--optimize=size` 1,589 -> 173,773.
- A literal `(eval '(defgeneric f (x y)))` is compiled ahead of the top-level form it stands in, so the
  `defgeneric` and the `defmethod` the same form runs before it are not seen (`defgeneric.error.22`;
  between top-level forms it is refused as in SBCL). One of an uninterned name is not compiled ahead
  (`defgeneric.34`).

## Order

Compare the chapter by test NAME on all three runs. The total hid 22 regressions behind 32 fixes once.
