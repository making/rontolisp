# defmethod

`(defmethod name [qualifier] (param... ) body...)`

総称関数 `name` にメソッドを追加し、そのメソッドのメタオブジェクトを返します（先行する [`defgeneric`](defgeneric.md) がなければ総称関数を暗黙に作ります）。返すのは [`compute-applicable-methods`](../functions/add-method.md) がそのメソッドに返すオブジェクトで、[`method-qualifiers`](../functions/add-method.md) はメソッドの修飾子を返します。コンパイルされたプログラムがメソッドのメタオブジェクトを持つのは総称関数プロトコル（[`add-method`](../functions/add-method.md)）に言及する場合だけで、それ以外ではそこでの `defmethod` の値はメソッドの関数です。specializer は**任意の**必須引数に付けられ、`(var specializer)` と書きます:

- `(var (eql literal))` — 引数がそのリテラル（キーワード、クォートされたシンボル、数値、文字）のときにマッチ。素の名前は先に定義された [`defconstant`](defconstant.md) として解決され、その値にマッチします。それ以外の名前は変数で、下のフォームと同様に評価されます。`(eql (find-class 'name))` はそのクラスオブジェクト（`(find-class 't)` を含む）にマッチします。`(eql (compute-key 'x))` のようなそれ以外のフォームはメソッドの定義時に一度だけ評価され、メソッドはその値と `eql` な引数にマッチします。定義が実行されるまで、そのメソッドは適用されません
- `(var class-name)` — [`defclass`](defclass.md) クラスとそのサブクラスのインスタンスにマッチ
- `(var struct-name)` — [`defstruct`](defstruct.md) 型のインスタンスにマッチ（ディスパッチャは構造体述語と同じインスタンスタグをテストします）
- `(var type-name)` — 組み込み型（`integer`、`fixnum`、`float`、`double-float`、`number`、`string`、`simple-string`、`symbol`、`keyword`、`character`、`cons`、`list`、`null`、`hash-table`、`function`、`bit-vector`、`vector`、`simple-vector`、`array`、`pathname`、`package`、`readtable`、`random-state`、`restart`、`stream` と `string-stream` などのそのサブタイプなど）にマッチ。`logical-pathname` は受け付けますが何にもマッチしません（論理パス名は通常のパス名です）。`fixnum` と `bignum` はどちらもすべての整数に、`double-float` はすべての浮動小数点（[データ型](../data-types.md#float-types)）にマッチします。`function` は funcallable インスタンス（`closer-mop:funcallable-standard-class` のインスタンス）にも、`stream` は Gray ストリームクラスのインスタンスにもマッチします。`package` 引数は [`typep`](../macros/typep.md) がパッケージとみなすものにちょうどマッチし、`keyword`/`symbol` より先に判定されます。そのため「`package` メソッド + [`find-package`](../functions/find-package.md) を呼んで再帰する非特定化メソッド」という designator のイディオムが停止します
- `(var metaclass-name)` — `class` はすべてのクラスオブジェクト（[`find-class`](../functions/find-class.md) と [`class-of`](../functions/class-of.md) が返すもの）に、`standard-class` は `defclass` と `defstruct` が定義したものに、`built-in-class` は組み込みクラスのものにマッチ。`structure-class` は受け付けますが何にもマッチしません（構造体のクラスオブジェクトは `standard-class` です）
- `(var method-metaobject-class)` — `generic-function`、`standard-generic-function`、`method`、`standard-method`、`method-combination` と closer-mop の `standard-accessor-method`、`standard-reader-method`、`standard-writer-method`、`eql-specializer` はクラスで、[`defclass`](defclass.md) のスーパークラス、型、[`find-class`](../functions/find-class.md) の名前としても使えます。これらのインスタンスは [`add-method`](../functions/add-method.md) とその仲間の総称関数・メソッドのメタオブジェクトです。それらを使わないコンパイル済みプログラムでは総称関数の値は普通の関数で、そこでは `standard-method` を除くこれらのクラスの `make-instance` はエラーを通知します
- 名前の代わりにクラスオブジェクト（`#.(class-of 1)`）を書くと、そのクラス名と同じ意味になります
- `(var t)` または素の `var` — デフォルトメソッド

呼び出しはマッチする最も特定的なメソッドを実行します: まず `eql` メソッド、次にクラスメソッド（サブクラスがスーパークラスより先）、次に組み込み型（引数のクラスのクラス優先順位リストのとおり、サブタイプがスーパータイプより先。`fixnum`、`integer`、`number` の順、`simple-vector`、`vector`、`array` の順、`string-stream`、`stream` の順）、最後にデフォルトメソッドの順です。メソッドを定義した順序は影響しません。マッチがなければエラーを通知します。同じ specializer を再定義すると以前のメソッドを置き換えます。ラムダリストは必須引数の後に `&optional`/`&rest`/`&key` を続けられます（ディスパッチャは末尾を `apply` で転送します）。本体はドキュメント文字列と `(declare ...)` で始められます（どちらも無視されます）。

```lisp
(defclass animal () ())
(defclass dog (animal) ())
(defgeneric speak (x))
(defmethod speak ((x dog)) "woof")
(defmethod speak ((x animal)) "some sound")
(defmethod speak ((x integer)) "a number")
(defmethod speak ((x (eql :cat))) "meow")
(defmethod speak (x) "?")
(list (speak (make-instance 'dog)) (speak (make-instance 'animal))
      (speak 42) (speak :cat) (speak "s")) ; => ("woof" "some sound" "a number" "meow" "?")
```

## ラムダリストの合同性

各メソッドのラムダリストは総称関数のラムダリストと**合同**でなければなりません（CLHS 7.6.4）。必須引数の数と `&optional` 引数の数が等しく、`&rest` または `&key` を両方が持つか両方が持たず、`defgeneric` が `&key` の後に挙げたキーワードをすべてメソッドが受け付けること（自身の `&key` に書く、`&allow-other-keys` を書く、または `&key` なしの `&rest` を書く）が条件です。総称関数のラムダリストは `defgeneric` のもの、なければ最初のメソッドのものです。`initialize-instance`、`reinitialize-instance`、`shared-initialize`、`print-object` は標準のラムダリストを持ちます。合同でないメソッドは追加されず、`defmethod` はそれが実行される位置で `program-error` を通知します（全バックエンド共通）。

```console
(defgeneric scale (x factor &optional offset))
(defmethod scale ((x integer) factor) (* x factor))
;; Unhandled condition: DEFMETHOD SCALE: the method has fewer optional arguments than the generic function
```

## setf メソッド

`name` には関数名 `(setf reader)` も書けます: メソッドは `reader` の *setf 関数*の一部となり、`(setf (reader arg...) value)` は新しい値を**先頭**パラメータとして（CL の setf 関数の引数順）ディスパッチします。[`defclass`](defclass.md) の `:accessor` と同名の setf メソッドは、アクセサの writer メソッドを隠すのではなくマージされます。`#'(setf reader)` は第一級関数としての writer です。`(defgeneric (setf reader) ...)` も同様に動作し、インラインの `(:method ...)` 節も使えます。

```lisp
(defclass sbox () ((v :initarg :v :reader content)))
(defmethod (setf content) (new (b sbox)) (setf (slot-value b 'v) new))
(let ((b (make-instance 'sbox :v 1)))
  (setf (content b) 42)
  (content b)) ; => 42
```

## メソッド修飾子と `call-next-method`

ラムダリストの前に `:before`、`:after`、`:around` の**修飾子**を置くと補助メソッドを追加できます（標準メソッド結合）。1 回の呼び出しでは:

- 適用される `:around` メソッドが最も特定的なものから順に実行され、それぞれが残りをラップします。
- 次に `:before` メソッドが最も特定的なものから順に副作用として実行されます。
- 次に最も特定的な基本（修飾子なし）メソッドが実行され、その値が結果になります。
- 最後に `:after` メソッドが**最も特定的でないもの**から順に副作用として実行されます。

短形式の [`:method-combination`](defgeneric.md) のもとでは修飾子の集合が変わります。プライマリメソッドは代わりに**結合名**を修飾子として持ち（`(defmethod total + ((x account)) ...)`）、`:around` は従来どおり全体をラップします。総称関数のメソッド結合が認識しない修飾子（短形式での `:before`/`:after`、結合名のないプライマリ、標準結合での未知の修飾子）は定義された位置で受理され、適用されるメソッドにそれが含まれる呼び出しでエラーをシグナルします（適用されないメソッドは無視されます）。適用できるプライマリメソッドがない呼び出しは、どの `:around` メソッドも実行される前にエラーをシグナルします。

基本メソッドや `:around` メソッドの中では、`(call-next-method)` が次に特定的でないメソッドを呼び出し（パラメータに代入したり束縛し直したりしていても、メソッドが呼び出されたときの引数を渡します。`(call-next-method arg...)` と書けば新しい引数を渡します）、`(next-method-p)` はそのようなメソッドが存在するかを返します。`#'call-next-method` と `#'next-method-p` は関数値として使えます。次のメソッドがない状態で `call-next-method` を呼ぶとエラーになります。

```lisp
(defclass point () ((x :initarg :x :accessor px)))
(defclass point3d (point) ((z :initarg :z :accessor pz)))
(defgeneric describe-point (p))
(defmethod describe-point ((p point)) (list :x (px p)))
(defmethod describe-point ((p point3d)) (append (call-next-method) (list :z (pz p))))
(defmethod describe-point :around ((p point)) (list :point (call-next-method)))
(describe-point (make-instance 'point3d :x 1 :z 3)) ; => (:POINT (:X 1 :Z 3))
```

適用可能なメソッドはすべて結合に加わります。たとえば `(eql 1)` や `fixnum` のメソッドの次のメソッドは `integer` のメソッドです。制限が 1 つあります。specializer が計算される形式（`(eql (compute-key 'x))`、変数、`(eql (find-class 'name))`）の場合、結合するのは同じ specializer のメソッドとデフォルトメソッドだけで、値のクラスに対するメソッドは加わりません。コンパイルパスでは `defmethod` はトップレベル以外の位置でもサポートされます。`let`/`let*` の本体の中（メソッド本体はその束縛を閉じ込められます）、条件式、ループ、関数本体の中のいずれでもかまいません。コンパイルされたプログラムがディスパッチできるメソッドはコンパイル時に固定されます。メソッドはどのバックエンドでもそのフォームが実行された時点で有効になり、フォームより先に実行された呼び出しからは見えません。

## 組み込み関数名へのメソッド定義

組み込み関数の名前（`close`、`open-stream-p`、`stream-element-type` など）にメソッドを定義すると、**その組み込み関数が総称関数のデフォルトメソッドになります**。specializer に指定したクラスのインスタンスではメソッドが実行され、それ以外の引数では組み込みの動作がそのまま残ります（最も限定的でない基本メソッドからの `(call-next-method)` も組み込みに到達します）。そのため自作のストリームクラスに `close` メソッドを定義しても、実際のファイルストリームに対する `(close stream)` は動作し続けます。ユーザーがデフォルトメソッド（specializer なし）を定義した場合は、そちらが組み込みを完全に置き換えます。

```lisp
(defclass counter () ((n :initform 3)))
(defmethod length ((c counter)) (slot-value c 'n))
(list (length (make-instance 'counter)) (length "abcd")) ; => (3 4)
```

ライトサブセット: これはすべてのバックエンドで動作します — コンパイルパスではその名前の呼び出しが生成されたディスパッチャを経由し、フォールスルーが元の組み込みになります。実行時に計算した名前による呼び出しや [`eval`](../functions/eval.md) が実行するフォームも同じディスパッチャに到達します。対象はネイティブの組み込み関数に裏付けられた名前のみです。展開として実装されている名前（`mapcar`、`sort`、`format` など）にはメソッドを定義できず、組み込み名への単純な `defun` はコンパイルパスでは引き続き無視されます。
