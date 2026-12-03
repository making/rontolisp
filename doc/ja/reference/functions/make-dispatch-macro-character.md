# make-dispatch-macro-character

`(make-dispatch-macro-character char &optional non-terminating-p (readtable *readtable*))`

`char` を空のディスパッチテーブルを持つディスパッチマクロ文字にし、`t` を返します。テーブルは [`set-dispatch-macro-character`](set-dispatch-macro-character.md) で埋めます。`non-terminating-p` が真なら `char` はトークンの途中に現れてもかまいません。4つのバックエンドすべてで動作します。

ソースはすべてのバックエンドで現在のリードテーブルを使って読みます。インタプリタはプログラムとロードするファイルをフォーム単位で読み、コンパイルパスはコンパイル時の `eval-when` が残したリードテーブルで各フォームを読みます。実行時の `read`・`read-preserving-whitespace`・`read-delimited-list`・`read-from-string` も、4つのバックエンドすべてで、どの文字ストリームからでも現在のリードテーブルで読みます([リードテーブル](../../guides/readtables.md))。

```lisp
(let ((*readtable* (copy-readtable nil)))
  (make-dispatch-macro-character #\!)
  (set-dispatch-macro-character #\! #\v (lambda (s c n) (vector (read s t nil t))))
  (read-from-string "!v42"))
; => #(42)
```
