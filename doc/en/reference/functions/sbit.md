# sbit

`(sbit bit-array &rest subscripts)`

Reads the bit at `subscripts`, one for each dimension, of a bit array (a `#*` literal or a `make-array` result with `:element-type 'bit`, the general array holding 0/1 and stamped with the remembered element type `bit`). `(setf (sbit bit-array &rest subscripts) bit)` writes it.

```lisp
(sbit #*0110 1) ; => 1
```
