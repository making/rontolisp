# read-delimited-list

`(read-delimited-list char &optional stream recursive-p)`

`stream`(省略時は標準入力)から `char` までデータムを読み、`char` を消費して、リストとして返します。`char` は通常、終端マクロ文字なので、トークンはその直前で終わります。4つのバックエンドすべてで動作します。

ソースはすべてのバックエンドで現在のリードテーブルを使って読みます。インタプリタはプログラムとロードするファイルをフォーム単位で読み、コンパイルパスはコンパイル時の `eval-when` が残したリードテーブルで各フォームを読みます。実行時の `read`・`read-preserving-whitespace`・`read-delimited-list`・`read-from-string` も、4つのバックエンドすべてで、どの文字ストリームからでも現在のリードテーブルで読みます([リードテーブル](../../guides/readtables.md))。

```lisp
(read-delimited-list #\) (make-string-input-stream "1 (2) x)")) ; => (1 (2) X)
```
