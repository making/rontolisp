# make-random-state

`(make-random-state &optional state)`

[`random`](random.md) が乱数を取り出して進める生成器である random-state を新しく返します。`t` を渡すと新しいシードから始まります。random-state、または `*random-state*` を表す `nil` を渡すとそのコピーになり、コピーは元の state がそれ以降に返すのと同じ列を返します。それ以外は `type-error` をシグナルします。

```lisp
(let* ((s (make-random-state t)) (copy (make-random-state s)))
  (= (random 1000000 s) (random 1000000 copy))) ; => T
```

random-state は `#<RANDOM-STATE>` と表示され、リーダーはこれを読み戻せません。
