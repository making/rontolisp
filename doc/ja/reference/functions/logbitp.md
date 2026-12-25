# logbitp

`(logbitp index integer)`

2 の補数表現の `integer` の第 `index` ビット（0 = 最下位ビット）を調べ、立っていれば `t`、そうでなければ `nil` を返します。負の `integer` には上位に無限個の 1 ビットがあるため、`(logbitp index -1)` はどの `index` でも `t` です。`index` も `integer` もどのバックエンドでも任意の大きさを取れます。整数の幅を越える `index` は符号を読みます。負の `index` は `type-error` を通知します。

```lisp
(logbitp 2 5) ; => T
```

```lisp
(logbitp 1 5) ; => NIL
```
