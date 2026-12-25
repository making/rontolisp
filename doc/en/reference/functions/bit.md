# bit

`(bit bit-array &rest subscripts)`

Reads the bit at `subscripts`, one for each dimension, of a bit array (a `#*` literal or a `make-array` result with `:element-type 'bit`, the general array holding 0/1 and stamped with the remembered element type `bit`). `(setf (bit bit-array &rest subscripts) bit)` writes it. The non-simple twin of [`sbit`](sbit.md); both behave identically here. The function values `#'bit` and `#'sbit` take a vector and one index.

```lisp
(bit #*0110 1) ; => 1
```

```lisp
(bit (make-array '(2 2) :element-type 'bit :initial-contents '((0 1) (0 0))) 0 1) ; => 1
```
