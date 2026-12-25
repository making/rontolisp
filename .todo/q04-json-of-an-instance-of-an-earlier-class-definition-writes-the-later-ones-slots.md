# JSON of an instance of an earlier class definition writes the later one's slots

Difficulty: Low

On the compile paths an instance made before its class is defined again is written with the slots of the
program's last definition, before that definition has run (2026-12-26):

```lisp
(defclass ca () ((a :initform 1) (b :initform 2)))
(defvar *a* (make-instance 'ca))
(print (rontolisp:json-stringify *a*)) ; interpreter {"a":1,"b":2}; JVM and wasm {"b":2}
(defclass ca () ((c :initform 3) (b :initform 5)))
(print (rontolisp:json-stringify *a*)) ; {"c":3,"b":2} on all of them
```

`%json-out-instance` (`eval/json.lisp`) asks `(%class-slot-defs (%class-designator v))`, and the designator names the
class, not the definition the instance is of (`.kb/clos.md`, "The hidden class"). `objc:objc-object-copied`
(`eval/objc-class.lisp`) asks the same.

Plan: todo p90 replaces that call with a walk over the instance itself, which answers this too; check it there first.
Otherwise `(%class-slot-defs (%obj-tag v))` at both places, which also takes the designator's dispatch out of a module
that writes JSON.

Exit: the first line reads as the interpreter's on the JVM and both wasm backends (ci-spec standalone
`a-class-defined-again` or a neighbour), no program that writes JSON larger.
