# documentation

`(documentation name doc-type)` / `(setf (documentation name doc-type) docstring)`

`name` の `doc-type` に対するドキュメント文字列を読み書きします。プログラムが
`documentation` を名指す (呼び出し、`#'documentation`、`eval` や計算した名前を含む)
ときだけ、そのプログラム自身の定義の docstring が表に保持されます: `defun`
(`(setf name)` 関数を含む)、`defmacro`、`defgeneric` は `'function`、
`defvar`/`defparameter`/`defconstant` は `'variable`、`defclass`・`define-condition`・
`deftype` は `'type`、`defstruct` は `'type` と `'structure` の両方です。
`documentation` を名指さないプログラムは docstring を持たず、変わらずコンパイルされます。
`(setf (documentation ...) ...)` は実行時に文字列を保存し、その値を返します。

簡易版: 関数オブジェクト (`#'f` や lambda) を `name` にした場合と、上記以外の
doc-type は `nil` を返します。どちらも総称関数です: プログラムが `documentation` や
`(setf documentation)` に定義したメソッドは、その引数に対して動きます。

```lisp
(defun greet () "hi" (list 'hello))
(documentation 'greet 'function) ; => "hi"
(setf (documentation 'greet 'function) "Says hi.") ; => "Says hi."
(documentation 'greet 'function) ; => "Says hi."
```
