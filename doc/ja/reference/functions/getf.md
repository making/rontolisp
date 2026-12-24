# getf

`(getf plist indicator &optional default)`

プロパティリスト (インジケータと値が交互に並ぶ平坦なリスト) の中で `indicator` に続く値を返します。インジケータがない場合は `default` を返します。`default` を省略した場合は `nil` です。`getf` は関数なので、`default` はインジケータが見つかるかどうかにかかわらず評価されます。インジケータが存在してその値が `nil` の場合は、デフォルトではなく `nil` を返します。

リストはインジケータが見つかるところまで読まれます。末尾の値が欠けていれば `nil` になり、末尾がリストでなければ `type-error` を通知します (`(getf 5 :a)`)。wasm-GC のバックエンドでは、これにはエラーを捕捉するフォームを含むプログラムであることが必要で、含まなければ呼び出しはトラップします。

プロパティの書き込みには [`(setf (getf place indicator) value)`](../macros/setf.md)、削除には [`remf`](../macros/remf.md) を使います。

```lisp
(getf '(:a 1 :b 2) :b) ; => 2
```

```lisp
(getf '(:a 1) :on-delete :restrict) ; => :RESTRICT
```

```lisp
(let ((p (list :a 1))) (setf (getf p :a) 2) p) ; => (:A 2)
```
