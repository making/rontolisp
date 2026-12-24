# 関数名前空間

rontolispはCommon Lispに倣った **Lisp-2** です。関数と変数は別々の名前空間に存在します。

- 裸のシンボルは **変数** として評価されます。`car`
  単独の評価はエラーです(インタプリタでは `The variable car is unbound`、コンパイラではコンパイルエラー)。
- **呼び出し位置** `(f args...)` のシンボルは関数名前空間のみで解決されます。`car`
  という名前の変数が関数 `car` をシャドウすることはありません。`(let ((car 5)) (car (list car 2)))`
  は `5` を返します。
- 関数は `#'name`(`(function name)` のリーダ構文)、`#'(lambda ...)`、`(symbol-function 'name)`
  を通じて **値** になります。これは組み込み演算子(`#'+`, `#'car`, `#'1+`, `#'cadr`)、ユーザ定義の
  `defun`、ラムダで機能します。
- `funcall`/`mapcar`/`reduce` は関数を指す **シンボル**(関数指定子)も受け付けます。`(funcall 'car '(1 2))`
  は `1` を返します。コンパイラはシンボルが引用されたリテラルである場合にこれをサポートします。
- `defun` は関数名前空間に定義し、関数名を返します。`(setq f (lambda ...))` は **変数**
  を関数値に束縛します。これは `(f ...)` ではなく `(funcall f ...)` で呼び出します。
- マクロまたは特殊演算子の `#'`(例: `#'if`, `#'defun`)や、その名前の `funcall` は、未定義の関数と同じく
  演算子名を持つ `undefined-function` を全バックエンドで通知します。

関数値は、すべてのバックエンドで、引数として渡したり、関数から返したり、データ構造に格納したりできます。

**高階関数:**

```lisp
(defun apply-twice (f x) (funcall f (funcall f x)))
(defun square (x) (* x x))
(print (apply-twice #'square 3))    ; => 81
```

**クロージャ(参照によるキャプチャ):**

```lisp
(defun make-counter ()
  (let ((n 0))
    (lambda ()
      (setq n (+ n 1))
      n)))
(setq c (make-counter))
(funcall c) ; => 1
(funcall c) ; => 2
(funcall c) ; => 3
```

**引数としてのラムダ:**

```lisp
(defun apply-twice (f x) (funcall f (funcall f x)))
(print (apply-twice (lambda (x) (+ x 10)) 5))  ; => 25
```

**第一級の値としての組み込み演算子:**

`+`, `car`, `1+` のような組み込み演算子は `#'` を通じて高階関数に渡せます:

```lisp
(print (reduce #'+ '(1 2 3 4 5) :initial-value 0))   ; => 15
(print (reduce #'* '(1 2 3 4 5) :initial-value 1))   ; => 120
(print (mapcar #'car '((1 2) (3 4) (5 6))))          ; => (1 3 5)
(print (mapcar #'1+ '(1 2 3)))                       ; => (2 3 4)
(print (funcall #'+ 3 4))                          ; => 7
(setq my-op #'+)
(print (funcall my-op 10 20))                      ; => 30
(print (funcall (symbol-function 'car) '(9 8)))    ; => 9
```

**コンパイラの制限。** JVM/WASMコンパイラでは、`#'name`
はコンパイル時に判明している関数(ユーザ定義の `defun` と組み込み演算子)に対して解決されます。`--dynamic` モードでは、未解決の `#'name`
は他の未解決参照と同様にランタイムの `eval` 環境に委ねられます。

どのバックエンドでも、組み込み関数の関数値はその組み込みの呼び出しと同じ引数を取ります。`(apply #'append lists)`、`(apply #'< numbers)`、
`(funcall #'gethash key table default)` は直接呼び出したときと同じ結果を返し、引数の数を誤ると `program-error` を通知します。

## COMMON-LISP 関数の再定義

`(defun random ...)` や `(defun length ...)` のような定義は Common Lisp では**未定義動作**であり(CLHS
11.1.2.1.2)、rontolisp のバックエンドも実際に異なります:

- **インタプリタ**は呼び出しを関数セル経由で解決するので、あなたの定義が実行されます。
- **JVM / WASM コンパイラ**は呼び出し位置で標準の演算子を認識してインラインに出力するので、あなたの定義は実行されません。演算子名と最初の該当呼び出し位置を示すコンパイル時警告を出力するため、この食い違いが黙って起きることはありません。

`#'random` はどのバックエンドでもあなたの定義を指します。警告が「定義はその形でなら到達できる」と述べているのはこのためです。どこでも同じ定義を使いたいなら、自分の名前を付けるか、自分のパッケージに
`shadow` してください。組み込み名への `defmethod` は別の話で、どのバックエンドでも動きます: そのジェネリックのデフォルトメソッドになります。

処理系自身が定義したり呼んだりする `%` 名は、`cl-user` では処理系のシンボルです。標準演算子の展開が呼ぶもの(`string=`
が引数の変換に使う `%string`、`%remf-tail`)、バックエンドが演算子として扱うもの(`%check-string`)、同梱ライブラリの補助関数(`bit-and`
が呼ぶ `%bit-check-2`)がこれに当たります。プログラムがそこで `defun`・`defmacro`・`defgeneric`・`defmethod`・`rontolisp:wasm-import`
によってこれを定義すると、処理系が呼ぶものを置き換えてしまうため、どのバックエンドでも定義を示して拒否します。自分のパッケージの中ならその名前は、定義より前に書いた呼び出しでもそのパッケージのシンボルです:
どのバックエンドでも、定義と標準演算子はそれぞれ自分のものを使います。

これらを直接呼ぶこと(`(cl::%remf-tail plist)`)はサポートするインタフェースではありませんが、引数の個数を誤ったときの動作はどのバックエンドでも同じです:
引数を評価したうえで、実行時に `program-error` を通知します(`%REMF-TAIL expects 2 arguments, got 1`)。例外はコンパイラだけが知っていてインタプリタには定義がない形式(`%subseq-core`)で、コンパイラが読むには短すぎる呼び出しは、演算子と呼び出しの位置を示してコンパイル時に拒否します。
