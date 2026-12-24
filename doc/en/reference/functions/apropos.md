# apropos

`(apropos string &optional package)`

Prints each [`apropos-list`](apropos-list.md) match on its own line and returns
no values.

```lisp
(apropos "CAR" :cl)
```
```text
CAR
MAPCAR
```
