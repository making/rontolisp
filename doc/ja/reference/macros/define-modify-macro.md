# define-modify-macro

`(define-modify-macro name (parameter...) function [documentation])`

`(name place argument...)` が `(function place argument...)` の値を `place` に格納するマクロ `name` を定義します。これは `function` を通じた `place` の read-modify-write です。`place` の部分式は 1 回だけ評価され、次に引数が評価され、`place` はその後で読まれます。末尾の `&rest` パラメータは呼び出しにスプライスされます。省略可能なドキュメント文字列は無視されます。トップレベルより下の定義と、コンパイル済みプログラムが実行時に評価する定義は、展開後の [`defmacro`](../special-forms/defmacro.md) と同じように動作します。

```lisp
(define-modify-macro maxf (lo) max) ; => MAXF
```
