# upgraded-complex-part-type

`(upgraded-complex-part-type type &optional environment)`

複素数型指定子に対する上方化された部分型を返す。`real` の下位型はそのまま返し、それ以外はエラーを通知する。省略可能な `environment` は評価されるが使われない。4バックエンドすべてで動作する。

```lisp
(upgraded-complex-part-type 'integer) ; => INTEGER
```

```lisp
(upgraded-complex-part-type '(integer 0 10)) ; => (INTEGER 0 10)
```
