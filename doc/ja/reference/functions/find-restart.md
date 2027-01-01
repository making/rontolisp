# find-restart

`(find-restart identifier [condition])`

`identifier`(シンボルまたはキーワード)という名前の最内のアクティブなリスタートを第一級のリスタートオブジェクトとして返します。該当がなければ `nil` を返します。リスタートオブジェクトを渡した場合は、アクティブな間だけそのまま返ります。返ったオブジェクトは [`invoke-restart`](invoke-restart.md) に渡したり [`restart-name`](restart-name.md) で読んだりできます。`condition` を渡すと、別のコンディションと関連付けられた([`with-condition-restarts`](../macros/with-condition-restarts.md))リスタートは見つかりません。どのコンディションとも関連付けられていないものは見つかります。`:test` 関数が `condition`(省略時は `nil`)に対して偽を返すリスタートも見つかりません。

```lisp
(restart-case
    (let ((r (find-restart 'retry)))
      (list (null r) (restart-name r)))
  (retry () nil)) ; => (NIL RETRY)
```

[`princ`](princ.md) はリスタートの `:report` を、なければその名前を書き、[`prin1`](prin1.md) は `#<RESTART NAME>` を書きます。型は `restart` ですが、`type-of` は `cons` を返します。

```lisp
(restart-case (format nil "~a, ~s" (find-restart 'retry) (find-restart 'retry))
  (retry () :report "Try again" nil)) ; => "Try again, #<RESTART RETRY>"
```
