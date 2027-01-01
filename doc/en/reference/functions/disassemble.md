# disassemble

`(disassemble fn)`

Checks that `fn` is a function designator (a function, a symbol, a `(setf name)`
list, or a `lambda` expression), writes a placeholder line to `*standard-output*`
and returns `nil`. The compile paths keep no machine code to show at run time.

```lisp
(disassemble 'car) ; => NIL
```
