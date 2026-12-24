# values

`(values form...)`

複数の値を返します。通常の（単一値の）文脈では `prog1` のように全ての引数が評価され、最初の値が結果になります。`(values)` は nil になります。余分な値はコンシューマである [`multiple-value-bind`](../macros/multiple-value-bind.md)、[`multiple-value-list`](../macros/multiple-value-list.md)、[`multiple-value-call`](../macros/multiple-value-call.md)、[`nth-value`](../macros/nth-value.md) が、自身のフォームである `values` か、呼び出した関数の結果位置にある `values` から受け取ります。それ以外の位置（引数、束縛、最後より前のフォーム）にある `values` は主値だけを渡し、後には何も残しません。結果が通常のフォームである関数は単一の値を供給します（余った変数は nil を読みます）。関数オブジェクト `#'values` もすべての引数を返します。

```lisp
(multiple-value-list (values 1 2 3)) ; => (1 2 3)
```

```lisp
(values 1 2 3) ; => 1
```

```lisp
(multiple-value-list (progn (values 1 2) 42)) ; => (42)
```
