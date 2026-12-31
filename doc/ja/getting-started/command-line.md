# コマンドラインオプション

`rontolisp --help` はすべてのオプションを、所属ごとにグループに分けて説明します。グループは、
どの実行でも使える共通オプション、フロントエンド (ソース言語。ファイルの拡張子か
`--source-language` で決まる) ごとのオプション、バックエンド (`-o` で決まる) ごとの
オプションです。

```bash
rontolisp --help                              # すべてのグループ (--help=all と同じ)
rontolisp --help=frontend:java,backend:wasm   # 共通オプション、Java、WASM
```

`--help=` にはグループ名をカンマ区切りで渡します。共通オプションは常に表示されます。
存在しないグループ名は、存在するグループ名の一覧とともに拒否されます。表示する複数の
グループに属するオプションは、そのうち最初のグループで説明し、残りのグループでは末尾で
名前だけを挙げます (`See backend:jvm for --dynamic, --optimize, ...`)。値は
`--optimize=size` と同じく `=` でつなげて書きます。

どのグループにもないオプションは無視されず、拒否されます
(`unknown option '--simdd' (try: rontolisp --help)`)。サブコマンド `format`、`test`、
`build`、`notices` には、それぞれ専用のヘルプがあります (`rontolisp test --help`)。

## グループ

| グループ | オプション |
|---|---|
| `common` | `-h`, `-v`, `-e`, `-o`, `--source-language`, `--dump-ir` |
| `frontend:common-lisp` | `--system-path`, `--dist`, `--fetch-systems`, `--feature`, `--swank` |
| `frontend:clojure` | `-A`, `-M`, `-X`, `--nrepl`, `--java-update-snapshots` |
| `frontend:scheme` | `--scheme-standard` |
| `frontend:starlark` | `--starlark-standard` |
| `frontend:java` | `--java-source-path`, `--java-source-dep`, `--java-metadata-repository`, `--java-repository`, `--java-snapshots`, `--java-update-snapshots`, `--java-parameters`, `--java-reflection-report`, `--wasi-logging` |
| `backend:interpreter` | `--stack`, `--buffered-output`, `--simd`, `--parallel`, `--blas`, `--gpu`, `--java-classpath`, `--java-dep`, `--warn-java-reflection`, `--swank`, `--nrepl`, `--java-repository`, `--java-snapshots`, `--java-update-snapshots` |
| `backend:jvm` | `--class-name`, `--no-main`, `--maven-coordinates`, `--emit-pom`, `--java-release`, `--java-static`, `--dynamic`, `--optimize`, `--no-prune`, `--warnings-as-errors`, `--warnings-file`, `--progress`, `--simd`, `--parallel`, `--blas`, `--gpu`, `--java-classpath`, `--java-dep`, `--warn-java-reflection`, `--java-repository`, `--java-snapshots`, `--java-update-snapshots` |
| `backend:wasm` | `--no-gc`, `--no-wasi`, `--host-random`, `--host-output`, `--host-fetch`, `--host-sockets`, `--host-timer`, `--host-boundary`, `--reentrant`, `--emit-js-glue`, `--emit-worker-entry`, `--report-locations`, `--dynamic`, `--optimize`, `--no-prune`, `--warnings-as-errors`, `--warnings-file`, `--progress`, `--simd`, `--wasi-logging` |
| `backend:component` | `--component`, `--emit-wit`, `--scaffold-wit`, `--world`, `--no-gc`, `--no-wasi`, `--report-locations`, `--dynamic`, `--optimize`, `--no-prune`, `--warnings-as-errors`, `--warnings-file`, `--progress`, `--wasi-logging` |
| `backend:native` | `--native`, `--native-target`, `--native-cpu`, `--report-locations`, `--dynamic`, `--optimize`, `--no-prune`, `--warnings-as-errors`, `--warnings-file`, `--progress`, `--simd` |

バックエンドは次のとおりです。`interpreter` は `rontolisp` のプロセス内でプログラムを実行します
(`-o` なし)。`jvm` は `-o OUT.class`、`OUT.jar`、`OUT.war` に、`wasm` は `-o OUT.wasm` に、
`component` は `-o OUT.wasm --component` に、`native` は `--native -o OUT` で実行ファイルに
コンパイルします。

## コンパイルの段階 (`--progress`)

コンパイル (`-o`) は、既定では進行状況を表示しません。`--progress` を付けると、実行中の段階を
標準エラー出力に示します。段階ごとに所要時間を 1 行で示し、長い段階では 15 秒ごとに経過時間も
示します。

```console
$ rontolisp Hello.java -o hello.wasm --progress
progress: reading the Java source: 0.4 s
progress: expanding macros: 0.1 s
progress: adding the libraries the program uses: 1.4 s
progress: removing unused definitions: 0.3 s
progress: generating WebAssembly: 1.4 s
progress: optimizing WebAssembly: 0.5 s
progress: shortening the code: 0.1 s
```

`--progress=details` では、クラス数、関数の数、バイト数のように、各段階で読んだ量と作った量も
示します。どちらを付けても、出力はバイト単位で同じです。
[Maven プラグイン](../compiling/maven-plugin.md#a-java-project)は、指定しなくても同じ段階を
ログに出します。

## ネイティブバイナリのヒープ

ヒープはマシンのメモリの 80% まで伸びます。Linux でのコンパイル (`-o`) では、ヒープは 1 GiB
(上限の半分がそれより小さければ、その大きさ) から始まり、コンパイルが保持するデータに
必要なだけ伸びます (`-XX:GCTimeRatio=1`)。プロセスの大きさは、小さなプログラムのコンパイルで
0.2〜0.7 GB、最も大きな例である Spring Boot アプリケーションの Worker で 4 GB です。プログラムを
実行するときのヒープは、回収がまれになるまで伸びます。

コマンドラインのヒープのオプション (`-Xmx4g`、`-XX:GCTimeRatio=12`) はコンパイルの設定より
優先されます。`RONTOLISP_COMPILE_HEAP` に何らかの値を設定すると、コンパイルのヒープも実行時と
同じになります。
