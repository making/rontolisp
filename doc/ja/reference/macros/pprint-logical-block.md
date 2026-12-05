# pprint-logical-block

`(pprint-logical-block (stream object &key prefix per-line-prefix suffix) body...)`

`stream`（ストリーム変数。`nil` は `*standard-output*`、`t` は `*terminal-io*` を表します）に論理ブロックを出力し、`nil` を返します。本体の間、変数はプリティストリームを保持し、本体がそこへ出力するものすべてがブロックのテキストになります。前に `prefix`（または `per-line-prefix`）、後ろに `suffix` が付きます。`object` がリストでないときは `write` で印字して本体は評価しません。これは Common Lisp 自身の規則で、リストかどうか分からない値をこのマクロで包んでも安全なのはそのためです。

本体はリストの要素を [`pprint-pop`](pprint-pop.md) で取り出し、リストの終わりで [`pprint-exit-if-list-exhausted`](pprint-exit-if-list-exhausted.md) によって止まります。どちらもブロックを抜けますが、サフィックスは出力されます。本体の中で同じストリームに開いたブロックは入れ子になります。

最も外側のブロックが終わると、その行がレイアウトされ、テキストはブロックを開いたストリームへ出力されます。条件付き改行（[`pprint-newline`](../functions/pprint.md)、`format` の `~_`）はテキストが `*print-right-margin*`（nil なら 80）を越える位置で改行し、改行した行はブロックのインデント（[`pprint-indent`](../functions/pprint.md)）から始まります。ブロックがマージンから `*print-miser-width*` カラム以内で始まると miser スタイルになり、`*print-lines*` 行を越えるとテキストは ` ..` と開いているサフィックスで終わります。`per-line-prefix` は、本体が出力した改行の後も含め、ブロックのすべての行の先頭に付きます。ブロックはストリームの現在のカラムから始まります。文字列出力ストリームならそのカラム、それ以外のストリームではカラム 0 です。カラムを決められないときは左マージンを 0 とする規格の扱いによります。`*print-level*` と `*print-circle*` は参照しません。

```lisp
(let ((*print-right-margin* 16))
  (princ (with-output-to-string (s)
           (pprint-logical-block (s '(alpha beta gamma delta) :prefix "<" :suffix ">")
             (pprint-exit-if-list-exhausted)
             (loop (princ (pprint-pop) s)
                   (pprint-exit-if-list-exhausted)
                   (princ " " s)
                   (pprint-newline :linear s))))))
```

```
<ALPHA
 BETA
 GAMMA
 DELTA>
```
