# get

`(get symbol indicator &optional default)`

シンボルの属性リストから `indicator` のエントリを読み、なければ `default` を返します。`(setf (get symbol indicator [default]) value)` で書き込みます（`default` は評価されるだけで使われません）。シンボルは名前で比較され plist を保持する実体セルを持たないため、ストアはプログラム全体で 1 つの名前キーのテーブルです。

シンボルでない値は、`(setf (get ...))` を通しても、演算子名を付けた `type-error` を通知します(`GET: The value 5 is not of type SYMBOL`)。wasm-GC バックエンドでは捕捉フォームを含むプログラムの場合に限り、含まなければ引数を検査しません。

```lisp
(setf (get 'my-sym 'color) :red)
(get 'my-sym 'color) ; => :RED
```

```lisp
(get 'my-sym 'absent :fallback) ; => :FALLBACK
```
