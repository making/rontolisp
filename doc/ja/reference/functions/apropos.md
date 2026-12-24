# apropos

`(apropos string &optional package)`

[`apropos-list`](apropos-list.md)
の各一致を1行ずつ印字し、値は返さない (0個の値)。

```lisp
(apropos "CAR" :cl)
```
```text
CAR
MAPCAR
```
