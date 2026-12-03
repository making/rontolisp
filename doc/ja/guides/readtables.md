# リードテーブル

リードテーブルは4つのバックエンドすべてで値です。`*readtable*` がそれを保持し、[`copy-readtable`](../reference/functions/copy-readtable.md) が複製し、[`readtable-case`](../reference/functions/readtable-case.md)・[`set-macro-character`](../reference/functions/set-macro-character.md)・[`set-dispatch-macro-character`](../reference/functions/set-dispatch-macro-character.md)・[`make-dispatch-macro-character`](../reference/functions/make-dispatch-macro-character.md)・[`set-syntax-from-char`](../reference/functions/set-syntax-from-char.md) が変更します。named-readtables の `defreadtable` はこれらで構築します。

```lisp
(let ((*readtable* (copy-readtable nil)))
  (set-macro-character #\! (lambda (s c) (list 'not (read s t nil t))))
  (read-from-string "!done"))
; => (NOT DONE)
```

## リードテーブルを使う読み込み

ソースはフォーム単位で読み、各フォームはそこまで読み進んだ時点のリードテーブルで読みます。

- インタプリタでは、プログラムとそれがロードする各ファイルが対象です。`*readtable*` を変更するフォーム(named-readtables の `in-readtable`、またはその `setf`)は、そのファイルの残りの読み方を変えます。
- コンパイルパス(`-o`)でも同じように読みます。それより前のフォームは `compile-file` と同じ規則で評価します。`:compile-toplevel` を含む `eval-when` 内の変更(`in-readtable` の展開形がこれです)はファイルの残りを読むのに使われ、先にロードした ASDF システムのファイルはロード済みとして扱います。リーダーマクロ関数はコンパイル時に実行し、その戻り値はコンパイル済みプログラムが保持できるデータでなければなりません。クロージャやハッシュテーブルは読み込みエラーです。同じコンパイル内で選ぶ `defreadtable` は、named-readtables のドキュメントが求めるとおり `eval-when` で囲みます。

`load` はすべてのバックエンドで `*readtable*` を束縛するため、変更はファイルの終わりで消えます。

```console
$ cat bang.lisp
(eval-when (:compile-toplevel :load-toplevel :execute)
  (setf *readtable* (copy-readtable nil))
  (set-macro-character #\! (lambda (s c) (list 'not (read s t nil t)))))
(print !nil)
$ rontolisp bang.lisp -o bang.wasm && wasmtime run bang.wasm

T
```

リーダーマクロ関数は、読み込み中のテキストを対象とし、マクロ文字の直後に位置付けられた文字列入力ストリームを受け取ります。関数が読んだシンボルは現在のパッケージに intern されます。値を1つも返さない関数は、その文字をコメントの開始にします。大文字小文字の変換は `readtable-case` に従います。

バッククォートのテンプレート内で使ったリーダーマクロは、Common Lisp と同じくそのテンプレートのカンマを読みます。関数が呼ぶ `read` はテンプレートの内側から読み始め、カンマはテンプレートの評価時に評価されます。

```console
$ cat keep.lisp
(eval-when (:compile-toplevel :load-toplevel :execute)
  (setf *readtable* (copy-readtable nil))
  (set-dispatch-macro-character #\# #\`
    (lambda (s c n) (declare (ignore c n)) (list 'lambda '(%) (read s t nil t)))))
(defmacro keep-if (test xs) `(remove-if-not #`(funcall ,test % 2) ,xs))
(print (keep-if #'> '(1 2 3 4)))
$ rontolisp keep.lisp -o keep.wasm && wasmtime run keep.wasm

(3 4)
```

実行時の [`read`](../reference/functions/read.md)・`read-preserving-whitespace`・[`read-delimited-list`](../reference/functions/read-delimited-list.md)・[`read-from-string`](../reference/functions/read-from-string.md) は、4つのバックエンドすべてで、どの文字ストリームからでも、呼ばれた時点のリードテーブルで読みます。マクロ文字とディスパッチ文字、ほかの文字の構文を与えた文字、空白、エスケープ、大文字小文字の変換が対象です。

```lisp
(defvar *config* (copy-readtable nil))
(set-macro-character #\] (get-macro-character #\)) nil *config*)
(set-macro-character #\[ (lambda (s c) (coerce (read-delimited-list #\] s t) 'vector)) nil *config*)
(setf (readtable-case *config*) :preserve)
(let ((*readtable* *config*))
  (read-from-string "(Port [8080 8443])"))
; => (|Port| #(8080 8443))
```

そのため、自分のソースをリードテーブル経由で読むライブラリがロードできます。named-readtables・cl-interpol(`#?"Hello, ${name}"`)・cl-csv は4つのバックエンドすべてで、jonathan(cl-syntax 経由)はインタプリタと JVM で、cl-annot(`@export`)と rutils はインタプリタでロードできます。

## 制限

- 実行時には、標準の構文だけが組み立てるもの、つまり構造体(`#S`)、複素数(`#C`)、配列(`#nA`)、パス名(`#P`)、`#.`、バッククォートのテンプレートは、標準の構文だけで読みます。そのテキストの文字(文字列の中を除く)の構文をリードテーブルが変えている場合や、大文字小文字の変換が `:upcase` と違う結果になる場合、コンパイル済みプログラムは読み誤らずに `reader-error` を通知します。インタプリタは、文字列ストリームからであればリードテーブルで読みます。
- コンパイル済みプログラムは、どのリードテーブルでも実行時にバッククォートのテンプレートを読みません。``(read-from-string "`(a ,b)")`` はそこで `reader-error` を通知し、インタプリタでは展開形を返します。
- コンパイル済みプログラムでは、実行時に名前が決まるファイルの `load` は標準の構文で読みます。
- ソースでは、エスケープ文字の構文をほかの文字に与えても(`(set-syntax-from-char #\$ #\\)`)効きません。その文字は構成文字のままです。実行時の読み込みでは効きます。
- リードテーブルを変更しないコンパイル済みプログラムでは、`(get-dispatch-macro-character #\# #\()` のような標準のディスパッチ関数は呼び出せません。比較と設定はできます。
