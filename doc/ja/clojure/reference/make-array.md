# make-array

`(make-array Class dim ...)`

各次元の大きさを持つ配列を返します。クラスは式ではなく名前でなければなりません。参照型クラスの書かれていない要素は `nil` を読み、プリミティブ型クラスの要素はそのゼロ（`0`・`0.0`・`false`・ヌル文字）から始まります。`Long/TYPE`・`Integer/TYPE`・`Short/TYPE`・`Byte/TYPE`・`Double/TYPE`・`Float/TYPE`・`Character/TYPE`・`Boolean/TYPE` がそれです。次元が 1 つなら、その長さのベクターになり、複数なら多次元配列になります。1 次元の `Byte/TYPE` は 0 からなる[バイト配列](byte-array.md)を作ります。プログラムが `java:` 演算子を名指すとき、配列はクラスの要素型を記憶し、それが表す Java の配列として Java メンバーへ渡ります（`String` は `String[]`、`Long/TYPE` は `long[]`）。そのため可変長引数のメンバーは配列を引数の並びとして受け取ります。`java:` 演算子を名指さないプログラムでは、そのままのベクターです。

```clojure
(def mk-a (make-array String 3))
(println (alength mk-a))     ; 3
(println (aget mk-a 0))      ; nil
(def mk-b (make-array Long 2 3))
(println (alength mk-b))     ; 2
(println (vec (make-array Byte/TYPE 2))) ; [0 0]
(println (vec (make-array Long/TYPE 2))) ; [0 0]
```
