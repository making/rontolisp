# restart-case

`(restart-case form (restart-name (arg...) [:report r] [:interactive i] [:test t] body...)...)`

節ごとに 1 つの**リスタート**をその動的スコープの間確立して `form` を評価します。正常終了時には何も起きません — フォームの値が返り、リスタートは解除されます。フォームの内側で実行中のコード(典型的にはシグナル点で実行される [`handler-bind`](handler-bind.md) ハンドラ)が [`invoke-restart`](../functions/invoke-restart.md) でリスタートを起動すると、制御は `restart-case` まで巻き戻り(途中の `unwind-protect` の cleanup を実行しつつ)、節本体が **restart-case 自身の字句環境で**、起動引数を `arg...` に束縛して実行されます — そのため節本体から外側の関数を `return-from` したり、外側の `tagbody` のタグへ `go` したり(リトライループのイディオム)できます。リスタート名はシンボル、キーワード、または `nil` です。`nil` は無名のリスタートで、[`compute-restarts`](../functions/compute-restarts.md) からだけ得られます。[`find-restart`](../functions/find-restart.md) は最内のアクティブなリスタートを第一級オブジェクトとして返し、`compute-restarts` は全リスタートを列挙します。`:interactive` 関数は [`invoke-restart-interactively`](../functions/invoke-restart-interactively.md) が渡す引数のリストを返します。`:test` 関数があるコンディションに対して偽を返すリスタートは、そのコンディションについては見つかりません。`:report` を描画するのは [`rontolisp --swank`](../../getting-started/swank.md) のデバッガだけです。

`form` が(マクロを介したものも含めて)`error`、`cerror`、`signal`、`warn` の呼び出しであれば、各リスタートはそれがシグナルするコンディションと関連付けられます。`find-restart` と `compute-restarts` は、別のコンディションに対してはそれらを見つけません([`with-condition-restarts`](with-condition-restarts.md))。

`--no-gc` を除くすべてのバックエンドでサポートされます(`--no-gc` は従来どおり主フォームのみへの簡易展開を保ちます)。リスタートシステムを使うプログラムは wasm-GC バックエンドでは EH モードでコンパイルされます。`:report` は文字列か、ストリームを受け取る関数で、[`princ`](../functions/princ.md) がそのリスタートに対して書くものです([`find-restart`](../functions/find-restart.md))。

```lisp
(restart-case (+ 1 2)
  (continue () 99)) ; => 3
```

ハンドラがキーワード名でリスタートを引数付きで起動し、節本体の値がフォーム全体の値になります:

```lisp
(handler-bind ((error (lambda (c) (invoke-restart :reconnect "db-1"))))
  (restart-case (error "connection lost")
    (:reconnect (host) (list :reconnected host)))) ; => (:RECONNECTED "db-1")
```

リトライのイディオム — 節本体から外側の `tagbody` へ `go` で戻ります:

```lisp
(let ((n 0))
  (handler-bind ((error (lambda (c) (invoke-restart 'retry))))
    (tagbody start
      (restart-case
          (progn (setq n (+ n 1)) (when (< n 3) (error "again")))
        (retry () (go start)))))
  n) ; => 3
```
