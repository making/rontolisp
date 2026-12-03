# symbol-name

`(symbol-name symbol)`

シンボルの名前を文字列として返します。リーダーは Common Lisp と同じくエスケープされていないシンボルを大文字化する([リーダーのケースのガイド](../../guides/reader-case.md)を参照)ため、シンボルは大文字化された名前を報告します — `(symbol-name 'foo)` は `"FOO"`、`(symbol-name 'car)` は `"CAR"` で、Common Lisp と同じ答えです。キーワードの先頭の `:`、[`gensym`](gensym.md)/[`make-symbol`](make-symbol.md) の結果の `#:` プレフィックス、そしてパッケージ修飾子は、いずれもシンボルの所在を示すもので名前の一部ではないため取り除かれます — [`princ`](princ.md) が印字するテキストと同じです(`prin1` はそれらを保ちます)。`nil` と `t` はシンボル `NIL`/`T` なので、他のシンボルと同様に大文字化された名前を報告します。

名前はどのバックエンドでも名前ごとに 1 つのオブジェクトで、等しい文字列リテラルと同じオブジェクトです。そのため `:test` を指定しない表(`eql` の表)をシンボルの名前で引くと、登録したエントリーが見つかります。名前は定数なので変更しないでください。

シンボルでない値は、演算子名を付けた `type-error` を通知します(`SYMBOL-NAME: The value 5 is not of type SYMBOL`)。wasm-GC バックエンドでは捕捉フォームを含むプログラムの場合に限り、含まなければ引数を検査しません。

リーダーはシンボル名の Common Lisp エスケープ構文をサポートします: バックスラッシュは次の 1 文字をそのまま名前の一部にし、`|...|` の複数エスケープはパイプの間のすべて — 空白や終端文字を含む — を名前の一部にします。`'|when used|` は `"when used"` という名前の 1 つのシンボルで、`'|Foo|` は混在ケースを保ちます。エスケープされたコロンはパッケージマーカーではなく名前の一部です: `'|a:b|` は現在のパッケージの `"a:b"` という名前の 1 つのシンボルで、`prin1` は `|a:b|` と印字します。

```lisp
(symbol-name 'foo) ; => "FOO"
```

```lisp
(symbol-name :bar) ; => "BAR"
```

```lisp
(symbol-name 'car) ; => "CAR"
```

```lisp
(intern (symbol-name 'round-trip)) ; => ROUND-TRIP
```

```lisp
(eq (symbol-name 'car) (symbol-name (intern "CAR"))) ; => T
```

```lisp
(symbol-name '|when used|) ; => "when used"
```

```lisp
(symbol-name '|a:b|) ; => "a:b"
```
