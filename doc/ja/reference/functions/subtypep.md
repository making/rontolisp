# subtypep

`(subtypep type1 type2 &optional environment)`

`type1` が `type2` のサブタイプかどうかを、組み込み型の束 (例: `integer` ⊂ `rational` ⊂ `real` ⊂ `number`、`string` ⊂ `vector` ⊂ `array`/`sequence`) とクラスレジストリの祖先集合 (`defclass`/`define-condition` 階層) に対して判定します。CL と同じく 2 値を返します: 判定結果と、それが「決定」かどうかを示す `valid-p` です (下記参照)。浮動小数点はすべて 1 つの double なので `double-float` と `long-float` は `float` に集約され、`single-float` (`short-float` はこれに集約されます) は binary32 が保持できる部分集合です ([データ型](../data-types.md)): `(subtypep 'single-float 'double-float)` は `t`、逆方向は nil です。文字の型名は 1 つの文字型に集約され、`base-string` / `simple-base-string` も同じ理由で集約されます。一方 `simple-` 系は集約されません: fill pointer・`:adjustable t`・displacement があれば simple でない配列・文字列になるため、`simple-vector` / `simple-array` / `simple-string` は `vector` / `array` / `string` の真部分型であり、逆方向は nil です。パックド配列の要素幅である `bfloat16` ([データ型](../data-types.md)) は rontolisp の拡張で、`single-float` に集約されるのではなくその*下*に位置します: この型を持つスカラは存在しないため、`(subtypep 'bfloat16 'float)` は `t`、`(subtypep 'float 'bfloat16)` は nil です。`file-stream`、`string-stream`、`synonym-stream`、`two-way-stream`、`broadcast-stream`、`echo-stream`、`concatenated-stream` はそれぞれ ANSI のクラス優先順位リストどおり `stream` の直下にあり (したがって echo ストリームは two-way ストリームではありません)、Gray ストリームのクラスも同様です。funcallable クラス (メタクラスが `closer-mop:funcallable-standard-class` のクラス) と `generic-function` は、インスタンスが関数なので `function` の下にあります。`environment` は受け付けて無視します。環境はグローバルなものが 1 つだけです。

どちらの引数も型名の代わりにクラスメタオブジェクトを渡せます: [`find-class`](find-class.md) や [`class-of`](class-of.md) が返すものは自分自身のクラスを指し示すため、メタオブジェクトは型名の綴りとまったく同じように比較されます。両方の引数は実行時に計算されたものでも構いません。JVM / WASM コンパイラではリテラル (クオート) の組はコンパイル時に定数へ畳み込まれ、それ以外は同じ束の上で実行時に判定されます。4 つのバックエンドすべてが同じ答えを返します。

複合指定子はクオートでも実行時計算でも、どちらの側にも書けます。`(or ...)` はいずれかの枝のサブタイプなら真、`(and ...)` はすべての連言のサブタイプなら真です。サブ側に置いた場合は `(or ...)` がすべての枝、`(and ...)` がいずれかの連言を要求します。それ以外の頭部はサブ側では頭部そのものへ簡約されます — 制限付き指定子は頭部の部分集合を表すからです。したがって `(subtypep '(integer 0 10) 'integer)` は `t` で、ベクタに対する `(subtypep (type-of a) 'vector)` も `t` です。スーパー側で同じ簡約を行うのは不健全なので (そちら側では複合指定子のほうが小さい型です)、`(subtypep 'integer '(integer 0 10))` は nil です。配列指定子どうしは upgrade 後の要素型、次元、simple かどうかで比較します。したがって `(subtypep '(simple-array character (*)) 'simple-string)` は `t`、`(subtypep 'string '(simple-array character (*)))` は nil です。文字型が 1 つなので、ここでの文字列は `(array character (*))` です。`(member ...)` や `(eql ...)` どうしは要素で比較し、[`deftype`](../macros/deftype.md) で定義した型は、名前で書いても複合指定子 `(name args...)` で書いても、その展開形として答えます。`(not ...)`・`(satisfies ...)`、および他の指定子に対する `(member ...)`・`(eql ...)` はこの lite 版 `subtypep` が nil を返す「未知」です。

第 2 値は CL の `valid-p` で、その判定が「決定」なのか「判断できない」なのかを表します。`t` の答えは常に決定です — 証明できたときにしか返さないからです。nil の答えは、型 *名* どうしの組であれば決定です (名前の束は完全に決定できます)。一方、それ以外の複合指定子が関わる場合は `nil nil` (未決定) になります — 上記の複合規則は肯定方向しか証明しないからです。配列指定子どうし、列挙どうしは正確に読むので、その nil は決定です。したがって `(subtypep '(and (cons symbol *) (cons * symbol)) '(cons symbol symbol))` は `nil nil` を返します: 実際には同じ型を表しますが、対ごとの規則ではそれを見抜けません。第 2 値を読むには多値フォーム ([`multiple-value-bind`](../macros/multiple-value-bind.md)・[`multiple-value-list`](../macros/multiple-value-list.md)・[`nth-value`](../macros/nth-value.md)) が必要で、通常の呼び出し位置では主値だけが見えます。関数オブジェクト `#'subtypep` も同じ 2 つの値を返します。差異: 未知の型 *名* に対して、ここでは `nil t` を返します (CL 処理系は `nil nil` を返すことがあります)。

```lisp
(subtypep 'integer 'number) ; => T
```

```lisp
(multiple-value-list (subtypep 'number 'integer)) ; => (NIL T)
```

```lisp
(multiple-value-list (subtypep '(satisfies evenp) 'integer)) ; => (NIL NIL)
```

```lisp
(subtypep 'type-error 'error) ; => T
```

```lisp
(defclass animal () ())
(defclass dog (animal) ())
(list (subtypep (find-class 'dog) (find-class 'animal))
      (subtypep (find-class 'animal) (find-class 'dog))) ; => (T NIL)
```

```lisp
(list (subtypep '(integer 0 10) 'integer)
      (subtypep 'integer '(integer 0 10))) ; => (T NIL)
```

```lisp
(list (subtypep 'simple-vector 'vector)
      (subtypep 'vector 'simple-vector)) ; => (T NIL)
```

```lisp
(list (subtypep 'bfloat16 'float)
      (subtypep 'float 'bfloat16)) ; => (T NIL)
```

```lisp
(defclass counter-stream (rontolisp:fundamental-character-output-stream) ())
(list (subtypep 'string-stream 'stream)
      (subtypep 'stream 'string-stream)
      (subtypep 'counter-stream 'stream)) ; => (T NIL T)
```
