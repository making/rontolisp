# The pruner drops a program's methods on the slot-access protocol, and a `defmethod` that refuses

Difficulty: Medium

`LibraryDefunPruner` takes the program's own unreached definitions since `4d976c9f37`. Five standalone
ci-spec cases fail on the JVM, Preview 1 and the component, scalar and `--simd` (30 of the 13,275 results
of `CiSpecE2eTest`, 2026-12-27); they pass at `9d371a8ffb`, and with `--no-prune` (JVM):
`slot-access-protocol-methods`, `slot-locations-and-allocate-instance-methods`,
`compute-slots-and-make-instance-methods-of-a-metaclass`, `json-of-slots-the-instance-does-not-hold`,
`uncaught-defmethod-lambda-list-refusal`.

| program | interpreter | compiled |
| --- | --- | --- |
| `(defclass meta (standard-class) ())`, `(defmethod closer-mop:slot-value-using-class ((class meta) object slotd) (list :read (call-next-method)))`, `(slot-value …)` of an instance of a `(:metaclass meta)` class | `(:READ 1)` | `1` |
| `(defgeneric g (a b &optional c)) (defmethod g ((a integer) b) (list a b)) (print :unreached)` | `DEFMETHOD G: the method has fewer optional arguments than the generic function` | `:UNREACHED` |
| `(defgeneric g (a)) (defmethod g ((a no-such-class)) (list a)) (print :unreached)` | `DEFMETHOD: unknown specializer NO-SUCH-CLASS …` | `:UNREACHED` |

## Plan

1. The generic gate waits for a name no program spells: the slot forms are routed to
   `macro/SlotProtocol`'s generics after the prune. `METACLASS_PROTOCOL_GENERICS` is the list without that
   gate; the slot-access generics, their `setf`, and `compute-slots` belong with it, on the specializer gate
   alone. Look for the other generics the runtime calls by itself (`macro/mop-protocol.lisp`).
2. A `defmethod` that refuses ends the program in the interpreter: keep a method the pruner cannot show to be
   congruent with its generic and specialized on a known class, or, where that costs bytes, say so in
   `doc/en/compiling/warnings.md` (and `doc/ja`) and give the case a caller.
3. The five cases on four backends; hello-clack and hello-ningle raw and gzip -9.
