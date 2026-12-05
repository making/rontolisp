# pprint-fill pprint-linear pprint-tabular

`(pprint-fill stream object &optional colon-p at-sign-p)` -- `(pprint-linear stream object &optional colon-p at-sign-p)` -- `(pprint-tabular stream object &optional colon-p at-sign-p tabsize)`

リスト `object` を `stream`（出力ストリーム指定子）に、`write` で書いた要素を空白で区切った論理ブロック（[`pprint-logical-block`](../macros/pprint-logical-block.md)）として出力します。`colon-p`（既定値は真）が真なら括弧で囲みます。`at-sign-p` は無視します。違いは各要素の後の条件付き改行で、`pprint-fill` は 1 行に収まるだけの要素を並べ、`pprint-linear` は全要素を 1 行に並べるか各要素を 1 行ずつ置き、`pprint-tabular` は `pprint-fill` の要素を幅 `tabsize`（既定値 16）カラムの列に揃えます。リストでない値は `write` と同じように出力します。いずれも nil を返します。

```lisp
(let ((*print-right-margin* 20))
  (pprint-fill t '(alpha beta gamma delta epsilon))
  (terpri)
  (pprint-tabular t '(a b c d e f) t nil 6))
```

```
(ALPHA BETA GAMMA
 DELTA EPSILON)
(A     B     C
 D     E     F)
```
