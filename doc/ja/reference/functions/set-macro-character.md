# set-macro-character

`(set-macro-character char function &optional non-terminating-p (readtable *readtable*))`

`char` を、リーダーが `(function stream char)` を呼ぶマクロ文字にし、`t` を返します。関数の値がデータムです。値を1つも返さない関数(`(values)`)は `char` をコメントの開始にします。`non-terminating-p` が真なら `char` はトークンの途中に現れてもかまいません。標準のマクロ関数を設定すると(`#\]` の下に `(get-macro-character #\))` など)、その文字は元の標準文字と同じように読まれます。4つのバックエンドすべてで動作します。

ソースはすべてのバックエンドで現在のリードテーブルを使って読みます。インタプリタはプログラムとロードするファイルをフォーム単位で読み、コンパイルパスはコンパイル時の `eval-when` が残したリードテーブルで各フォームを読みます。実行時の `read`・`read-preserving-whitespace`・`read-delimited-list`・`read-from-string` も、4つのバックエンドすべてで、どの文字ストリームからでも現在のリードテーブルで読みます([リードテーブル](../../guides/readtables.md))。

```lisp
(let ((*readtable* (copy-readtable nil)))
  (set-macro-character #\] (get-macro-character #\)))
  (set-macro-character #\[ (lambda (s c) (cons 'vector (read-delimited-list #\] s t))))
  (read-from-string "[1 2 (+ 1 2)]"))
; => (VECTOR 1 2 (+ 1 2))
```
