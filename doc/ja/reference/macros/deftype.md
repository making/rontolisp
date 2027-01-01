# deftype

`(deftype name lambda-list body...)`

`name` を後続の [`typep`](typep.md)/[`typecase`](typecase.md) の型テストで使える型として定義し、`name` を返します。本体は、その名前が表す型指定子を返します (`(satisfies predicate)` の本体は指定した述語を呼び出します。名前がさらに別の型名へ展開される形も可能です)。本体からは定義の周囲の変数・関数・マクロが見え、本体は型が最初に使われる時点で実行されます。引数ありの `deftype` では、複合型指定子 `(name args...)` は、ラムダリストを `args` に束縛して本体が返す型指定子を表します。初期値形式のない `&optional`/`&key` パラメータは `*` になります。パラメータがすべて省略可能な場合、名前だけの指定は `(name)` と同じです。

コンパイルパスは型をコンパイル時に解決します。そのため、コンパイルしたプログラムでは、トップレベル以外（関数本体や条件分岐の中）で定義した型もプログラムの開始時点から存在し、同じ名前を複数回定義した場合は最後の定義がプログラム全体で使われます。また、実行中のプログラムにしかわからないもの（関数のパラメータや、値が計算または代入される変数）を本体が読む型は認識されません。

```lisp
(deftype my-even () '(satisfies evenp))
(list (typep 4 'my-even) (typep 3 'my-even)) ; => (T NIL)
```

```lisp
(deftype vec-of (n) `(simple-vector ,n))
(list (typep (vector 1 2) '(vec-of 2)) (typep (vector 1 2 3) '(vec-of 2))) ; => (T NIL)
```

```lisp
(let ((limit 5))
  (deftype below-limit () `(integer 0 (,limit))))
(list (typep 4 'below-limit) (typep 5 'below-limit)) ; => (T NIL)
```
