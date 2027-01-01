# fboundp

`(fboundp function-name)`

`function-name` が呼び出せる・展開できるものを指すとき `t` を返します: 関数(組み込みまたは `defun`)、マクロ(組み込みまたは `defmacro`)、特殊形式、`cadr` のような `car`/`cdr` 合成です。マクロと特殊オペレータにも真を返す Common Lisp の `fboundp` と一致します。`(setf name)` リストも、クォートされたものも実行時に組み立てたものも関数名で、プログラムが定義した `(setf name)` 関数か[標準のアクセサ](../macros/setf.md)の `(setf name)` 関数があれば `t` です。

関数名でない値は、演算子名を付けた `type-error` を通知します(`FBOUNDP: The value 5 is not of type (OR SYMBOL (CONS (EQL SETF) (CONS SYMBOL NULL)))`)。期待型はそのリストです。wasm-GC バックエンドでは捕捉フォームを含むプログラムの場合に限り、含まなければ引数を検査しません。

コンパイルバックエンドでは、**リテラル**のクォートされた引数はコンパイル時に決定されます(実行中のプログラムだけが定義する名前を除く)。計算された引数は実行時に関数、次に [`special-operator-p`](special-operator-p.md) と [`macro-function`](macro-function.md) と照合されるので、`(fboundp (intern "COND"))` はどのバックエンドでも `t` です。プログラム自身の `defmacro` も同じです。

rontolisp が実装する標準関数は、最初の呼び出しより前から `t` を返します。Lisp で定義され初回使用時に読み込まれるもの(`alphanumericp`、`equalp`、`string<`、`uiop` の関数)も同じです。実装のない標準名(`invalid-method-error`)は `nil` です。コンパイルバックエンドの計算された引数は、プログラムが持つ関数にだけ `t` を返します。計算された指示子を呼び出せるプログラムは、クォートしたデータに書いた組み込み(`'((aref x) (cadr x))`)を持つので、データとして持つ `aref`、`typep`、`car`/`cdr` 合成は `t` を返し、`funcall` で呼べます。実行時に作った名前がそうした組み込みに届くのは、プログラムがその名前を `#'aref`、データ、または文字列リテラルで書いている場合です。文字列リテラルは、`intern` が受け取る綴りのもの(`(intern "AREF")`)か、リテラルの `read-from-string` が読むテキスト(`(read-from-string "aref")`)です。計算した部品から組み立てた名前は届きません。

関数値(`#'fboundp`、たとえば `(mapcar #'fboundp names)`)として使うと、全バックエンドで計算された引数の判定になり、上記の実行時の答えを返します。eval ランタイムが出力に含まれるのは `#'fboundp` を名指しするプログラムだけです。

`t`、`nil`、キーワードは関数を指さないシンボルなので、全バックエンドで `nil` を返します。

[`fmakunbound`](fmakunbound.md) で失効した名前は、リテラルの呼び出し箇所でも再び `nil` を返します。

トップレベル以外の [`defun`](../special-forms/defun.md#below-the-top-level) が定義する関数は、その定義が実行された時点で束縛されます。リテラルの引数でも計算された引数でも、全バックエンドで実行前は `nil`、実行後は `t` を返します。

```lisp
(fboundp 'car) ; => T
```

```lisp
(fboundp 'cond) ; => T
```

```lisp
(defun greet (n) n)
(fboundp 'greet) ; => T
```

```lisp
(fboundp 'no-such-fn) ; => NIL
```

```lisp
(defun (setf fb-first) (value list) (setf (car list) value))
(list (fboundp '(setf fb-first)) (fboundp '(setf fb-none))) ; => (T NIL)
```
