# symbol-plist

`(symbol-plist symbol)`

シンボルの属性リスト全体 — [`get`](get.md) が引く指標と値の対 — を返します。何もなければ `nil` です。シンボルは名前で比較され plist を保持する実体セルを持たないため、リストは `get` が書き込むのと同じプログラム全体で 1 つの名前キーのストアから得られます。`(setf (symbol-plist symbol) list)` はリスト全体を置き換え、以後 `symbol-plist` はそのリスト自体を返します。

シンボルでない値は、演算子名を付けた `type-error` を通知します(`SYMBOL-PLIST: The value 5 is not of type SYMBOL`)。wasm-GC バックエンドでは捕捉フォームを含むプログラムの場合に限り、含まなければ引数を検査しません。

```lisp
(symbol-plist 'no-props) ; => NIL
```

```lisp
(setf (get 'my-sym 'color) :red)
(symbol-plist 'my-sym) ; => (COLOR :RED)
```
