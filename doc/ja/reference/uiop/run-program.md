# uiop/run-program と uiop/launch-program

この 2 つのサブパッケージは、別のプログラムを起動します。`uiop:run-program` は終了を
待ち、プログラムが出力したものを返します。`uiop:launch-program` は待たずに、動いている
プログラムを操作するための `process-info` を返します。**7 個と 19 個のエクスポートは
すべて実装済みです。**

プログラムを起動できるのは、インタプリタ、ネイティブバイナリ、コンパイル済みの
`.class`/`.jar` です。WASI にはプロセスの API がないため、どちらの WASM バックエンドも
起動できません。そこでは両方の関数と、動いているプログラムを扱う関数が、その理由を
述べて `uiop:not-implemented-error` をシグナルします。
[コマンドラインの組み立て](#building-a-command-line)はどこでも動きます。

どの名前も 2 通りの綴りで参照できます。`uiop:run-program` と
`uiop/run-program:run-program` は同じ関数です
([uiop パッケージ](../uiop.md#sub-packages))。

## プログラムを終了まで実行する

| 関数 | 動作 |
|------|------|
| `uiop:run-program` | プログラムを実行して終了を待ち、出力・エラー出力・終了コードを返す |
| `uiop:subprocess-error` | `:ignore-error-status` が真でなく、終了コードが 0 でないときにシグナルされるコンディション |
| `uiop:subprocess-error-code`, `uiop:subprocess-error-command`, `uiop:subprocess-error-process` | そのリーダ。プロセスは `process-info` で、シェルがコマンドを実行した場合は `nil` |
| `uiop:slurp-input-stream`, `uiop:vomit-output-stream` | ストリームを文字列・行・フォームとして読む、別のストリームへ写す、関数に渡す。文字列・ストリーム・ファイルの中身をストリームへ書く。本家のメソッド表をそれぞれ 1 つの分岐にしたもので、プログラムからメソッドは足せない |

コマンドはトークンのリストか文字列です。リストはそのまま実行し、文字列は `/bin/sh` に
渡します。`:force-shell` を指定するとリストもシェルを通ります。`:directory` は作業
ディレクトリです。

```console
$ rontolisp -e '(print (uiop:run-program (list "sh" "-c" "echo $((6 * 7))") :output (list :string :stripped t)))'

"42"
```

## プログラムを動かしたままにする

| 関数 | 動作 |
|------|------|
| `uiop:launch-program` | プログラムを起動し、すぐに `process-info` を返す。コマンドと `:directory` は `run-program` と同じ |
| `uiop:process-info` | 返される値のクラス |
| `uiop:process-info-input`, `uiop:process-info-output`, `uiop:process-info-error-output` | プログラムの入力へのストリームと、2 つの出力からのストリーム。`:stream` を指定して起動したもの以外は `nil` |
| `uiop:process-info-pid` | プロセス ID |
| `uiop:process-alive-p` | プログラムがまだ動いているかどうか |
| `uiop:wait-process` | プログラムの終了を待ち、終了コードを返す |
| `uiop:terminate-process` | プログラムに終了を求める。`:urgent t` なら強制終了する。すでに終了していれば `nil` |
| `uiop:close-streams` | `process-info` が持つストリームを閉じる |

```console
$ cat talk.lisp
(let* ((process (uiop:launch-program '("tr" "a-z" "A-Z") :input :stream :output :stream))
       (in (uiop:process-info-input process)))
  (write-line "hello" in)
  (close in)
  (print (read-line (uiop:process-info-output process)))
  (print (uiop:wait-process process))
  (uiop:close-streams process))
$ rontolisp talk.lisp

"HELLO"
0
```

- **待つ前に出力を読んでください。** パイプに溜められる量には上限があります(Linux では
  64 KiB)。上限に達するとプログラムは書き込みの途中で止まるため、誰も出力を読んでいない
  プログラムに対する `wait-process` は戻ってこないことがあります。先に出力を読むか、
  ファイルに書かせるか、`nil` のままにしてください。
- 書き込んだ内容は、ストリームに対して `finish-output` か `close` を呼んだときにプログラムへ
  届きます。もう読んでいないプログラムへの書き込みはエラーをシグナルします。
- シグナルで終了したプログラムに対して、`wait-process` は 128 にシグナル番号を足した値を
  返します。`terminate-process` が送ったシグナルなら、2 番目の値がその番号です。

## ストリームの引数

どちらの関数も `:input`、`:output`、`:error-output` を取ります。

| 値 | プログラムが読み書きする先 |
|----|----------------------------|
| `nil` (既定値) | ヌルデバイス |
| `:interactive` | このプロセス自身のストリーム |
| 文字列かパス名 | そのファイル。`:if-input-does-not-exist` は `:error` か `:create`、`:if-output-exists` と `:if-error-output-exists` は `:supersede`、`:append` (ファイルが必要)、`:error` のいずれか |
| `t` | `*standard-input*`、`*standard-output*`、`*error-output*` |
| ストリーム | そのストリーム |
| `:output` | 出力と同じ先。`:error-output` だけが取る |
| `:stream` | パイプ。`launch-program` だけが取る |
| それ以外 | `slurp-input-stream` か `vomit-output-stream` が処理する値。`run-program` だけが取る: `:string`、`:lines`、`(:string :stripped t)`、関数 |

パイプで送受信するのは UTF-8 の文字です。`:element-type '(unsigned-byte 8)` を指定すると
オクテットになります。

別のプログラムと共有できるのは、このプロセス自身の標準ストリームだけです。それ以外の
ストリームを入力に渡すと、プログラムは起動前に取った残りの内容の写しを読みます。出力に
渡した場合は、プログラムが書いた内容を終了後にそのストリームへ写します。写すのは、
`run-program` では関数が戻る前、`launch-program` では `wait-process` を呼んだときです。

## コマンドラインの組み立て

| 関数 | 動作 |
|------|------|
| `uiop:escape-sh-command`, `uiop:escape-windows-command`, `uiop:escape-shell-command` | トークンのリストを 1 つのコマンドラインにする。順に `/bin/sh` 向け、Windows 向け、ホストのシェル向け。文字列はすでにコマンドラインとして扱う |
| `uiop:escape-sh-token`, `uiop:escape-windows-token`, `uiop:escape-shell-token` | トークン 1 つ。必要な場合だけクォートする |
| `uiop:escape-command`, `uiop:escape-token`, `uiop:easy-sh-character-p` | 上の関数の土台 |

いずれも文字列を組み立てるだけの関数で、4 つのバックエンドすべてで動きます。

```lisp
(uiop:escape-sh-command '("cc" "-o" "out file" "a$b"))   ; => "cc -o \"out file\" \"a\\$b\""
```
