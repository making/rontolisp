# methods

`(methods multifn)`

multimethod のメソッドテーブルを、ディスパッチ値からメソッドのラムダへのマップとして返します。マップはコピーで、以降の `defmethod` や `remove-method` は反映されません。行のキーは `defmethod` が取ったディスパッチ値で、クラスはクラス値です。`nil` の行、`Object` の行、デフォルトの行も含まれます。引数は `get-method` と同じく multimethod の名前です。

```clojure
(defmulti f :t)
(defmethod f :a [x] 1)
(defmethod f :b [x] 2)
(println (sort (keys (methods f)))) ; (:a :b)
(println ((get (methods f) :b) {})) ; 2

(defmulti g class)
(defmethod g String [x] 1)
(println (keys (methods g)) (contains? (methods g) String)) ; (java.lang.String) true
```
