# objc-object-copied walks the slots of a class's last definition

Difficulty: Low

In a compiled program an instance made before its class is defined again is copied by the slots of the program's last
definition, before that definition has run (2026-12-26, no Objective-C runtime needed):

```lisp
(defpackage :oc (:use :cl :objc))
(in-package :oc)
(define-objc-class tracked () ((a :initform 1) (b :initform 2)) (:objc-class-name "Tracked"))
(defvar *old* (allocate-instance (find-class 'tracked)))
(defvar *new* (allocate-instance (find-class 'tracked)))
(setf (slot-value *old* 'a) 10 (slot-value *old* 'b) 20)
(objc-object-copied *old* *new*)
(print (list (slot-boundp *new* 'a) (slot-boundp *new* 'b))) ; interpreter (T T), JVM (NIL T)
(define-objc-class tracked () ((c :initform 3) (b :initform 5)) (:objc-class-name "Tracked"))
```

`objc:objc-object-copied` (`eval/objc-class.lisp`) walks the `effective-slots` of `(class-of old-object)`, and on the
compile paths a class's metaobject answers its last definition from the start (`.kb/clos.md`, "A class defined
again"). `json-stringify` walks the instance and has no such difference (ci-spec standalone
`json-of-slots-the-instance-does-not-hold`).

Plan: walk the instance here too: `(cdr (cdr (%obj-print-frame old-object)))` is the names of its own slots, and
`slot-value` finds a slot by its symbol's name alone, so each name interned in `OBJC` will do (an uninterned symbol
names no slot). Tried over plain classes, the class defined again, a shared slot, an unbound one and a name needing
bars among them: the interpreter's answers on the JVM and both wasm backends.

Exit: the program above prints `(T T)` on the JVM, in `ObjcClassTest#theDefiningMacrosNeedNoRuntime`, which already runs
the copy on any machine.
