# compute-restarts

`(compute-restarts [condition])`

アクティブなすべてのリスタートレコードを最内から順に並べたリストを返します(1 つの [`restart-case`](../macros/restart-case.md) の各節は記述順です)。各要素は [`restart-name`](restart-name.md) に応答し、型は `restart` で、[`invoke-restart`](invoke-restart.md) に渡せます。同じ `condition` に対して [`find-restart`](find-restart.md) が見つけないもの、つまり別のコンディションと関連付けられたリスタートと、`:test` 関数が偽を返すリスタートは含みません。

```lisp
(restart-case
    (restart-case (mapcar (function restart-name) (compute-restarts))
      (aaa () nil)
      (bbb () nil))
  (ccc () nil)) ; => (AAA BBB CCC)
```
