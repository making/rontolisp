# step

`(step form)`

`form` を評価し、そのすべての値を返します。ステッパーはないので、何も印字せず、`form` の途中で停止することもありません。

```lisp
(multiple-value-list (step (floor 7 2))) ; => (3 1)
```
