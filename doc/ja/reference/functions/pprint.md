# pprint pprint-newline pprint-indent pprint-tab

`(pprint object &optional stream)` -- `(pprint-newline kind &optional stream)` -- `(pprint-indent relative-to n &optional stream)` -- `(pprint-tab kind colnum colinc &optional stream)`

`pprint` は改行してから `object` を読み戻せる形式で出力し、値を返しません。オブジェクトのレイアウトは行わず、長いリストも 1 行のままです。

残りの 3 つは、`stream` で進行中の論理ブロック（[`pprint-logical-block`](../macros/pprint-logical-block.md) か `format` の `~<...~:>` が開いたもの）のレイアウトを指示し、nil を返します。

- `pprint-newline` は、ブロックの行が分かれうる位置を示します。`:linear` は、それを含むセクションが 1 行に収まらないときに改行します。そのためブロックの linear の改行は、すべて改行するか、どれも改行しないかのどちらかです。`:fill` は、次のセクションが行の残りに収まらないか、前のセクションが 1 行に収まらなかったときに改行します。`:miser` は `:linear` と同じですが、miser スタイルのときだけです。`:mandatory` は常に改行します。改行の直前の空白は出力されません。
- `pprint-indent` は、ブロックの次の行が始まる位置を決めます。`:block` はブロックの最初の文字のカラムから、`:current` は現在のカラムから `n` を数えます。次の改行以降の行に適用され、miser スタイルでは無視されます。
- `pprint-tab` は、`format` の `~T` と同じようにカラムを進めます。`:line`（`~T`）と `:line-relative`（`~@T`）は行頭から、`:section`（`~:T`）と `:section-relative`（`~:@T`）はセクションの先頭から数えます。

それ以外のストリームでは、また `*print-pretty*` が nil の間は、何もしません。知らない種類を渡すと `type-error` を通知します。

```lisp
(let ((*print-right-margin* 10))
  (princ (with-output-to-string (s)
           (pprint-logical-block (s nil)
             (dotimes (i 8)
               (unless (zerop i) (princ " " s) (pprint-newline :fill s))
               (princ "A" s))))))
```

```
A A A A A
A A A
```
