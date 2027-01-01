# random

`(random limit &optional random-state)`

半開区間 `[0, limit)` の乱数を返します。結果の型は limit に従い、整数の limit は整数を、浮動小数点数の limit は浮動小数点数を返します（そのため `(random 1)` は常に `0` です）。bignum の limit からも、どのバックエンドでも、答えのすべてのビットが乱数となる一様な draw を行います。どのバックエンドも、draw のたびにホストを呼ぶのではなく、プログラム内部の疑似乱数生成器から draw します — インタプリタと JVM は `ThreadLocalRandom`、WASM は組み込みの生成器です。draw が数ナノ秒で済むのはこのためです。ホストがある場合、その生成器は実行ごとに一度だけホストのエントロピー(Preview 1 では WASI `random_get`、`--component` では `wasi:random`)でシードされるため、列は実行のたびに異なります。`--no-wasi` モジュールには尋ねるホストがないので、シードを与えない限り同じ列を繰り返します — [時計と乱数のガイド](../../guides/clock-and-random.md)を参照してください。予測不可能なバイト列が必要な場合はエントロピー API である [`rontolisp:random-bytes`](rontolisp-random-bytes.md) を使ってください。

draw は `random-state` を進めます。省略時は `*random-state*` で、プログラムはこの変数を束縛することも代入することもできます。state のコピー([`make-random-state`](make-random-state.md))は同じ列を繰り返します。同じ state から得られる数はバックエンドごとに異なります。

```lisp
(random 1) ; => 0
(let ((r (random (expt 2 100))))
  (and (integerp r) (< -1 r (expt 2 100)))) ; => T
(let* ((saved (make-random-state)) (first (random 1000000)))
  (= first (random 1000000 saved))) ; => T
```
