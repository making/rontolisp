# IR のダンプ（`--dump-ir`）

コンパイラが受け取るのは、書いたソースそのものではありません。バックエンドが動く時点で、
フロントエンドはトップレベルの`(load "...")`を織り込み、マクロを展開し、プログラムが参照する
ライブラリを接合し、Scheme のファイルをコアフォームへ下げています。`--dump-ir`はその最終形——
IR をソース順に一行一フォームで——表示し、コンパイルも実行もせずに終了します。

```console
$ cat greeting.lisp
(defmacro shout (s) `(concatenate 'string ,s "!"))
(print (shout "hello"))
$ rontolisp greeting.lisp --dump-ir
#+rontolisp-interpreter (DEFMACRO SHOUT (S) (LIST 'CONCATENATE (LIST 'QUOTE 'STRING) S "!"))
(PRINT (CONCATENATE 'STRING "hello" "!"))
```

呼び出しは展開されています。マクロの定義はコンパイルが消費したもので、リーダ条件
`#+rontolisp-interpreter`が付いているため、インタプリタだけが読みます
（[後述](#the-macros-of-the-program)）。

ダンプはそのまま Common Lisp として読めるので、`rontolisp`に食わせれば同じプログラムと
して動きます。マクロ展開や Scheme の lowering が実際に何を生成したかは、diff 一つで確かめ
られるという意味で、このフラグはフロントエンドの調査用の差分取り向けです。

ダンプは UTF-8 で、対になっていないサロゲート（U+D800..U+DFFF の単独のコードポイント）を
表せません。そこでダンプはそれを読み戻せる形で書きます。文字は`char-name`が返す名前で
`#\U+D800`と書き、それを含む文字列は断片を読み取り時に連結する形で書きます。Java プロ
グラムの`"x\uD800y"`は`#.(CL:CONCATENATE 'CL:STRING "x" (CL:STRING #\U+D800) "y")`と
ダンプされます。

最後の展開はダンプの中で行われます。組み込みマクロの呼び出し（`cond`・`setf`・`unless` な
ど）は、その下にあるコアフォームへと下げられて出力されます。これはインタプリタが評価時に、
コンパイラがコード生成時に施すのと同じ展開です——つまり組み込みマクロが何をしたかも、diff
一つで確かめられます。ローカルの`flet`/`macrolet`/`symbol-macrolet`が同名を覆っている呼
び出しと、下げ先がコンパイルパス固有のランタイム機械である呼び出し（条件設計子、定義フォー
ム、訂正可能な`ccase`・`ctypecase`・`check-type`・`assert`）は、そのままの形で出て消費者に
委ねられます。展開がプログラムの他の部分で決まるフォーム
も同じです。`slot-value`の場所への書き込み（`setf`・`incf`・`push`・`with-slots`の本体）、
プログラムが拡張できるクラス（`error`・`standard-object`・`structure-object`・`stream`）を
節に持つ`typecase`、変数が保持するものの要素への格納（`(setf (aref s 0) c)`。文字列を保持
しているときは変数を設定します）がこれにあたります。消費者が書かれたままのフォームから
読み取るものも、そのまま出力します。`(setf (fdefinition 'name) ...)`と
`(setf (symbol-function 'name) ...)`は、`name`が関数であることをコンパイルに伝えます。関数を
`notinline`と宣言する`locally`は、その関数のコンパイラマクロの適用を止めます。
引用データには立ち入りません。下げられた
ダンプも同じ出力に実行でき、その往復を CLI のテストが確かめています。

引用データは、読み戻すとプログラムが保持していたのと同じオブジェクトになるように出力
されます。一つのフォームのリテラルから二度以上たどり着くノード——ソースの`#n=`ラベルや、
マクロが二か所に埋め込んだ定数——はラベル付きで出力され、循環もラベルで閉じます。

```console
$ rontolisp -e "(print (let ((a '(#1=(x) #1#))) (eq (car a) (cadr a))))" --dump-ir
(PRINT (LET ((A '(#1=(X) #1#))) (EQ (CAR A) (CADR A))))
```

ラベルの有効範囲は一つのフォームです。二つのフォームのリテラルからたどり着くノードは、
最初のフォームの手前で一度だけ定義されます。定義は読み取り時に評価されるフォームで、
各フォームはそのノードを`#.`で読みます。

```console
$ cat shared.lisp
(progn
  (defun f () '(#1=(s) 1))
  (defun g () '(2 #1#)))
$ rontolisp shared.lisp --dump-ir
(CL:EVAL-WHEN (:COMPILE-TOPLEVEL :EXECUTE) (CL:DEFPARAMETER RONTOLISP::%IR-SHARED-0 '((S))))
(DEFUN F NIL '(#.(NTH 0 RONTOLISP::%IR-SHARED-0) 1))
(DEFUN G NIL '(2 #.(NTH 0 RONTOLISP::%IR-SHARED-0)))
```

フォームは、読み戻されるパッケージに合わせて出力されます。`cl`を use しないパッケージ、または
`cl`の名前をシャドウするパッケージの`in-package`の下では、下げた結果の`if`がそのパッケージ自身の
シンボルとして読まれます。そこではフォームを下げず、ソースが綴っていないもの——`nil`・`t`・
バッククォートの`list`——を`cl:`修飾で出力します。`cl`の名前をそのまま読むパッケージでは、
`cl:`修飾の名前は修飾なしの名前と同じシンボルなので、修飾を外してからフォームを下げます。
`(cl:if a b c)`は`(IF A B C)`とダンプされます。

引数が一つの`intern`と`find-symbol`は現在のパッケージを読みます。`cl-user`以外の
パッケージの下で動きうるプログラムでは、コンパイルが最初にその呼び出しを書き下します。IR の
中の呼び出しはこの処理を通過したものです。プログラム自身の呼び出しのほか、ライブラリの
呼び出しもあり、後者は現在のパッケージによらず決まったシンボルを指します。ダンプを読む
コンパイルは、どちらもまだ書き下していない呼び出しとして扱ってしまいます。そこで、こうした
呼び出しを含むフォームは二度出力されます。`#-rontolisp-interpreter`の行は呼び出しの引数を
`%home-spelling`で包んだもので、コンパイルはこれを IR にあった呼び出しとして読みます。
`#+rontolisp-interpreter`の行はそのままの形で、インタプリタが読みます。処理系自身が呼ぶ
`%`名のライブラリによる定義は、コンパイルが丸ごとそのまま扱うので、一度だけ出力されます。

```console
$ cat names.lisp
(defpackage :app (:use :cl))
(in-package :app)
(print (intern "X"))
$ rontolisp names.lisp --dump-ir
...
#-rontolisp-interpreter (PRINT (IF (EQ *PACKAGE* :CL-USER) (INTERN (CL::%HOME-SPELLING "X")) (INTERN "X" *PACKAGE*)))
#+rontolisp-interpreter (PRINT (IF (EQ *PACKAGE* :CL-USER) (INTERN "X") (INTERN "X" *PACKAGE*)))
```

接合された定義のうち、インタプリタが自前で実装している関数——自身のレジストリを操作する
`make-package`などのパッケージ操作、`equalp`、プログラムがメソッドを定義した関数、
`unread-char`を呼ぶプログラムの読み取りが書き換えられる先の補助関数——の定義は、
コンパイルバックエンドだけのものです。ダンプでは、その定義にリーダ条件
`#-rontolisp-interpreter`を付けて出力します。

```console
$ rontolisp -e '(print (package-name (make-package "P")))' --dump-ir
...
#-rontolisp-interpreter (DEFUN MAKE-PACKAGE (%MP-NAME &KEY USE NICKNAMES) ...)
...
(PRINT (PACKAGE-NAME (MAKE-PACKAGE "P")))
```

コンパイルはこの定義を読みます。インタプリタは読み飛ばして自前の実装を使うので、ダンプは
インタプリタでもソースと同じ結果になります。プログラム自身がその名前を定義した場合、その
定義にリーダ条件は付きません。

## プログラムのマクロ

コンパイルは、展開のあいだだけ存在する定義を消費します。`defmacro`・
`define-compiler-macro`・`define-modify-macro`・`defsetf`・`define-setf-expander`・
`define-symbol-macro`、トップレベルの`(setf (macro-function ...))`、それに本体の実行が必要な
`deftype`（実行結果に畳み込みます）です。コンパイルされたプログラムは、これらの定義の
代わりに、フロントエンドが末尾に足す表を参照します。インタプリタは実行しながらマクロを保持
するので、ダンプは消費された定義を元の位置に`#+rontolisp-interpreter`を付けて出力し、表と、
接合された`macroexpand-1`などには`#-rontolisp-interpreter`を付けます。

```console
$ cat ask.lisp
(defmacro twice (x) `(* 2 ,x))
(deftype below (&optional (n (* 2 5))) `(integer 0 ,n))
(print (list (twice 4) (and (macro-function 'twice) t) (typep 9 '(below 5))))
$ rontolisp ask.lisp --dump-ir
...
#+rontolisp-interpreter (DEFMACRO TWICE (X) (LIST '* 2 X))
(DEFTYPE BELOW NIL '(INTEGER 0 10))
#+rontolisp-interpreter (DEFTYPE BELOW (&OPTIONAL (N (* 2 5))) (LIST 'INTEGER 0 N))
(PRINT (LIST (* 2 4) (IF (MACRO-FUNCTION 'TWICE) T NIL) (TYPEP 9 '(BELOW 5))))
(DECLAIM (%DEFTYPE-INSTANCE '(CL-USER::BELOW 5) '(CL-USER::INTEGER 0 5)))
#-rontolisp-interpreter (DEFUN MACRO-FUNCTION (SYMBOL &OPTIONAL ENVIRONMENT) ...)
```

そのため、`macro-function`・`macroexpand`・マクロ名に対する`compile`・マクロ呼び出しの
`eval`は、インタプリタでもコンパイルでも、ダンプからソースと同じ結果を返します。畳み込んだ
`deftype`は二度出力されます。先にコンパイラ向けの畳み込んだ形、続いて書かれたままの形で、
フォームを順に読むインタプリタでは後者が有効になります。トップレベルより下にある定義
（関数本体の中の`defmacro`）は、それを含んでいたフォームの手前に出力されます。

往復はすべてのプログラムで成り立つわけではありません。次の場合、ダンプは元のプログラムと
同じには読み戻せません。

- リードテーブルの変更。ダンプは標準の構文で書かれますが、リードテーブルを切り替えるフォームは
  そのまま残るので、読み戻すと標準の構文のテキストが変更後のリードテーブルで読まれます。
- プリンタが書けない定数。読み取り時評価がフォームの中に置いた関数オブジェクトです
  （クラスオブジェクトは`#.(CL:FIND-CLASS 'name)`と出力されます）。
- 展開済みの呼び出しに対して違う結果を返すコンパイラマクロ。コンパイルが残した呼び出しに、
  インタプリタはダンプ中の定義をもう一度適用します。
- `eval`に渡したリテラルのフォームのうち、コンパイラが拒否するもの。コンパイルはその
  フォームをコンパイルされた`eval`に残して先へ進みますが、ダンプには事前にコンパイルする
  形で入っているので、ダンプのコンパイルはそこで止まります（インタプリタはダンプを実行
  できます）。

プログラムが引き起こすライブラリの接合もダンプに現れるため、`scheme` や `vec:` を使うプログラムの
ダンプには、プログラム本体のフォームに先立ってそれらの定義が並びます。処理系自身が呼ぶ `%` 名の
ライブラリによる定義は`(DEFUN CL::%STRING-COMPARE ...)`のように修飾して出ます。読み戻すと
処理系自身の定義であり、拒否される`cl-user`の定義にはなりません（[関数名前空間](../reference/function-namespace.md)）。プログラム自身の
パッケージがその名前を定義している場合は、書かれたままの綴りで出ます。警告はコンパイル時と
同じ形式で標準エラー出力に出て、標準出力はダンプだけで占められます。

## ターゲットごとの IR

フロントエンドはターゲットのフィーチャー（`#+rontolisp-wasm`・`#+rontolisp-reactor` など）で
読み、ターゲットに合わせて下げます。どのライブラリを接合するか、`main` を持たない Java
プログラムが何をエクスポートするかはターゲットで決まります。そのためダンプは一つのコンパイルの
IR です。`-o` とそのフラグが指すコンパイルの IR を表示し、何も書きません（出力ファイルも、
その横に書くファイルも）。コンパイルのコマンドラインに `--dump-ir` を足すと、そのコンパイルが
コンパイルする IR が出ます。

```console
$ rontolisp Calc.java -o calc.wasm --no-wasi --dump-ir
...
(RONTOLISP:WASM-EXPORT '|Calc.add(int,int)| :AS "add" :PARAMS '(:S32 :S32) :RETURNS :S32)
```

`-o` がなければ、`.wasm` 出力だけが取るフラグ（`--no-wasi`・`--component`・`--no-gc`・
`--host-fetch`・`--host-boundary` など）があれば `.wasm` のコンパイル、`--native` があれば
ネイティブ実行ファイルのコンパイル、どちらもなければ `.class` のコンパイルの IR です。
したがって `rontolisp Calc.java --no-wasi --dump-ir` は同じリアクタを表示し、
`rontolisp Calc.java --dump-ir` は `.class` のコンパイルと同じく拒否されます。`main` の
ないクラスは、ホストが呼び出す場合にしかプログラムにならないためです。コンパイルの拒否は
ダンプでも同じです（たとえば `-o out.class` と `--host-fetch` の組み合わせ）。

ダンプには、あなた自身の到達しない定義も含まれます。コンパイルはそれらを検査し、出力には
含めません（[ツリーシェイキング](wasm.md#optimize-tree-shaking)）。
