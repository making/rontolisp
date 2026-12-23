# rontolisp:wit-import

`(rontolisp:wit-import "kv.wit" :interface "wasi:keyvalue/store@0.2.0" :package kv)`

プログラムが **WIT インターフェースを呼び出す**ことを宣言します。インターフェースが
宣言するすべての関数が、名前・ラムダリスト・型を `.wit` ファイルから取って通常の
Lisp 関数として束縛されます。[`rontolisp:wit-export`](rontolisp-wit-export.md)
の鏡像であり、それと同様に、新しい呼び出し経路ではなく **既存のフォームへローワリング
される**コンパイル時ディレクティブです。何にローワリングされるかはバックエンドごとに
異なり、それこそが要点です: **1 つの WIT、バックエンドごとに異なる実装、ソース変更は
ゼロ**。**インタプリタ**と **JVM** では各束縛が *プロバイダ* — 自分で
[`rontolisp:wit-provide`](rontolisp-wit-provide.md)
で束縛する、通常の Lisp 呼び出し可能オブジェクト — 経由でディスパッチする
`defun` になり、**Preview 1 WASM** では
[`rontolisp:wasm-import`](rontolisp-wasm-import.md) になります。そして
**`--component`** では、インターフェースがコンポーネントモデルの本物の**インポート**
になり、その関数群はモジュールへ `canon lower` されます — つまりプロバイダは*ホスト*
であり、そのインターフェースをエクスポートする相手となら誰とでも合成できます。詳細は
[WIT インターフェースのインポート](../../guides/wit-contracts.md#importing-a-wit-interface-wit-import)
を参照してください。

このディレクティブはディスク上の `.wit` ファイルを読むため、例は静的に示します。

```console
// wit/store.wit -- an excerpt of the real wasi:keyvalue/store@0.2.0
package wasi:keyvalue@0.2.0;

interface store {
  variant error {
    no-such-store,
    access-denied,
    other(string),
  }

  resource bucket {
    get: func(key: string) -> result<option<list<u8>>, error>;
    set: func(key: string, value: list<u8>) -> result<_, error>;
    delete: func(key: string) -> result<_, error>;
    exists: func(key: string) -> result<bool, error>;
  }

  open: func(identifier: string) -> result<bucket, error>;
}
```

```console
;;; counter.lisp -- the directive comes FIRST: it defines the kv package and the
;;; functions the rest of the file calls.
(rontolisp:wit-import "wit/store.wit" :interface "wasi:keyvalue/store@0.2.0" :package kv)

;;; What those functions CALL is a provider -- ordinary Lisp code, and yours to
;;; write. rontolisp ships none: it knows the mechanism, not the interface.
(defvar *rows* (make-hash-table :test #'equal))

(defun my-store (member &rest args)
  (cond ((string= member "open") 1)              ; the bucket handle: any integer
        ((string= member "bucket-set")
         (setf (gethash (nth 1 args) *rows*) (nth 2 args))
         nil)
        ((string= member "bucket-get") (gethash (nth 1 args) *rows*))
        ((string= member "bucket-exists") (if (gethash (nth 1 args) *rows*) t nil))
        (t (error 'rontolisp:wit-error :payload (list :other member)))))

(rontolisp:wit-provide "wasi:keyvalue/store@0.2.0" #'my-store)

(defvar *bucket* (kv:open "counts"))

(kv:bucket-set *bucket* "visits" "41")
(print (kv:bucket-get *bucket* "visits"))
(print (kv:bucket-exists *bucket* "missing"))
```

```bash
rontolisp counter.lisp                     # the provider bound above
# "41"
# nil
rontolisp counter.lisp -o Counter.class && java Counter
# "41"
# nil
```

手で束縛するものは何もありません。`kv:bucket-get` も、その `(self key)`
というラムダリストも WIT から来ています。それらの関数が*何を呼ぶか*だけは `.wit`
には書けません。それが**プロバイダ**であり、rontolisp
はどのインターフェースについても**プロバイダを一切同梱していません**。同梱しているのは
プロバイダの*仕組み*であって、`wasi:keyvalue` が何であるかを rontolisp
は知りません。したがって WIT インターフェースの実装は、上の `my-store`
のような通常の Lisp コードです。そのハッシュテーブルを本物のストアに差し替えるのは
1 行で済み、プログラムはそれに気づきもしません。
[`examples/wit/keyvalue`](https://github.com/making/rontolisp/tree/develop/examples/wit/keyvalue)
がまさにそれです: 1 つのページビューカウンタに対して、インタプリタでは可搬な
インメモリ Lisp ストアが、JVM では `java.util.LinkedHashMap`
のストアが後ろに立ち、そして `--component` でコンパイルすれば
**wasmtime 自身の `wasi:keyvalue` 実装** — このプログラムのことなど何も知らない
ホスト — が後ろに立ちます。出力は 3 通りとも同一です。

## 引数

- WIT ファイルのパス (文字列)。相対パスは、それを書いたソースファイルのディレクトリ
  を基準に解決されます ([`load`](load.md) と同じ)。パスはディレクトリでもかまいません。
  公開されている形 (`wasm-tools`、`wit-bindgen`、`wkg wit fetch` が扱う配置) の WIT
  パッケージとして読みます。その `*.wit` ファイル群が 1 つのパッケージで、
  `package ...;` を宣言するのはそのうち 1 ファイルで足ります。`deps/` の各エントリ
  (ディレクトリまたは `.wit` ファイル) は、`use` 節が参照できるパッケージです。エラーは
  その項目を書いたファイルと行を示します。ブラウザのプレイグラウンドでは、アップロードした
  ファイルの名前が作るディレクトリ (`wit/gl/gl.wit`) を読みます。
- `:interface` — 束縛するインターフェース (必須)。完全修飾 id
  (`"wasi:keyvalue/store@0.2.0"`)、バージョンなしの id
  (`"wasi:keyvalue/store"`)、またはファイル中で一度しか定義されていなければ素の
  インターフェース名 (`store`) で書けます。文字列または素のシンボルです。
- `:package` — 束縛が入る Lisp パッケージ (`kv:open`、`kv:bucket-get`)。それらを
  エクスポートする `defpackage` が合成されるため、`defpackage` を手で書く必要は
  ありません。省略すると、名前は WIT ラベルをリーダーが読んだ綴りで現在のパッケージに
  入ります — `add-ints` は `ADD-INTS` を束縛し、これは手書きの `(add-ints n 10)` が
  解決する先の名前です。
- `:from` — Preview 1 WASM のインポートモジュール名。既定値はインターフェースの素の
  名前 (`store`) です。他のバックエンドでは無視されます (コンポーネントは
  インターフェースを完全修飾 id でインポートし、これは改名できません)。
- `:field-style` — WIT のラベルを Preview 1 のインポート**フィールド**としてどう綴るか:
  `:camel` (既定 — `create-shader` は `createShader` になります。JavaScript
  の慣習であり、`jco` が生成するものでもあります) または `:kebab` (ラベルをそのまま)。
  他のバックエンドでは無視されます。
- `:octets` — `t` にすると、束縛は `list<u8>` (結果そのもの、または `--component`
  では `option` や `record` などの内側にあるもの) をすべて、ホストが書いたオクテットを
  持つ `(unsigned-byte 8)` ベクタとして返します。指定しなければ `list<u8>` の結果は
  テキスト、つまりオクテットを UTF-8 としてデコードした文字列なので、UTF-8 でない
  オクテット (`ff`、単独の継続バイト) は書かれたとおりには戻りません。Preview 1
  モジュールはメンバを `:string` ではなく `:octets` と宣言する
  ([`rontolisp:wasm-import`](rontolisp-wasm-import.md)) ので、引数もオクテットのまま
  渡ります。インタプリタと JVM はどちらの場合もプロバイダの値をそのまま渡します。
  `--no-gc` にはバイトベクタがないので、`:octets t` のもとでそれを含むメンバは
  コンパイルエラーになります。
- `:canonical` — `t` にすると、`--no-wasi` のモジュールでは、束縛する関数がすべて
  フラットな型の集合に収まる場合でも、インターフェースを canonical ABI でインポート
  します。プログラムがどの関数を呼んでも、インポートの名前と値はコンポーネントと
  同じになります(Java のフロントエンドのバインディングはそこでこれを指定します)。
  この形でインポートされるインターフェースとリソースを共有するインターフェースは、
  指定がなくてもこの形でインポートされます。`stream-error` が `error` を持つ
  `wasi:io/streams` と並んだ `wasi:io/error` がそうです。ほかのバックエンドでは無視されます。
- `:blocking` — `t` にすると、すべての `async func` を、future ではなく呼び出しが
  返るのを待って値を返す関数として、`func` と同じように束縛します。コンポーネントは
  同期的に lower し、Preview 1 のモジュールは `:async t` なしでインポートし、
  インタプリタと JVM はプロバイダを直接呼びます。バイトの stream とリソース
  ハンドルの stream の読み取りも、非同期のプログラムの中でその場で待ちます(指定しない
  場合、そこではまだ決着していない future を返します)。Java のフロントエンドの
  バインディングがこれを指定します。`--no-gc` が `async func` を束縛するのは、
  このオプションを付けたときだけです。
- `:aliases` — `(("name" "type") ...)`: ディレクティブがインターフェースに加える
  型エイリアスです。それぞれ、WIT がそこで `type name = type;` を宣言したものとして
  扱われます。stream と future は、その型のエイリアスの組み込みで読みます
  ([stream と future](#streams-and-futures))。ホストが公開するままの WIT は
  `stream<row>` を使う場所に直接書きますが、ディレクティブのエイリアスなら
  そのファイルを編集せずに名前を付けられます。

## 何が束縛されるか

| WIT | Lisp function | Call |
| --- | --- | --- |
| `open: func(identifier: string) -> ...` | `kv:open` | `(kv:open "counts")` |
| `resource bucket` method `get: func(key: string) -> ...` | `kv:bucket-get` | `(kv:bucket-get b "visits")` |
| `resource bucket` `constructor(...)` | `kv:bucket-new` | `(kv:bucket-new ...)` |
| `resource bucket` `static func from-name` | `kv:bucket-from-name` | `(kv:bucket-from-name "x")` |
| `resource bucket` — その**解放** (WIT はそのための関数を宣言しません) | `kv:bucket-drop` | `(kv:bucket-drop b)` |
| どの経路で抜けても行う解放 (マクロ) | `kv:with-bucket` | `(kv:with-bucket (b (kv:open "")) ...)` |
| 2 つに分けて始めて待つ `async func` の `send` (`--component`) | `client:send-start`、`client:send-wait` | `(client:send-wait (client:send-start req))` |

リソースのメンバーにはリソース名が前置されるため、2 つのリソースが同じメソッド名を
宣言してもフラットな Lisp-2 の関数名前空間で衝突しません。また**メソッドはハンドルを
第 1 引数として取ります** (`self`。WIT では暗黙のもの)。残りの引数は WIT
の名前のままで、リソース自体は不透明な整数ハンドルです。各束縛は**通常の関数**なので、
`#'kv:bucket-get`、`funcall`、`mapcar`、`eval` が追加の配線なしにそのまま使えます。

最後の行だけは毛色が違います。`.wit` はリソースを解放する関数を宣言しません。
コンポーネントモデルでは、リソースの解放はインターフェースのメンバーではなく
canonical な組み込み機能だからです。つまり束縛すべきものが存在しません — それでも
rontolisp はそれに名前を与えます。コンストラクタが束縛する `<resource>-new`
と対になる **`<resource>-drop`** です。どちらも、WIT が関数として名付けないものに
rontolisp が与えた綴りです。
[リソースを解放する](#releasing-a-resource-resource-drop)を参照してください。

## どうローワリングされるか

| Backend | The directive becomes |
| --- | --- |
| interpreter | one `defun` per WIT function, dispatching through the interface's provider |
| JVM (`-o Prog.class`) | the same `defun`s, compiled |
| Preview 1 WASM (`-o prog.wasm`) | one [`rontolisp:wasm-import`](rontolisp-wasm-import.md) per WIT function |
| `--component` | a component-model **instance import** of the interface, each function `canon lower`ed into the core module |
| `--no-gc` | WIT の関数 1 つにつき同じ `rontolisp:wasm-import`。各整数は自分の幅を保ちます(ハウス整数が `i64` のため)。`async func` は `:blocking t` のときだけ束縛されます |
| `--no-wasi` (`-o prog.wasm --no-wasi`) | 束縛する関数がすべてフラットな型の集合に収まる間は Preview 1 と同じ。そうでなければ `--component` がコアモジュールに与えるコアインポートで、プログラムが呼ぶ関数だけ。[`--emit-js-glue` のグルー](../../guides/wasm-host-boundary.md#wit-interfaces-beyond-the-flat-set)がそれに答えます |

Preview 1 では、生成されるモジュールは手書きの等価物と**バイト単位で同一**であり、
[ツリーシェイキング](../../compiling/wasm.md#optimize-tree-shaking)
はプログラムが呼び出さないインポートを従来どおり削ぎ落とします。

```console
;;; What (rontolisp:wit-import "wit/host.wit" :interface "example:host/math@0.1.0")
;;; lowers to on Preview 1 WASM, for `add-ints: func(a: s32, b: s32) -> s32`:
(rontolisp:wasm-import 'add-ints :from "math" :as "addInts"
                       :params '(:int :int) :returns :int)
```

`--component` では、インターフェースはコンポーネントのインスタンスインポートになり、
束縛された各関数は `canon lower` されたコアインポートになります。コンポーネントが
**インポートするのはプログラムが実際に呼ぶ関数だけ**です (コンポーネント経路には
コアのツリーシェイカーがないため、使われないインターフェースメンバーはインポート自体
から落とされます。`--no-prune` ですべて残せます)。束縛した関数のどれもコンパイル後の
プログラムから呼ばれないインターフェース (到達しない定義だけが呼ぶもの) は、インポート
そのものがなくなります。
[`--emit-wit`](../../guides/wit-contracts.md#emitting-the-wit-world---emit-wit) はその刈り込まれたインターフェースを
コンポーネントの world に書き出し、`wasm-tools component wit`
の出力とバイト単位で一致します。インポートのないコンポーネントは従来どおりです。

```bash
rontolisp counter.lisp -o counter.wasm --component
wasmtime run -S keyvalue=y counter.wasm    # the HOST is the provider
```

これは **serve される**コンポーネント
([`rontolisp:http-handler`](rontolisp-http-handler.md) + `--component`)
でも同じです。そのインポートはもはや固定の `wasi:http`
表面だけではないので、ハンドラの状態をプロセスローカルなハッシュテーブルではなく本物の
ストアに置けます — `wasi:http` ホストはリクエストごとにコンポーネントを新しく
インスタンス化するので、serve されるコンポーネントが状態を保つ道はこれしかありません。

```bash
rontolisp page-hits-server.lisp -o server.wasm --component
wasmtime serve -S keyvalue=y server.wasm
```

その状態が実際に*残る*かどうかはコンポーネントではなくホストの都合です:
wasmtime 組み込みのキーバリュープロバイダはインスタンスごとに作り直されるインメモリ
ストアなので (`wasmtime serve` の下ではリクエストごと)、カウントは残りません。一方、
プロセス外のプロバイダをリンクするホスト (たとえば wasmCloud) なら残ります。
コンポーネント自体はどちらでも同じものです。

## リソースを解放する (`<resource>-drop`)

受け取ったハンドルは返さなければなりません。そして **WIT
はそのための関数を宣言しません**。リソースの解放はインターフェースのメンバーではなく、
コンポーネントモデルの canonical な組み込み機能だからです。つまり `.wit`
の中には束縛器が見つけられるものが何もありません。rontolisp はこれを
**`<resource>-drop`** として束縛します。引数はハンドル 1 つだけです。

```console
;;; The handle kv:open handed over -- give it back when the work is done.
(let ((bucket (kv:open "")))
  (kv:bucket-set bucket "visits" "41")
  (print (kv:bucket-get bucket "visits"))
  (kv:bucket-drop bucket))
```

drop より前の呼び出しがコンディションを通知すると drop は実行されません。
`with-open-file` と同じ形のマクロ **`with-<resource>`** は、どの経路で抜けてもハンドルを
drop します:

```console
(kv:with-bucket (bucket (kv:open ""))
  (kv:bucket-set bucket "visits" "41")
  (print (kv:bucket-get bucket "visits")))
```

どちらも束縛されるのは、**プログラムがその名前を書いたときだけ**です (`with-bucket`
を書けば drop も束縛されます)。だからこそ、drop
が存在しなかった頃にコンパイルされたプログラムはバイト単位で同一のまま出てきます —
その中には `-drop` という名前がどこにも現れないからです。WIT の*関数*のほうは、
プログラムが呼ぶかどうかに関わらず束縛されます (Preview 1
はインターフェース全体を束縛します)。`--no-prune` と `--dynamic`
はすべてのリソースの drop を束縛します — バイト単位で同一に保つべき出力を持たない
インタプリタも同様です。

| Backend | `(kv:bucket-drop b)` becomes |
| --- | --- |
| interpreter, JVM | a call into the interface's provider, with the member name `"bucket-drop"` and the handle as its only argument |
| Preview 1 WASM (`-o prog.wasm`) | a **no-op**. A handle there is an opaque integer the host handed over and the guest holds nothing; importing a release function the WIT never declared would be inventing one |
| `--component` | `canon resource.drop` — the handle goes back to the host's own table |
| `--no-gc` | a **no-op**, for the same reason as Preview 1 above |
| `--no-gc --component` | `canon resource.drop`, as `--component` |

ここから 2 つのことが導かれます。どちらも「行儀の良さ」以上の話です。

- **インターフェースは drop を作法ではなく「義務」にできます。** `wasi:http` は、
  `outgoing-body` の子である `output-stream` を body を finish する前に drop
  しなければならないと定めており、そうしないと呼び出しは**トラップ**します。drop
  できないプログラムは、そもそもリクエストボディを送れません。
- **ハンドルの drop が解放するのは*参照*であって、その先にあるものではありません。**
  ストアは — ファイルも、ソケットも — そのままそこに残ります。次の `kv:open`
  はすべてのキーをそのまま見ます。drop が何を*意味するか*を決めるのは常にプロバイダで
  あって、言語ではありません (下記)。

## プロバイダ

インタプリタと JVM にはホストが存在しないため、呼び出しは**プロバイダ**へ向かいます。
プロバイダとは、束縛された関数の Lisp メンバー名 (**文字列** — `"open"`、
`"bucket-get"`、そしてリソースの解放なら `"bucket-drop"`)
に続けてその関数の引数を受け取る、通常の Lisp
呼び出し可能オブジェクトです。[`rontolisp:wit-provide`](rontolisp-wit-provide.md)
がそれを束縛します。

```console
(rontolisp:wit-provide "wasi:keyvalue/store@0.2.0" #'my-store)
```

- **rontolisp はどのインターフェースについてもプロバイダを同梱していません。**
  インターフェースの関数を束縛するのは言語の仕事ですが、それらを実装するのは
  あなたの仕事です。新しいホストインターフェースに必要なのはコアのコードではなく、
  `.wit` ファイル 1 つと `rontolisp:wit-provide` 1 行だけです。
- 束縛された関数を、そのインターフェースの**プロバイダが束縛されていない状態**で呼ぶと
  [`rontolisp:wit-error`](rontolisp-wit-provide.md#the-wit-error-condition)
  がシグナルされます:
  `No provider is bound for the WIT interface wasi:keyvalue/store@0.2.0 -- bind one with rontolisp:wit-provide`。
- `rontolisp:wit-provide` はそのインターフェースのプロバイダを**置き換えます**。
  そのため、偽のストアを本物に差し替えるのは — 好きなら別ファイルに置いた — 1
  行で済み、呼び出し箇所は 1 つも変わりません。
- **WASM** バックエンドではホストがインポートを供給するため、トップレベルの
  `rontolisp:wit-provide` はエラーにはならず**捨てられます** (無効化されます) —
  1 つのソースがどこでも動きます。

## エラー (`result<T, E>`)

WIT の `result<T, E>` は値ではありません。**ok アームが関数の戻り値**であり、
**error アームは `rontolisp:wit-error` をシグナルして**、マップされた `E`
をペイロードとして運びます (確定済みのマッピングで、すべてのバックエンドで同じです)。
シグナルするのはプロバイダであり、呼び出し側は `handler-case` で捕捉し、
[`rontolisp:wit-error-payload`](rontolisp-wit-provide.md#the-wit-error-condition)
でペイロードを読みます。

これは「戻り値」方向の話であり、`result` にはこれまでこの方向しかありませんでした。
**引数として渡す** `result` は何もシグナルできません (引数はどちらのアームなのかを
*値として言う*しかありません)。そのためアームを保ったまま渡します: エンベロープの
cons `(:ok . V)` / `(:error . E)` — これは戻り値の `result` が ok
アームをほどかれる前に持っている形とまったく同じです。この非対称は一方向で、意図的です:
**出るときはほどく、入るときは包んだまま**。だからこそ、ある呼び出しが返した値を
そのまま次の呼び出しに渡せます。

## サポートする WIT 型

境界は 3 段構えです。**インタプリタと JVM**
では呼び出しは通常の Lisp 呼び出しなので、あらゆる表現が渡ります — この表は
マーシャラーの仕様ではなく、プロバイダを書くときの契約です。**Preview 1 WASM**
の境界では `rontolisp:wasm-import` が運べるフラットな型集合だけが渡ります。コア
インポートは素のホスト関数であり、より豊かな形をホストに伝えるためのコンポーネント型
が存在しないからです。**`--component`** では canonical ABI
が豊かな型をマーシャリングするので、`record`、`variant`、`enum`、`flags`、`option`、
`tuple`、`list<T>`、`result` は**両方向で** — 戻り値としてだけでなく引数としても — 渡ります。
サポートされない型は WIT
ファイル名と行番号を示すコンパイルエラーになります。

| WIT type | Lisp value | Preview 1 | `--component` |
| --- | --- | --- | --- |
| `s8` `s16` `s32` `u8` `u16` `u32` | an integer | `:int` | yes |
| `s64` `u64` | an integer | no | yes |
| `f32` `f64` | a float | `:float` | yes |
| `bool` | `t` / `nil` | `:bool` | yes |
| `string` | a string | `:string` | yes |
| `char` | a character | no | yes |
| `list<u8>` | a string, the octets as UTF-8 text; under `:octets t` an `(unsigned-byte 8)` vector. An argument may also be an `(unsigned-byte 8)` vector, crossing a component (and Preview 1 under `:octets t`) as its octets | `:string`; `:octets` under `:octets t` | yes |
| `list<T>` | a proper list; an argument may also be a vector (not a string), crossing as the list it holds. Anything else signals `type-error` | no | yes |
| `tuple<...>` | a proper list, positional | no | yes |
| `option<T>` | the value, or `nil` | no | yes |
| `result<T, E>` | returned: the ok value, the error arm signals `rontolisp:wit-error`; passed: the `(:ok . V)` / `(:error . E)` envelope | no | yes |
| `record` | a keyword plist | no | yes |
| `enum` | a keyword | no | yes |
| `variant` | a keyword, or `(keyword . payload)` | no | yes |
| `flags` | 立っているラベルのキーワードのリスト。どのラベルでもないキーワードを渡すとトラップする | no | yes |
| `resource`, `borrow<R>`, `own<R>` | an opaque integer handle | `:int` | yes |
| `stream<T>`, `future<T>` | an opaque integer handle, read through an alias's built-ins | no | yes |
| `error-context` | an opaque handle: the provider's value on the interpreter and the JVM | `:int` | no |

`stream` と `future` にはコンポーネントモデルの async canonical ABI が必要なので、
渡れるのは `--component` だけです。ほかのバックエンドは拒否します。`error-context`
は逆です。コンポーネントモデルはこの型を、ホストがフラグで有効にする機能
(`wasmtime run -W component-model-error-context=y`) の後ろに置いており、既定のホストは
この型を名前に含むコンポーネントを拒否します。そのため `--component` は、これを受け取るか
返す関数を、プログラムが呼ぶ箇所で拒否します。インターフェースのほかの関数は通常どおり
束縛します。

## stream と future

stream 型や future 型の `type` エイリアス (WIT 自身のもの、または
[`:aliases`](#arguments) が加えたもの) は、その型の canonical な組み込みを、
プログラムが名前を書いたときにエイリアスの名前で束縛します:

| 組み込み | 呼び出し | 返すもの |
| --- | --- | --- |
| `stream<u8>` の `<alias>-read` | `(body-read h)` | 書き手が送ったものの `(unsigned-byte 8)` ベクタ。終わりでは `nil` |
| リソースハンドルの stream の `<alias>-read` | `(accepted-read h)` | ハンドル 1 つ。終わりでは `nil` |
| それ以外の型の stream の `<alias>-read` | `(rows-read h 100)` | 多くともその数の値のリスト。各値は関数の結果と同じように持ち上げられます。終わりでは `nil` |
| `future<T>` の `<alias>-read` | `(done-read h)` | 値。`future<result<...>>` なら `(:ok . V)` / `(:error . E)` のエンベロープ。書き手が書かずに去ったときは `nil` |
| `<alias>-drop-readable` | `(rows-drop-readable h)` | `nil`。読み取り側の端をホストに返します |
| `<alias>-cancel-read` (stream のもの) | `(body-cancel-read h)` | まだ進行中の読み取りを取り下げます |
| `<alias>-new` | `(body-new)` | `(readable . writable)`。新しい stream または future の 2 つの端で、片方を引数としてホストに渡します |
| `stream<u8>` の `<alias>-write` | `(body-write w "hello")` | 読み手が受け取ったオクテットの数。すべて受け取るまで待ちます。少なくなるのは読み手が去ったときだけで、その後の書き込みは 0 を返します。値は文字列か `(unsigned-byte 8)` ベクタ |
| `stream<u8>` の `<alias>-write-behind` | `(body-write-behind w "hello" nil)` | すぐに future。それまでに書いたものを読み手がすべて受け取るか、読み手が去ると、`nil` に解決します。値は文字列、`(unsigned-byte 8)` ベクタ、`nil` (書き足さず、future だけを得ます)、またはコンスです。コンスを渡すと future はそのコンスに解決します |
| `stream<u8>` の `<alias>-write-place` | `(body-write-place)` | await できない関数が呼ぶ `-write-behind` の最後の引数 |
| `future<T>` の `<alias>-write` | `(done-write w :ok)` | 読み手が値を受け取ると `t`、読み手が去っていたら `nil`。読み手を待ちます |
| `<alias>-resolve` (future のもの) | `(done-resolve w :ok)` | すぐに `nil`。値は読み手が受け取るときまで置かれ、書き込み側の端は以後バインディングのものです |
| `<alias>-drop-writable` | `(body-drop-writable w)` | `nil`。stream が終わります。future の書き込み側の端を捨てられるのは、書いた後だけです |

値の stream の読み取りは、書き手が 1 つ送るか去るまでその場で待ちます(サーブされる
コンポーネントでも同じです)。値を持ち上げたあと、ホストがその読み取りのために lower
したものはすべて pop されます。したがって読み手が線形メモリに持つのは、stream が
どれだけ保持していても、1 回の読み取りの値だけです。このような stream はゲストにとって
読み取り専用です (`-new` も `-write` も束縛されません)。終わった stream は、ホストに
問い合わせずに再び `nil` を返します。

stream の `-write` はその場で待ち、待つあいだコンポーネントはほかに何もしません。サーブ
されるコンポーネントなら、別のリクエストに応答しません。`-write-behind` は、読み手がまだ
受け取っていないものをキューに入れます。キューの続きは、ほかのタスクが動いているあいだにも
書かれます。future を await する書き手が読み手より先に進むのは、多くとも値 1 つ分です:

```console
(rontolisp:async-defun send (w values)
  (dolist (value values)
    (rontolisp:await (types:body-write-behind w value nil)))
  (types:body-drop-writable w))
```

キューの続きを書くのは呼び出したタスクで、このタスクは future が解決するまで終われません。
解決するまでは、書き込み側の端を捨てたり、渡したベクタを変更したりしないでください。await できない
関数は、代わりに別のタスクを指定します。最後に future を await するタスクで
`(types:body-write-place)` を呼び、その結果を最後の引数に渡します。この場合は値をコピーするので、
バッファを使い回せます。読み手より 16 MiB を超えて先に進んでいると、その呼び出しはその場で待ちます。
`-write-behind` を使えるのは何かを await するプログラムだけで、それ以外のプログラムでは
コンパイル時に拒否します。

future の `-write` は読み手が値を受け取ってから戻るので、すでに読んでいる読み手に向いて
います。ホストが、プログラムが後で行う呼び出しの中でしか読まない場合があります
(`wasi:http` の `request.new` が受け取る trailers の future は、`client.send` が読みます)。
その場合は `-resolve` を使います。`-resolve` は待たずに値を書くので、続く呼び出しで読み取り側の
端を渡せ、ホストは必要になったときに値を読みます。プログラムはそれを待たず、書き込み側の端も
捨てません。同じエイリアスの後の `-resolve` が、読み手が受け取ったか捨てた以前の future の端を
捨て、その値が占めていた線形メモリに新しい値を lower します。したがって future を次々に
resolve するプログラムが持ち続けるのは、まだ読まれていない分のメモリだけです。

```console
(let* ((trailers (http:trailers-future-new))
       (made (http:request-new (http:fields-new) nil (car trailers) nil)))
  (http:trailers-future-resolve (cdr trailers) '(:ok))   ; client:send の中で読まれる
  (client:send (car made)))
```

```console
;;; spin:postgres の query-async は、列と stream<row>、それを終わらせる
;;; future<result<_, error>> を返します。WIT は Spin のものを編集せずに使います。
(rontolisp:wit-import "postgres.wit" :interface "spin:postgres/postgres@4.2.0" :package pg
                      :blocking t
                      :aliases (("rows" "stream<row>") ("done" "future<result<_, error>>")))

(destructuring-bind (columns rows done)
    (pg:connection-query-async conn "select id, title from note" nil)
  (loop for chunk = (pg:rows-read rows 100)
        while chunk
        do (dolist (row chunk) (print row)))
  (pg:done-read done)                      ; (:ok) または (:error . error)
  (pg:rows-drop-readable rows)
  (pg:done-drop-readable done))
```

### 2 つに分けた呼び出し

`--component` では、プログラムがどちらかの名前を書くと、`async func` にさらに 2 つの関数が
束縛されます。`<function>-start` は呼び出しを始めてすぐにトークンを返し、`<function>-wait` は
トークンが表す呼び出しをその場で待って、`<function>` が返すものを返します (`result` の
エラー側はシグナルします)。エイリアスの組み込みと同じく非同期 canonical ABI のもので、future を
作りません。そのため await しないプログラム (`:blocking t`) でも、呼び出しが読む stream を、
呼び出しが続いている間に書けます。`wasi:http` の `client.send` はリクエストのボディを読みます:

```console
(let* ((contents (http:body-stream-new))
       (trailers (http:trailers-future-new))
       (made (http:request-new (http:fields-new) (car contents) (car trailers) nil)))
  (http:trailers-future-resolve (cdr trailers) '(:ok))
  (http:request-set-method (car made) :post)
  (let ((call (client:send-start (car made))))
    (http:body-stream-write (cdr contents) "a body")    ; 呼び出しの中で読まれる
    (http:body-stream-drop-writable (cdr contents))      ; ボディが終わる
    (client:send-wait call)))                            ; レスポンス
```

1 つのトークンを待つのは 1 度だけです。開始が線形メモリに置いたものは答えとともに待機で
解放されます。ただし、その間に保持されるものがその上に置かれておらず、文字列かリストを返す
ほかの呼び出しがすべて、読まれ終わっているか開始の時点で答えていたときに限ります。待たなかった
呼び出しを残したままプログラムが終わっても構いません。束縛するのはコンポーネントだけです。ほかのターゲット向けに
名前を書いたプログラムをコンパイルすると拒否され、インタプリタではどちらも束縛されないままです。
どちらかの名前の WIT 関数があれば、その名前は WIT 関数のものです。関数そのものを束縛する `:blocking t` のディレクティブは、この 2 つを拒否します (関数を
2 度 lower することになるため)。

### 豊かな値を引数として渡す

引数は、**同じ型が戻り値として取るのとまったく同じ形**を取ります。ある呼び出しが返した値を、
そのまま次の呼び出しに渡せます:

```console
;;; variant: case のキーワード。ペイロードを持つ case は (keyword . payload)
(http:outgoing-request-set-method req :post)
(http:outgoing-request-set-method req '(:other . "PATCH"))
(http:outgoing-request-method req)                 ; => (:other . "PATCH")

;;; enum: キーワード
(sock:tcp-socket-create :ipv4)

;;; record はキーワード plist、tuple は位置指定のリスト。ここでは variant の case
;;; ペイロードの中に両方が入っている
(sock:tcp-socket-bind s '(:ipv4 :port 0 :address (127 0 0 1)))

;;; result の「引数」は (:ok . V) / (:error . E) というエンベロープ — result が
;;; 「戻り値」のとき ok アームがほどかれる前と同じ形です。ペイロードのないアームは
;;; 裸のキーワードでも書けます。
(cli:exit '(:error))
(cli:exit :ok)
```

variant のどの case でもないキーワードを渡すのは**型エラー**です。WASM
バックエンドではトラップし (`(+ 1 "a")` など他のあらゆる型エラーとまったく同じ挙動)、
インタプリタと JVM ではそのままプロバイダに届き、扱いはプロバイダが決めます。

## 制限事項

- `--no-gc` は同じ Preview 1 のローワリングでこのディレクティブを受け付け、整数は
  すべての幅を運びます(ハウス整数が `i64` なので `s64`/`u64` も渡り、`u32` は
  `s32` に潰れず自分の幅を保ちます)。`async func` は `:blocking t` を付けたとき
  だけ、[待つ呼び出し](../../guides/wasm-nogc.md#calls-that-wait-async-func)として
  束縛されます。ほかのバックエンドでその束縛が返す future を表す値が、
  この値モデルにはないためです。`--no-gc --component` ではインタフェースの
  リソースも束縛され、ハンドルは正準 ABI が渡す `u32` です。`bool`、整数、`f64`、
  `string` とインタフェース自身のリソースのハンドル以外を受け渡す関数は、WIT の行で
  拒否されます。
- デフォルト (wasm-GC) の Preview 1 境界を渡れるのは上表のフラットな集合だけです。
  `record`、`option`、`result`、`s64` は WIT ファイル名と行番号を示すコンパイル
  エラーになります —
  `wit/store.wit:12: 'bucket-get': the WIT type of the result does not cross the Preview 1 WASM import boundary, which carries the flat set (...)` —
  `--component`、インタプリタ、JVM のいずれもが束縛できるとしてもです。上の
  `wasi:keyvalue` の例はしたがって Preview 1 のプログラムではなく、コンポーネント
  (あるいはインタプリタ／JVM) のプログラムです: その `result`
  アームが Preview 1 の境界から遠ざけています。
- `--component` では、コンポーネントが**自身の入出力のためにすでにインポートしている**
  インターフェースは、そのインポートから束縛されます。ファイルが通る `wasi:filesystem/types`
  と `wasi:filesystem/preopens`、そして標準ストリーム、環境変数、時計、乱数が通る `wasi:cli`、
  `wasi:clocks`、`wasi:random` のインターフェースがこれにあたります。コンポーネントは同じ
  インターフェースを 2 回インポートできないため、1 つのインスタンスがプログラムの呼び出しにも
  ランタイム自身の `open` にも答え、プログラムが開いた `descriptor` はランタイムのものと同じ
  リソース型のハンドルです。このインポートは、これらのインターフェースのすべての関数を
  WASI 0.3.0 の宣言のとおりに宣言します。WIT が異なる宣言をした関数 (ケースの欠けた
  `error-code` など) を束縛すると、両者の食い違う箇所を示すコンパイルエラーになります。
  WASI 0.3.0 にない関数も、WASI 0.3.0 にある関数を示すコンパイルエラーになります。
  サーブするコンポーネント
  ([`rontolisp:http-handler`](rontolisp-http-handler.md)) はファイルシステムをインポート
  しないので、そこでは WIT が宣言するとおりにインターフェースをインポートします。
- 1 つのインターフェースのディレクティブが 2 つあるとき (プログラムの 2 つでも、プログラムと
  組み込みライブラリのものでも。`rontolisp:fetch` は `wasi:http/types` と `wasi:http/client`
  を、`rontolisp:tcp-*` 組み込みは `wasi:sockets/types` を束縛します)、コンポーネントの
  インポートは 1 つで、各関数は 1 回だけ宣言されます。
- ディレクティブは**トップレベルで、インターフェースを呼ぶコードより前**に置かなければ
  なりません ([`wit-export`](rontolisp-wit-export.md) は逆に最後に置きます)。
  パッケージと束縛を定義するのがこのディレクティブだからです。呼び出し箇所より後に
  置くと、どのバックエンドでも `No such package: kv` エラーになります。
- `:package` を使ってください。指定しないと束縛は現在のパッケージに入り、`cl`
  の名前 (`open`、`close`、`delete` など) と衝突する WIT
  ラベルはバックエンドごとに解決が食い違います — インタプリタは束縛を、JVM
  バックエンドは `cl` の関数を選びます。
- 束縛できるのは**インターフェース**だけです。world の `import`
  項目は読まれません (コンポーネントの WASI インポートは world からではなく
  ビルドから来ます)。
- リソースハンドルは不透明で — その整数から何かを読み取ってよいのは、それを手渡した
  当人だけです — rontolisp が勝手に解放することはありません。解放できるのは
  [`<resource>-drop`](#releasing-a-resource-resource-drop) (あるいはそれを包む
  `with-<resource>`) だけです。WIT
  リソースに `cl:close` は使えません。そのハンドルはプロバイダ (あるいはホスト)
  の私的な番号付けであって、rontolisp のストリームテーブルの枠ではないからです。
- WASM バックエンドでは、他の関数と同様に 10 引数のアリティ制限が束縛にも適用されます。
  メソッドの先頭の `self` も数えます。
- コンパイルされた Preview 1 モジュールをインスタンス化するには、ツリーシェイキング後に
  残るすべてのインポートをホストが供給する必要があります。`wasmtime run` には
  `--preload <module>=<file>.wasm` が必要で、JavaScript
  ホストはインポートオブジェクトを渡します。
