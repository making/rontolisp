# assoc

`(assoc key alist &key test key)`

連想リスト(`(key . value)` ペアのリスト)を検索し、car が `key` に一致する最初のペアを返します。一致するものがなければ `nil` を返します。既定では `eql` で比較します。省略可能な `:test` キーワードに関数指定子を渡すと、別の比較関数を使えます(文字列キーには `#'equal` など)。省略可能な `:key` キーワードに渡したセレクタ関数は、比較の前に各ペアの car へ適用されます。返されるペアは連想リストと構造を共有します。リストでない `alist` や、探索が末尾まで達したドットリストは `type-error` を通知します。探索が達した要素がペアでないときも同様ですが、`nil` は読み飛ばします。キーではなく値で検索するには `rassoc` を使います。

```lisp
(assoc 'b '((a . 1) (b . 2))) ; => (B . 2)
```

```lisp
(assoc "b" '(("a" . 1) ("b" . 2)) :test #'equal) ; => ("b" . 2)
```

```lisp
(assoc 2 '((1 . a) (2 . b)) :key (lambda (k) (+ k 1))) ; => (1 . A)
```

```lisp
(handler-case (assoc 1 5) (type-error (e) (princ-to-string e))) ; => "ASSOC: The value 5 is not of type LIST"
```
