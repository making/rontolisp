# class-name

`(class-name class)`

クラスメタオブジェクト — [`find-class`](find-class.md) や [`class-of`](class-of.md) が返すもの — の名前シンボルを返します。クラスメタオブジェクトでない引数は、SBCL と同じく総称関数の no-applicable-method エラーをすべてのバックエンドで通知します。`(class-name 5)` は `No applicable method: CLASS-NAME on INTEGER` と報告する `no-applicable-method-error`(`error` の一種)です。`(setf (class-name class) name)` はメタオブジェクトの名前を変えます。`find-class` は古い名前に対して引き続きそれを返します。

```lisp
(class-name (class-of "hello")) ; => STRING
```
