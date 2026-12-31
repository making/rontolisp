# change-class

`(change-class instance 'class-name initarg value ...)`

Changes the class of an existing instance **in place** and returns it: the object keeps its identity (every other reference sees the change), the slots the old and the new class share keep their values, the slots the new class adds are filled from their `:initform`s, and any supplied initargs are stored on top. The class argument is a class designator: a literal quoted name, a runtime symbol, or a class metaobject — `(change-class obj (find-class 'c))` works, as does a class name held in a variable. `#'change-class` (through `funcall` or `apply`) takes the same designators and initargs. The initargs a call writes are checked as [`make-instance`](make-instance.md)'s are.

Slots match by name (CLHS 7.2), also between classes of unrelated inheritance chains; an added slot without `:initform` starts unbound. When a `shared-initialize` method applies to the new class, the added slots start unbound and `shared-initialize` runs with their names and the initargs, as the system method of `update-instance-for-different-class` does. An object that is no instance of a `defclass` class signals an error.

A method on `update-instance-for-different-class` receives a copy of the instance from before the change, the instance and the initargs. A method on `change-class` itself applies too; a class named by a symbol reaches a method on `standard-class` through the system method, which calls `change-class` again with the class.

```lisp
(defclass cc-connection () ((host :initarg :host :accessor cc-host)))
(defclass cc-pooled (cc-connection) ((kind :initarg :kind :accessor cc-kind :initform :none)))
(let* ((c (make-instance 'cc-connection :host "db"))
       (alias c))
  (change-class c 'cc-pooled :kind :shared)
  (list (type-of alias) (cc-host alias) (cc-kind alias))) ; => (CC-POOLED "db" :SHARED)
```

```lisp
(defclass cc-celsius () ((degrees :initarg :degrees :reader cc-degrees)))
(defclass cc-fahrenheit () ((degrees :reader cc-degrees)))
(defmethod update-instance-for-different-class :after
    ((old cc-celsius) (new cc-fahrenheit) &key)
  (setf (slot-value new 'degrees) (+ 32 (* 9/5 (cc-degrees old)))))
(cc-degrees (change-class (make-instance 'cc-celsius :degrees 100) 'cc-fahrenheit)) ; => 212
```
