# コンパイルされた eval の制限

`eval` は 3 つのバックエンドすべてで動作します。インタプリタでは完全なツリーウォーク評価器そのものです。WASM コンパイラと JVM コンパイラは、フォームを実行時に実行する小さなツリーウォークインタプリタ（`_eval`/`_apply`/`_store` とヘルパー `_envLookup`/`_lookup`）を出力に埋め込みます。そのため、別個の評価器やパーサーは不要です。

コンパイルされた `eval`（WASM および JVM）は、レキシカル環境と永続的なグローバル環境を実装し、インタプリタとの一致を目指しています。自己評価アトム、変数参照、クロージャ、特殊フォームと高階関数（`let`、`lambda`、`cond`、`while`、`setq`、`setf`、`push`、`pop`、`funcall`、`apply`、`mapcar`、`mapc`、`reduce`、ネストした `eval` など）、組み込みマクロ、および任意の関数や解釈されたクロージャの適用はすべて、インタプリタと同じように動作します。すべてを列挙するのではなく、相違点を以下に挙げます。

## 事前にコンパイルされるリテラルのフォーム

プログラムがクォートして `eval` に渡すフォームは、プログラムのコンパイル時に分かっています。それがコンパイルされた `eval` ではインタプリタと同じように実行できないフォームなら、代わりにプログラムとともにコンパイルされます。構造体、クラス、コンディション型、総称関数、メソッド、マクロのいずれかを定義するフォーム、ラムダリストキーワード（`&optional`、`&rest`、`&key` など）でパラメータを束縛するフォーム、プログラムのマクロや `setf` エクスパンダを呼ぶフォームがこれにあたります。[`compile`](../reference/functions/compile.md) にクォートして渡すラムダ式もすべて同様です。コンパイルされたフォームは、呼び出しのある場所で、呼び出しが実行されるときに、空のレキシカル環境で実行されます。その中の定義はトップレベルより下の定義としてプログラム全体から見え、その中で定義したマクロは後でコンパイルされるフォームで使えます。それについてのコンパイラの警告はプログラムの警告です。

```lisp
(eval '(defstruct point x (y 2)))
(list (point-y (make-point :x 1))
      (funcall (compile nil '(lambda (&optional (a 7)) a)))) ; => (2 7)
```

それ以外のクォートされたフォームはコンパイルされた `eval` が実行するので、リテラルのフォームと実行時に組み立てたフォームは一つの環境を共有します。`defpackage`、`deftype`、`define-symbol-macro`、`defsetf` など、コンパイルパスがトップレベルでしか受け付けない演算子を含むフォーム、そのような `defsetf` が定義したアクセサを使うフォーム、コンパイラが拒否するフォームもコンパイルされた `eval` が実行します。最後の場合、プログラムはそのフォームだけをコンパイルされた `eval` に残してコンパイルされます。実行時に組み立てる、または読むフォーム（`(eval (read))`、計算される部分を持つバッククォートのフォーム）は常にコンパイルされた `eval` が実行し、以下の制限を受けます。

## コンパイルされた `eval` の制限

コンパイルされた `eval`（WASM および JVM）がインタプリタと異なるのは、以下の場合だけです。

- **実行時に構築された `lambda` はラムダリストキーワードを解釈しません。** コンパイルされた `defun`/`lambda` フォームは `&optional`/`&rest`/`&key` をサポートし（コンパイル時に脱糖されます）、そのようなコンパイル済み可変長関数を `eval` から呼び出すことはできます。しかし eval されるフォームの中にのみ存在する lambda、例えば `(eval '(funcall (lambda (&rest r) r) 1 2))` はパラメータを位置的に束縛し — `&rest` は通常のパラメータ名として扱われます — 引数の個数も検査しません。ラムダリストキーワードを持たない実行時 lambda は、インタプリタと同様に引数の個数の誤りを `program-error` として通知します。ラムダリストキーワードを持つリテラルのフォームは[事前にコンパイルされ](#literal-forms-compiled-ahead)、プログラム自身のトップレベル定義が [`compile`](../reference/functions/compile.md) に渡す定義も事前にコンパイルされるため、どちらもこの制限を受けません。
- **グローバル変数はコンパイルされたコードと `eval` で共有されます。** `setq`/`defvar`/`defparameter`/`defconstant` は、その値を実行時 `eval` のグローバル環境にミラーします。そのため、eval された式は、コンパイルされたプログラムが定義したグローバルを読むことができます（例: `(setq add10 (make-adder 10))` の後に `(eval '(funcall add10 100))` は `110` を返します）。eval された代入（`setq`、`setf`、`push`、`pop`）はコンパイルされた変数にも書き込むため、コンパイルされたコードからも見えます。スペシャル変数（プログラムの、または eval されたフォームの `defvar`/`defparameter`）は、コンパイルされたコードと同じく現在の動的束縛を通して読み書きされ、それを束縛する eval されたフォーム（`let`、仮引数、`loop` の変数）は動的に束縛します。そこから呼ばれた関数はその束縛を読みます。変数を `special` と宣言するフォームも同じです。`(set ...)`（または `(setf (symbol-value ...) ...)`）も両方に書き込みます。ミラーされるのはグローバル変数だけです。トップレベルフォームの*レキシカル*変数 — `let`/`loop`/`do` の変数 — はミラーされません。これは `eval` が空のレキシカル環境で評価するという Common Lisp の規定に一致します（`(let ((x 5)) (eval 'x))` はどのバックエンドでもグローバルの `x` を読み、それが無ければ `unbound-variable` を通知します）。
- **`pprint-logical-block` はサポートされません。** それ以外の組み込みマクロと、`block`、`return-from`、`tagbody`、`go`、`catch`、`throw`、`unwind-protect`、`progv`、`flet`、`labels` は動作します。実行時展開の表がこれらを受け持ち、eval された `defvar` と `special` の `declaim` はその名前をスペシャルにします。`pprint-logical-block` は、関数が見つからない演算子と同じく、その名前の `undefined-function` を通知します。実行時 `load` が読むファイルの中の `in-package` と `defpackage` は処理されず、`nil` を返します。`declaim` は `nil` を返し、`special` だけを処理します。自分のフォームで `defpackage` を `eval` に渡す(`(eval '(defpackage ...))`)プログラムはパッケージを作る仕組みを持ち、その `eval` が実行するすべての `defpackage` がパッケージを作ります。
- **eval されたフォームが定義したシンボルマクロは eval されたフォームにだけ存在し、プログラムのトップレベルの `define-symbol-macro` はコンパイルされたコードにだけ存在します。** eval された `define-symbol-macro` の名前は、以後の eval されたフォームから展開形を通して読み書きされます。プログラムのトップレベルのものは `defmacro` と同じくコンパイル時に消費されるので、eval されたフォームからは見えません。eval された `macrolet` の `&environment` パラメータは nil です。
- **`setf` の place として届くのは `car`、`cdr` とその合成、`first` から `tenth`、`rest`、`nth`、`gethash`、`aref`、`svref`、`row-major-aref`、`elt`、`char`、`schar`、`getf`、`get`、`slot-value`、`symbol-value`、`symbol-function`、`fdefinition`、`macro-function`、それらを包む `the`、それらに展開されるマクロの呼び出し、プログラムが定義する `(setf name)` 関数を持つ place（`defclass` のアクセサを含む）、および eval された `defsetf` か `define-setf-expander` が定義した place です。** 構造体アクセサや eval された `defun` だけが定義する `(setf name)` 関数など、それ以外の place に代入する eval されたフォームは何も代入しません。
- **フォームから届く標準の関数、変数、マクロは、プログラムがそのフォームをどう作るかで決まります。** 関数は、出力にコンパイルされた関数のレジストリを通じて解決されます。ほとんどの関数は常に存在します。`typep`、`coerce`、`aref`、`format`、`error`、`sqrt` など、およびマクロの実行時展開は、それを名指しするプログラムにだけコンパイルされ、プログラムがデータとして綴ったフォームはそれらを名指ししたことになります。`(eval '(typep x 'integer))`、`(eval (list 'aref v 0))`、`(eval '(dolist (x l) (print x)))` は動作します。名前はプログラムの引用データのどこにあってもよく、`(eval (cdr (assoc k '((:add push 1 l) (:drop pop l)))))` も動作します。プログラムがロードするシステムのデータでは、単独の名前とリストの先頭の名前だけが数えられます。実行時に読む、または組み立てるフォーム（`(eval (read))`、`(eval (intern name))`、実行時 `load`）はどの名前でも指せるので、そのようなプログラムは標準の関数、変数、コンディション型を持ち、その分だけ大きくなります。文字列リテラルはプログラム自身のデータなので、名指しするのはそこに綴られた名前だけです。`(eval (read-from-string "(typep x 'integer)"))` と `(eval (list (intern "TYPEP") x ''integer))` が持つものは `(eval '(typep x 'integer))` と同じです。これが成り立つのは、キーワード引数のない `read-from-string` がリテラルを読む場合と、`intern`、`find-symbol`、`make-symbol` がリテラルから作る場合です。ただし、どのリテラルもリーダ、シンボルを作る関数、`load`、パッケージのシンボルを走査する操作を名指しせず、プログラムがリードテーブルの構文を変えない（`set-macro-character` など）ことが条件です。`uiop:eval-input`、`uiop:eval-thunk`、`uiop:standard-eval-thunk`、`uiop:load-from-string` は、渡されたものの `eval` として数えます。文字列リテラルと引用したフォームが名指しするのは、そこに綴られた名前だけです。それ以外を渡すと、関数を渡す場合を除き、どの名前でも指せます。すべてを持つプログラムでも例外は、持つと特に大きくなる次の関数です。これらはプログラム自身が名指しする必要があり、プログラムのどこかに `#'truename` と書けば足ります。
  - `--component` ではモジュールを非同期モードにする `sleep` と、ライブラリ定義の枝刈りをすべて止める `load`（プログラム自身のコードが `load` を呼んでいれば使えます）。
  - パス名とファイルシステムの関数（`pathname`、`truename`、`probe-file`、`directory` など。`open` は常に存在します）。
  - `get-decoded-time`、`encode-universal-time`、`decode-universal-time`、ビット配列全体の演算（`bit-and` など）、`make-two-way-stream`、`make-echo-stream`、`make-concatenated-stream` とその構成要素を返す関数。
  - リードテーブルの関数、プリティプリンタ（`pprint` など）、パッケージを変更する関数（`make-package`、`shadow`、`unintern` など）、`compile-file`、CLOS プロトコルの関数（`add-method`、`initialize-instance` など）。
- **マクロが届くのは評価されるフォームだけで、名前を通して届きます。コンパイルされたコードには届きません。** プログラムのコードにあるマクロ呼び出しはコンパイル時にすべて展開されるので、実行時に定義または置き換えたマクロがそれらを変えることはありません。実行時に組み立てた、または読み込んだフォームは、`eval`、[`compile`](../reference/functions/compile.md)、実行時の `load` がインタプリタと同じように展開します（`&whole`、分配ラムダリストや `&key`、展開関数からのプログラムの関数の呼び出し）。展開されるのは次のマクロです。
  - それより前に評価された `defmacro`、`define-modify-macro`、`(setf (macro-function ...))` が定義したマクロ。`fmakunbound` するか、その名前に関数を格納するまで有効です。
  - プログラムがトップレベルで、またはそれより下で定義するマクロ（後者はその定義が実行された後）。ただし、`(eval (list 'my-macro 1))` のようにプログラムがコードのどこかでそのマクロ名をクォートしているか、実行時にフォームを読み込む（`(eval (read))`）場合に限ります。後者ではプログラム自身のマクロがすべて持ち込まれます。

  プログラムのそれ以外のマクロや、読み込んだフォームが名指すスプライスされたライブラリのマクロを呼び出すと、`undefined-function` を通知します。プログラムがトップレベルで定義するマクロの `&environment` は nil です。`macroexpand` と `macroexpand-1` は実行時に定義されたマクロを展開し、リテラルのクォートされた引数を持つ呼び出しはコンパイル時に展開結果へ畳み込まれます。プログラムのそれ以外のマクロに対してはエラーを通知します。
- **実行時のリーダーはバッククォート文字を認識しません。** プログラムのソースにあるバッククォートのテンプレートは読み込み時に展開されます。コンパイル済みプログラムの `(read-from-string "`(1 ,x)")` はエラーを通知します。
- **`defstruct` はコンパイル時のみです。** `defstruct` はコンパイル前に生成関数へ展開されるため、コンストラクタ/アクセサ/述語を `eval` から呼び出すことはできますが、実行時に組み立てたフォームの中で新しい構造体を定義したり、アクセサを `setf` の place として使うことはできません。リテラルのものは[事前にコンパイルされます](#literal-forms-compiled-ahead)。`#S(...)` リテラルも同様にコンパイル前に解決されるため、`eval` の中では認識されません。
- **CLOS サブセットはコンパイル時のみです。** `defstruct` と同様に、`defclass`/`define-condition`/`defgeneric`/`defmethod` はコンパイル前に展開されます。総称関数・reader/accessor・コンストラクタを `eval` から呼び出すことはできますが、実行時に組み立てたフォームの中でクラス、コンディション、メソッドを定義することはできません。リテラルのものは[事前にコンパイルされます](#literal-forms-compiled-ahead)。
- **`rontolisp` パッケージの関数はサポートされません。** `rontolisp:version`、`rontolisp:fetch`、`rontolisp:http-handler`、`rontolisp:await`、`rontolisp:futurep`、`rontolisp:json-parse`、`rontolisp:json-stringify` は直接コンパイルされます（定数、インライン呼び出し、または組み込まれるライブラリ関数）。実行時 `eval`/`load` では `undefined-function` を通知します。

これらの相違は設計に由来します。実行時 `eval` は、実際に出力にコンパイルされた関数のコンパイル時レジストリに対して名前で演算子を解決し、組み込み関数はコンパイルされたコードと共有されます。
