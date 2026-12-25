# slot-missing

`(slot-missing class object slot-name operation &optional new-value)`

The generic function a slot access calls when the object's class does not declare the slot, whether the name is written or computed. A [`slot-value`](../macros/slot-value.md) read passes the operation `slot-value` and answers what the method returns; a `setf` passes `setf` and the new value, and answers the new value; [`slot-boundp`](../macros/slot-boundp.md) passes `slot-boundp` and answers `t` for a true value; [`slot-makunbound`](../macros/slot-makunbound.md) passes `slot-makunbound` and answers the object. The system method signals an error. A program with no method on `slot-missing` signals the same errors, but its `slot-boundp` answers `nil`.

```lisp
(defclass sm-bag () ())
(defmethod slot-missing (class (o sm-bag) name operation &optional new-value)
  (list operation name new-value))
(list (slot-value (make-instance 'sm-bag) 'color)
      (setf (slot-value (make-instance 'sm-bag) 'color) :red)
      (slot-boundp (make-instance 'sm-bag) 'color))
; => ((SLOT-VALUE COLOR NIL) :RED T)
```
