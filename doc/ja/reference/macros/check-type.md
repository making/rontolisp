# check-type

`(check-type place typespec [string])`

`place` を評価し、値が指定された型でなければ `simple-type-error` をシグナルします。型に合致していれば nil を返します。このコンディションは `type-error` で、`type-error-datum` は値、`type-error-expected-type` は型指定子です。`simple-condition` でもあるため、`simple-condition` 節で捕捉でき、`simple-condition-format-control` でメッセージを読めます。リスタートシステムを使うプログラムでは、失敗は `store-value` リスタートの内側でシグナルされます。[`handler-bind`](handler-bind.md) ハンドラが新しい値を渡して [`store-value`](../functions/store-value.md) を起動すると、その値は `place` に格納されて再び検査され、合致するまで繰り返します。リスタートシステムを使わないプログラムではライト展開のままとなりリスタートは確立されません。`setf` で格納できない place や、局所関数を呼び出す place も同様です。

型指定子は [`typep`](typep.md) が受け取るものすべてです。標準の型名、クラス、コンディション、構造体、`deftype`、複合形式の `(or ...)`、`(and ...)`、`(not ...)`、`(member item...)`、`(eql object)`、`(satisfies function)`、`(mod n)`、および `(integer 0 9)` のような範囲付き数値型（`*` は無制限、`(bound)` のリスト表記は排他境界）で、複合形式は他のどの型指定子も含められます。どこにも定義されていない型指定子と `restart` は検査されず、place を評価して nil を返します。`generic-function`、`structure-class`、`logical-pathname`、`extended-char` は、`typep` がここではそう答えない値も受け入れます。代わりに関数、クラス、パス名、文字を検査します。エラーメッセージは `place` を書かれたとおりに示し、その中のマクロ呼び出しを展開しません。省略可能な文字列は検査に失敗してから評価され、「of type ...」の部分を置き換えます。

```lisp
(let ((n 5)) (check-type n (integer 0 9)) n) ; => 5
(handler-case (let ((n 12)) (check-type n (integer 0 9)))
  (type-error (c) (list (type-error-datum c) (type-error-expected-type c))))
; => (12 (INTEGER 0 9))
(handler-bind ((type-error (lambda (c) (store-value 3))))
  (let ((n "5")) (check-type n integer) n)) ; => 3
```

捕捉されない検査失敗は実行を中断するため、静的な形で示します。

```console
(let ((n 12)) (check-type n (integer 0 9)))
; error: The value of n is 12, which is not of type (integer 0 9).
```
