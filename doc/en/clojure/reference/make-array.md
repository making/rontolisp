# make-array

`(make-array Class dim ...)`

Answers an array over the dimensions. The class must be a name, not an expression. A
reference class's unwritten slots read `nil`; a primitive class's elements start at its
zero (`0`, `0.0`, `false`, the null character): `Long/TYPE`, `Integer/TYPE`, `Short/TYPE`,
`Byte/TYPE`, `Double/TYPE`, `Float/TYPE`, `Character/TYPE` and `Boolean/TYPE`. One
dimension is a vector of that length; several give a multi-dimensional array. `Byte/TYPE`
of one dimension makes a [byte array](byte-array.md) of zeros. Where the program names a
`java:` operator, the array remembers its class's component and crosses into a Java member
as the Java array it stands for (`String` as `String[]`, `Long/TYPE` as `long[]`), so a
varargs member spreads it; a program naming no `java:` operator keeps a plain vector.

```clojure
(def mk-a (make-array String 3))
(println (alength mk-a))     ; 3
(println (aget mk-a 0))      ; nil
(def mk-b (make-array Long 2 3))
(println (alength mk-b))     ; 2
(println (vec (make-array Byte/TYPE 2))) ; [0 0]
(println (vec (make-array Long/TYPE 2))) ; [0 0]
```
