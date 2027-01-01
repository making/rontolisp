# データ型

| Type | Example | Description |
|------|---------|-------------|
| Integer | `42`, `-5`, `1,000`, `#xff`, `#o777`, `#b1010` | 64ビット符号付き整数。オーバーフロー時には自動的に多倍長整数へ昇格し、どのバックエンドでも任意の大きさで正確です。`#x`/`#o`/`#b` は16進/8進/2進リテラルとして読み込まれます |
| Ratio | `1/3`, `-2/5` | 正確な有理数(Common Lispのratio)。常に正規化され、3つのバックエンドすべてでサポートされます |
| Double | `3.14`, `-0.5`, `3,000.50`, `1d0`, `6.02e23` | 64ビット浮動小数点数 |
| String | `"hello"` | 文字列リテラル。`\"` と `\\` は Common Lisp と同じエスケープです。`\n`、`\t`、`\r` は改行、タブ、復帰として読み、それ以外の文字の前のバックスラッシュは残します（`"\q"` は 2 文字）。Common Lisp はその文字だけを読みます |
| Character | `#\a`, `#\Space`, `#\Newline` | 文字リテラル(`#\` の後ろに字形、標準名: `Space`, `Newline`, `Tab`, `Return`, `Page`, `Backspace`, `Nul`, `Rubout`、空白を下線にした Unicode 名 (`#\No-break_space`)、または `U` と16進数字。間に `+` を置いたもの (`#\U+D800`、[`char-name`](functions/char-name.md) が返す名前) も置かないもの (`#\u200B`) も読みます)。どのバックエンドでも文字は Unicode のコードポイントです |
| Symbol | `x`, `foo` | 識別子 |
| Keyword | `:foo`, `:bar` | `:` で始まる自己評価シンボル |
| Nil | `nil` | 偽 / 空リスト |
| T | `t` | 真 |
| Pi | `pi` | 定数 π。double値 `3.141592653589793` を保持するグローバル変数として束縛されます。クォートされた `pi` はシンボルのままです |
| Fixnum 範囲 | `most-positive-fixnum`、`most-negative-fixnum` | `pi` と同様にグローバル変数として束縛されます。値はバックエンド依存です (WASM の fixnum はアンボックスの 31 ビット参照。インタープリターと JVM バックエンドは `fixnum` の範囲である `4611686018427387903` と `-4611686018427387904` を返します。`fixnum` はどのバックエンドでも SBCL と同じ `(signed-byte 63)` で、整数自体はこれらのバックエンドで 64 ビット long に保持されます) |
| その他の限界値 | `char-code-limit`、`array-total-size-limit`、`array-dimension-limit`、`array-rank-limit`、`call-arguments-limit`、`lambda-parameters-limit`、`multiple-values-limit` | Fixnum 範囲と同様にグローバル変数として束縛されます。`char-code-limit` はすべてのバックエンドで `1114112` (Unicode コードポイント全域)、配列の限界値はバックエンド依存です |
| 浮動小数点の範囲 | `most-positive-double-float`、`least-positive-normalized-single-float`、`double-float-epsilon` | 標準の浮動小数点範囲定数。`pi` と同様に double を保持するグローバル変数として束縛されます。`short-float` は `single-float`、`long-float` は `double-float` と同一で、本処理系の浮動小数点はすべて double のため、single-float の境界値はその binary32 値をそのまま double にした値になります (後述の「浮動小数点の型」を参照) |
| Cons | `(1 2 3)`, `(a . 1)` | consセルで構築された連結リスト。`(a . b)` は単一セルを表すドット対記法 |
| Function | `#'car`, `(lambda (x) x)` | `#'`/`function`/`lambda` で得られる関数オブジェクト |
| Array | `#(1 2 3)`, `#4(1 2)`, `#2A((1 2) (3 4))`, `#0A5` | 任意の階数の固定サイズ配列(階数1はベクタ、階数0はスカラーの箱)。`#(...)`、`#n(...)`(長さ `n` のベクタ。足りない分は最後の要素の繰り返し)、`#nA(...)`、`#0A<datum>` は自己評価される配列リテラルです |
| Hash table | `(make-hash-table)` | 可変のキー/値テーブル。キーは `eql` で比較し、`:test` で `eq`・`equal`・`equalp` を選べます |
| 構造体 | `#S(POINT :X 1 :Y 2)` | [`defstruct`](special-forms/defstruct.md) 型のインスタンス。`#S(...)` はインスタンスの印字形式であると同時に、インスタンスとして読み取られる自己評価リテラルでもあります。`defstruct` はそれより前のトップレベルフォームに現れている必要があります |

数値リテラルでは、整数部の桁の間に区切り文字として `,` を使用できます。たとえば
`1,000` は `1000` として読み込まれ、`(+ 1,000 100)` は `1100`
に評価されます。ソースでも、どのバックエンドの `read-from-string` でも同じです。カンマが区切り文字になるのは、省略可能な符号と数字だけの後ろで2つの数字に挟まれていて、`*read-base*`
が 10 のときだけです。それ以外の場所と、ストリームからの `read` ではトークンを終わらせます(`1/3,000` は `1/3`)。これは Common
Lisp と同じで、Common Lisp では `1,000` は `1` とバッククォートの外のカンマになります。

浮動小数点リテラルにはCommon Lispの指数マーカーを付けられます。仮数部の後ろに
`e`, `s`, `f`, `d`, `l` のいずれか(大文字小文字を区別しません)、省略可能な符号、そして指数を続けます。例:
`1d0`, `1e0`, `1.5d3`(`1500.0`)、`-2e-3`, `6.02e23`。これは3つのバックエンドすべてで機能します(リーダレベルの機能です)。**Common
Lispとは異なり、rontolispは浮動小数点の形式を1種類しか持たないため、すべてのマーカーは
64ビットdoubleとして読み込まれます** -- `1d0`、`1e0`、`1l0` は同じ値で、`*read-default-float-format*`
は読み取りを変えません。`f` または `s` マーカーは binary32 に最も近い double として読み込まれます。`0.1f0` は
`0.10000000149011612` で、これは Common Lisp の single-float の `0.1` が保持する値です(後述の「浮動小数点の型」を参照)。指数の数字が後続しないマーカーは浮動小数点ではありません。`1d`
と `1d0x` は(`1+` と同様に)数値ではなくシンボルとして読み込まれます。

### 浮動小数点の型

浮動小数点はすべて64ビットdoubleなので、`float`、`double-float`、`long-float` は同じ型、すなわちすべての浮動小数点を表します。`single-float`
と `short-float` は binary32 が正確に保持できる浮動小数点を表します。これは部分集合なので、`(subtypep 'single-float 'double-float)`
は `T`、その逆は `NIL` です。`single-float` に32ビットの符号化を選ぶライブラリは、それらの値を欠損なく書き出し、それ以外は double
の分岐に進みます。

```lisp
(list (typep 1.5 'single-float) (typep 0.1 'single-float) (typep 0.1 'double-float))
; => (T NIL T)
```

`(coerce x 'single-float)` は `x` に最も近い binary32 を返し(`x` を変換した double を経由します)、`single-float`
のメソッドは `double-float` のメソッドより特定的です。算術は double のままです。`(* 0.1f0 3)` は binary32
が保持するとは限らない double で、`float-digits` はすべての浮動小数点で `53` を返します。`type-of` は `FLOAT`
を返します。Common Lisp の規格は浮動小数点型が1種類の場合と互いに異なる型の場合のどちらも許しますが、一方が他方の部分集合である型はそのどちらでもありません。この形にしているのは、32ビットの符号化で切り詰められる値をこの型から締め出すためです。

小数点の両側に数字は必要ありません。`.4` は `0.4` です(したがって `(a .5)` は 2 要素のリスト
`(A 0.5)` です。ドット対は `(a . 5)` のようにドットを単独で書きます)。`1.e5` も浮動小数点です。指数を伴わない末尾のドットは 10
進整数のマーカーです。`1.` は整数 `1` です。

**どのバックエンドでも**、整数演算が暗黙のうちにラップすることはありません。演算(`+`,
`-`, `*`, `/`, `1+`, `1-`, `abs`, ...)が固定幅表現をオーバーフローする場合、結果は自動的に任意精度の多倍長整数へ昇格し、任意の大きさの整数リテラルが正確に読み込まれます。より狭い表現に再び収まる多倍長整数の結果は再度降格されるため、値は単一の正規表現を保ちます。たとえば
`(defun fact (n) (if (= n 0) 1 (* n (fact (- n 1)))))` の場合、`(fact 32)` はどのバックエンドでも正確な値
`263130836933693530167218012160000000` を返します。(WASMコンパイラは2段階で昇格します --
アンボックスの31ビットfixnumがまず符号付き64ビット値にボックス化され、次にリム表現の多倍長整数になります --
がプログラムからは見えません。)

**3つのバックエンドすべて**がCommon Lispのratio(正確な有理数)をサポートします。`1/3`
はratioリテラルとして読み込まれ、割り切れない整数除算は切り捨てる代わりにratioを返します:

```console
CL-USER> 1/3
1/3
CL-USER> (/ 1 2)
1/2
CL-USER> (+ 1/2 1/3)
5/6
CL-USER> (/ 1 2.0)
0.5
CL-USER> (float 1/2)
0.5
```

ratioの結果は常に正規化されます。gcdで約分され符号は分子に付き(`2/4` は `1/2`
として読み込まれます)、分母が1に約分される場合は整数へ降格されます(`(/ 10 2)` は `5`、`(+ 1/2 1/2)`
は `1`)。算術、比較(`= < > <= >=`)、`eq`/`eql`、`abs`/`min`/`max`/`1+`/`1-`/`signum`、述語(`numberp`,
`rationalp`, `zerop`, `plusp`, `minusp`)、`truncate`/`floor`/`ceiling`/`round`、整数の指数を持つ
`expt`(`(expt 2 -1)` は `1/2`)、`numerator`/`denominator`
はすべてratioを扱います。浮動小数点が混ざると浮動小数点への伝播に切り替わります。単項の `(/ x)`
は逆数です(`(/ 2)` は `1/2`)。

ratioの分子と分母は他の整数と同じ整数なので、どのバックエンドでもratioは任意の大きさで正確です。**インタプリタおよびJVMコンパイラ**は分子と分母を多倍長整数として、**WASMコンパイラ**は他のすべての整数と同じ昇格する整数表現として保持するため、`(/ 3000000000 7)` はどこでも `3000000000/7` です。ratioの `float` は4つのバックエンドすべてで最も近いdouble(偶数丸め)になります(`(float 30000000000000004/100000000000000000)` は `0.30000000000000004`)。コンパイルされた `read`/`load` のために発行されるランタイムリーダは、フロントエンドと同じくratioのトークンをパースします(`(read-from-string "1/3")` は `1/3`)。`mod`/`rem` はratioを含む任意の実数を受け付け、`evenp`/`oddp`、`gcd`/`lcm`、`isqrt` はCommon Lispと同じく整数だけを受け付けます。

## コメント・フィーチャー条件・`*features*`

`;` の行コメントに加えて、リーダは Common Lisp の `#| ... |#`
ブロックコメント(標準どおりネスト可)と `#+`/`#-` フィーチャー条件をサポートします。`#+expr form` はフィーチャー式が成立するときだけ
`form` を残し、`#-expr form` は成立しないときだけ残します。フィーチャー式はフィーチャー名、または
`(and ...)`/`(or ...)`/`(not ...)` の組み合わせです(裸のシンボルでもキーワードでもよく、大文字小文字を区別しません)。アクティブなフィーチャーはすべてのバックエンドで
`:rontolisp`、加えてバックエンドを識別するフィーチャー — `:rontolisp-interpreter`、
`:rontolisp-jvm`、`:rontolisp-wasm` — が1つで、1つのソースファイルでバックエンドごとのコードを選択できます。さらに
`:unicode` もアクティブです。これは「文字は Unicode
コードポイントである」というポータブルな綴りで、すべてのバックエンドで真なので、これで分岐するライブラリは
UTF-8 のパスを選びます。`:common-lisp` もアクティブです。これは言語ファミリーのフィーチャーで、ポータブルなコードは
`#+common-lisp` をフォールバックの分岐として書きます(準拠の主張である `:ansi-cl`
はありません)。ASDF がロード時に push するフィーチャーも、ここでは ASDF が常に
ロード済みなのでアクティブです(`:asdf`、`:asdf2`、`:asdf3`、`:asdf3.1`、`:asdf3.2`、
`:asdf3.3`、`:asdf-unicode`)。インタプリタと JVM には加えて
`:thread-support` があります(本当にスレッドを生成できます —
[`rontolisp:make-thread`](functions/rontolisp-make-thread.md) を参照)。また、リアクタモードの
WASM コンパイル(`--no-wasi` または `--no-gc`)には
`:rontolisp-reactor` が加わります — モジュールのエントリポイントはホストが呼ぶエクスポートである、という意味で、Clack
のハンドラバックエンドがトランスポートを選ぶ手掛かりです([Clack ガイド](../guides/clack.md)を参照)。`--component`
のコンパイルにはさらに `:rontolisp-component`
が加わります。これはバックエンドではなく**バウンダリ**の名前です。コンポーネントのホスト関数は canonical ABI
を通るので [`rontolisp:wasm-import`](../guides/wasm-gc-module.md)
はそこでは拒否され、これを宣言するソースは `#-rontolisp-component` で囲みます(`--component --no-wasi`
のビルドはリアクタでもあるので、両方が立ちます)。
`--native` の出力にはさらに `:rontolisp-native` が加わります。中身のモジュールはこれまでどおりの Preview 1
ビルドのままですが、それを包むランナーは Preview 1 単体にはない輸入(`rontolisp:fetch`、および
`macos-aarch64` での `objc:`/`appkit:`/`metal:`/`scene:`)に応えるので、native では fetch
し、それ以外の Preview 1 では代替する、というソースは `#+rontolisp-native` で囲みます。

`*features*` はそのリストを保持する普通のスペシャル変数で、これはすべてのバックエンドで同じです。`push`
でき、`setq` でき、他のスペシャル変数と同様に `let` で束縛できます。

ソースは**自分自身についてフィーチャーを宣言**することもできます。トップレベルの
`(pushnew :my-feature *features*)`(裸でも `eval-when`/`progn`
の中でもかまいません)はリーダに読まれるので、同じファイル内の `#+my-feature`
がそれを見ます。これは本物の Common Lisp
がファイルを1フォームずつロードすることで得ている定石で、ここでは4つのバックエンドすべてで同じように振る舞います。プログラムがトップレベルで**計算する**
push、つまり値を計算するもの(`(pushnew (intern name :keyword) *features*)`)や実行されるかどうかを計算するもの(`(if ok (pushnew :a *features*) (pushnew :b *features*))`)も、
同じファイルの下のフォームの `#+` を4つのバックエンドすべてで決めます。インタプリタはそれを実行済みで、コンパイルパスはそのためにコンパイル時に実行します。関数本体の中の
push は、その関数を呼んでも数えられません。どちらの push も、その後にロードされるすべてのファイル
— 次の `load`、ASDF システムの次のコンポーネント、後からロードされるシステム — の読み取りも決めます。Common
Lisp の `load` と同じく、各ファイルは前のファイルが残した `*features*` で読まれるからです。`.asd`
ファイルでの push も、その後のすべてのソースの読み取りを決めますが、他の `.asd` の読み取りには影響しません([システムガイド](../guides/asdf-systems.md)を参照)。

さらに、**利用者**がコマンドラインでフィーチャーを宣言できます。`--feature NAME`
(カンマ区切り、繰り返し指定可)はその実行で読まれるすべてのソース — エントリファイル、それが
`load` するファイル、その下でロードされる ASDF システム — のフィーチャーセットを広げ、`*features*`
にも同じ名前を入れます。したがって `(member :sbcl *features*)` とその隣の `#+sbcl`
が食い違うことはありません。プログラムのコンパイル中にマクロが問い合わせる場合も同じです。

```bash
rontolisp app.lisp --feature sbcl
rontolisp app.lisp -o app.jar --feature sbcl,clisp
```

これは、`#+sbcl` / `#+clisp` / `#-(or ...)` の連鎖が rontolisp
の存在以前に書かれている移植性重視のライブラリのためのものです。その連鎖はこちらのフィーチャーを1つも名指ししないので、`sbcl`
ブランチが使うプリミティブがすべて SBCL と完全に同じ答えを返す場合でも、呼び出しはすべて else
ブランチ — たいていは `(error "not implemented")` — に落ちます。rontolisp が `:sbcl`
を自分から宣言することはありません。それを求めていないすべてのプログラムに対して嘘をつくことになるからです。このフラグは、それを**あなた**が読んだライブラリについて、これから始める実行に対して行う宣言にします。結果もあなたのものです。同じ宣言は、その実装の内部を実際に呼ぶブランチも選びます。rontolisp
自身のフィーチャーは拒否されます。`:rontolisp`、バックエンドフィーチャー、ターゲットを表すもの(`:rontolisp-component`、`:rontolisp-reactor`
など)は出力が何であるかを表しており、出力が何であるかを決めるのは `-o` とその隣のフラグだからです。

```lisp
#| a block comment
   #| nesting like Common Lisp |#
   still commented |#
#+rontolisp (print :ok)             ; kept: :rontolisp is always active
#-(or sbcl ccl) (print :portable)   ; kept: neither feature is active
#+sbcl (print (uses #.unsupported-syntax))
(print (car *features*))            ; the first feature is always :rontolisp

(pushnew :my-feature *features*)
#+my-feature (print :announced)     ; kept: the reader saw the push above
(print (and (member :my-feature *features*) t))
```

注意点:

- 読み取りはフロントエンドで一度だけ行われます。インタプリタは
  `:rontolisp-interpreter` で読み、`.class`/`.wasm` へのコンパイルは
  `:rontolisp-jvm`/`:rontolisp-wasm` で読むため、コンパイル済みプログラムの `#+`
  条件が解決されるセットはコンパイル時に固定されます。コンパイル時の
  `load`/`require`/`asdf:load-system`
  インクルードで取り込まれるファイルも、同じターゲットフィーチャーに、それより前に取り込まれたファイルが push
  したものを加えて読まれます。実行時の `*features*` のリストも、その同じセットから始まります。
- `--feature` が届くのは**あなたが持ち込んだ**ソース — エントリファイル、それがロードするすべて、その下でロードされる
  ASDF システム — です。rontolisp
  自身が同梱するソース(プレリュード、組み込みライブラリ、システムのシム)には決して届かず、そちらは常にバックエンド自身のセットで読まれます。サードパーティのライブラリについてあなたが行う宣言が、その下にあるこちらの条件式を書き換えてはならないからです。プログラムが行う push もそちらには届きません。
- 不成立の `#+`/`#-` ガードでスキップされるフォームは、パースされずに生の文字レベルでスキップされるため、rontolisp
  がサポートしない構文を使っていても構いません(それがガードの目的です)。
- `#.` の read 時評価はサポート **されます**: 各 `#.` データはそのトップレベルフォームが実行される直前に評価され
  — インタープリタではグローバル環境に対して、JVM / WASM
  コンパイルパスではコンパイル時(マクロ時)評価器に対して — 値がフォームに置換されます。`.asd`
  ファイルの `defsystem` 内の `#.` は、その値がロード対象を決める箇所でだけ評価されます([システムガイド](../guides/asdf-systems.md)を参照)。ブラウザプレイグラウンドの
  Compile ボタンは `#.` をサポートしません。
- フィーチャー式は `#.` で計算してもかまいません
  (`#+#.(cl:if (cl:find-symbol "X" "SB-IMPL") '(and) '(or)) form`)。このガードは `#.`
  が評価される時点、つまりトップレベルフォームが実行される直前に決まるので、それより前のフォームが見えます。不成立のガードは
  `form` が名指すパッケージを引かずに `form` を捨てます。このガードはトップレベルフォームかリストの要素として置く必要があり、`'`、`#'`、`` ` ``、`,`、`#n=`、ドット対の
  `.` の後ろ、ベクタや配列のリテラルの中、入れ子の backquote の中では読み取りエラーです。
- コンパイル済みプログラムの `read-from-string` は、フィーチャー条件を読むと
  プログラムからわかる場合だけそれを解決します —
  [コンパイル済み read/load の制限](../guides/read-load-limitations.md)を参照してください。

## ソース位置リテラル(`rontolisp:current-file`、`rontolisp:current-line`)

リーダが、そのシンボルが置かれている位置に置換する2つのシンボルです。`pi` や限界値定数がバックエンドごとのグローバルに束縛されるシンボルになった今、読み取り時置換として残るのはこの2つだけです(上の表を参照)。
`rontolisp:current-file` は元ファイル名の文字列
(存在しない場合 — REPL の1行や `read-from-string` — は `nil`)に、
`rontolisp:current-line` はそのシンボル自身が乗っている1始まりの行番号になります。置換後はただのリテラルなので実行時コストはゼロで、インタープリタと全コンパイルバックエンドで同じ値になります。

`load` / `require` / `asdf:load-system` で取り込まれたファイルは、スプライス先のエントリファイルではなく
**自分自身** を名乗ります。これが要点です:
多数のファイルから組み上げられたプログラムでも、メッセージが本当の出所を言えます。ファイル名はフロントエンドが見たままの綴り(コマンドラインで与えたパス、または
`load` が解決したパス)で、read エラーの綴り方と同じです。

```console
$ cat lib.lisp
(defun where ()
  (list rontolisp:current-file rontolisp:current-line))
$ cat main.lisp
(load "lib.lisp")
(print (where))
(print (list rontolisp:current-file rontolisp:current-line))
$ rontolisp main.lisp
("lib.lisp" 2)
("main.lisp" 3)
```

注意点:

- 置換は **read 時** に行われるため、`defmacro` のテンプレート内ではマクロの呼び出し側ではなくマクロ自身の定義位置を指します。したがってロギングマクロは、C
  で `__FILE__` / `__LINE__` を渡すのと同じように、呼び出し側で引数として渡します:

  ```console
  (defmacro log-at (file line msg)
    `(format t "~a:~a: ~a~%" ,file ,line ,msg))

  (log-at rontolisp:current-file rontolisp:current-line "started")
  ; app.lisp:12: started のように出力される
  ```

- 認識されるのは修飾付きの綴りのみです(`rontolisp:current-file`、
  `rontolisp::current-file`、`rl:current-file`)。`rontolisp`
  パッケージの他のシンボルと異なり、`(in-package rontolisp)` 後の非修飾での使用は
  **できません**: read は `in-package` ディレクティブの解釈より前に行われるためです。
- read 時であるため、クォートされたデータ内も含めて出現箇所すべてが置換されます —
  `'rontolisp:current-line` はシンボルではなく数値です。`#+`/`#-` や `#.`
  と同じ規則です。

## ドット対・連想リスト・属性リスト

リーダはCommon Lispのドット対記法をサポートします。`(a . b)` は car が `a`、cdr が
`b` の単一のconsセルを表し、`(a b . c)` は最後の cdr が `nil` ではなく `c`
になるリストです。連想リスト(alist)のリテラルはこの記法で書きます:

```lisp
(cdr (assoc 'b '((a . 1) (b . 2)))) ; => 2
```

ドット末尾はバッククォートテンプレートでも機能し(`` `(a . ,x) `` は `cons`
の連鎖に展開されます)、コンパイルされたプログラムのランタイムリーダも同じ記法をパースするため、`"(a . 1)"`
の `read`/`read-from-string` はすべてのバックエンドで同一に動作します。リストの外に単独で現れる
`.` はCommon Lispと同様に読み取りエラーです。またバッククォートテンプレート内では
`,@` とドット末尾を組み合わせることはできません。**呼び出し位置**のドット末尾(`(+ 1 . 2)`
など)は3つのバックエンドすべてでエラーになります -- ドット対はデータとしてのみ意味を持ちます。

連想リスト関数群 -- `assoc`、`assoc-if`、`rassoc`、`acons`、`pairlis`、`copy-alist`
-- は3つのバックエンドすべてで機能します。`assoc` と `rassoc` は既定では `eql`
で比較し、`member` と同様に省略可能な `:test`/`:key` キーワード(`:test` は関数指定子。
文字列キーには `#'equal` など。`:key` は比較の前に各ペアの car/cdr へ適用される
セレクタ)を受け付けます:

```lisp
(assoc "b" '(("a" . 1) ("b" . 2)) :test #'equal) ; => ("b" . 2)
```

属性リスト(plist) -- `(:a 1 :b 2)` のようにインジケータと値が交互に並ぶ平坦なリスト
-- は、キーワードを使うalistの親戚です。`getf` はインジケータに対応する値を読み取り(デフォルト値も指定できます)、
`(setf (getf place indicator) value)` は値を置き換えるか組を追加し、`remf`
マクロは組を取り除きます。書き込みと削除では、plistは変数などの `setf` プレースに保持されています。ラムダリストの `&key`
パラメータも同じ形から解析されます。シンボルも自身の属性リストを持ちます(`get`、`symbol-plist`):

```lisp
(let ((p (list :a 1 :b 2)))
  (remf p :a)
  (setf (getf p :c) 3)
  (list (getf p :c) (getf p :a 'none))) ; => (3 NONE)
```

## 配列

`make-array`、`aref`、`(setf (aref ...))` は3つのバックエンドすべてで機能します。
**階数0以上の任意の階数**の配列がサポートされます。dimensions引数は整数(階数1)または整数のリストで、`:initial-element`
はすべてのセルを設定します(デフォルトはnil)。空リスト(`nil`)は**階数0**の配列になります。これは Common Lisp
における「スカラーを配列として見た箱」であり、要素を1つだけ保持し、`aref` と `(setf (aref ...))`
は添字なしでその要素に到達します。要素は行優先で格納されO(1)でアクセスでき(階数に依存しないフラットなアクセスは
[`row-major-aref`](functions/row-major-aref.md) /
[`array-row-major-index`](functions/array-row-major-index.md))、配列は同一性(`eq`)で比較されるため、異なる2つの配列が
`equal` になることはありません。`length`
はベクタ(階数1の配列)の要素数を返します。多次元配列はシーケンスではないため、`length`
は `type-error` を通知します。
ベクタは [`vector`](functions/vector.md) で構築し、[`svref`](functions/svref.md)
で読み取ることもできます。配列の形状は
[`array-dimensions`](functions/array-dimensions.md) /
[`array-rank`](functions/array-rank.md) /
[`array-total-size`](functions/array-total-size.md) で調べられ、
[`coerce`](functions/coerce.md) はリスト・ベクタ・文字列を相互に変換します。
配列の上で numpy スタイルのベクトル・行列演算を行うには
[`linalg` パッケージ](../guides/linear-algebra.md)を参照してください。
ネストしたループでインデックス参照する2次元配列:

```lisp
(let ((m (make-array (list 2 3) :initial-element 0)))
  (setf (aref m 1 2) 9)
  (incf (aref m 1 2))
  (aref m 1 2)) ; => 10
```

`#(...)` リーダ構文は、要素がデータとして(評価されずに)読み込まれる自己評価される階数1のベクタリテラルを表します。例:
`#(1 2 3)` や `#(a "b")`。階数nの配列は、内容を深さnのネストしたリストとして `#nA((...) ...)`
と書きます(行列は `#2A`、階数3の配列は `#3A`、...)。同じ深さのリストはすべて同じ長さでなければならず、
不揃いな内容は読み込みエラーになります。リストの代わりに任意のシーケンスを書けます。内容全体でも同じです。
`#1A"ab"` は 2 文字を、`#2A(#(1 2) "ab")` は 2 行を、`#1A#.(f)` は読み込み時に `(f)` が返したものを保持します。
階数0の配列は括弧を**まったく伴わない** `#0A<datum>`
と書くので、`#0A5` は数 5 を、`#0A(1 2)` はリスト `(1 2)` を保持します。配列はすべてのバックエンドで同じ可読構文で印字され、`prin1`
は文字列要素を引用符で囲み、`princ` は囲みません:

```lisp
(print #(1 2 3))                          ; #(1 2 3)
(princ #(a "b"))                          ; #(a b)
(print #2A((1 2) (3 4)))                  ; #2A((1 2) (3 4))
(aref #3A(((1 2) (3 4)) ((5 6) (7 8))) 1 0 1) ; => 6
(make-array (list 2 2) :initial-element 0) ; #2A((0 0) (0 0))
(print #0A5)                              ; #0A5
(aref #0A5)                               ; => 5
(let ((z (make-array nil))) (setf (aref z) 7) z) ; => #0A7
```

配列リテラルは**定数ではなくコンストラクタ**です。評価するたびに新しい、独立に変更可能な配列を
構築するので、関数本体に書いたリテラルはその配列を簡潔に綴る手段になり、結果に書き込んでも次の
呼び出しには届きません。これはすべての配列構文(`#(...)`、`#nA(...)`、`#*1011`、`#d(...)`、
`#f(...)`)について、すべてのバックエンドで成り立ちます。Common Lisp はリテラルを共有したままに
し、その変更を未定義とするため、下の `(eq (f) (f))` は準拠処理系では `T` を返しますが、ここでは
`NIL` になります:

```lisp
(defun tri () #(1 2 3))
(eq (tri) (tri))                          ; => NIL
(let ((v (tri))) (setf (aref v 0) 99) v)  ; => #(99 2 3)
(tri)                                     ; => #(1 2 3)
```

同じ構文でも **`quote` の下では定数**であり、Common Lisp と同じです。1 つの quote 箇所を
評価するたびに、どのバックエンドでも同じ共有オブジェクトが返ります。quote されたリストでも
配列でも同様で、`(defun f () '(1 2 3))` の `(eq (f) (f))` は `T` になり、結果への破壊的な
書き込みは次の呼び出しに届きます。quote されたデータは、他の Common Lisp と同様に読み取り
専用として扱ってください。

**構造体リテラルとパス名リテラルは `quote` の外でも定数**です。`#S(...)` と `#P"..."` は
自己評価的で、1 つの箇所を評価するたびに、どのバックエンドでも同じ共有オブジェクトが返ります。
そのため `(defun f () #P"a/b.txt")` の `(eq (f) (f))` は `T` になります。上のコンストラクタ
規則に従わない唯一のリテラル構文です。

### パックド浮動小数点配列(`#d` / `#f` / `#bf16`)

`#d(...)`・`#f(...)`・`#bf16(...)` は**パックド浮動小数点配列**を表します。これは要素をアン
ボックスで格納する浮動小数点型の配列です。`#d(...)` は `double-float`(f64)、
`#f(...)` は `single-float`(f32 -- メモリは半分、SIMD レーン数は 2 倍)です。
`#(...)` と同じ記法で読み込まれますが、各要素は配列の浮動小数点型に強制変換される
ため、`#d(1 2 3)` と `#d(1.0 2.0 3.0)` は同じベクトルであり、
`(array-element-type #d(1.0))` は `double-float`(`#f` なら `single-float`)になり
ます。高階のリテラルはネストしたリストで書き(`#d((1.0 2.0) (3.0 4.0))` は行列)、
実行時には `(make-array n :element-type 'double-float)`(または `'single-float`)
で構築できます。

`#bf16(...)` は 3 つめの幅、**bfloat16** です。IEEE binary32 の上位 16 ビット --
符号 1 ビット、f32 と同じ指数 8 ビット、仮数 7 ビット -- であり、f32 の全範囲を
`#d` の 1/4 のメモリと約 3 桁の 10 進精度で保持します。公開された機械学習チェック
ポイントがこの形式で重みを格納しているのはそのためです。これは計算用ではなく
*格納用*の幅です。重みを保持するために使うものであって、行列式を求めるためのもの
ではありません。実行時には `(make-array n :element-type 'bfloat16)` で構築でき、
`(array-element-type #bf16(1.0))` は `bfloat16` を返し、印字結果は他の 2 つと同様に
`#bf16(...)` として読み戻せます。型名としては [`subtypep`](functions/subtypep.md) の束で
`float` の下に位置し、この型に属するスカラはありません。**インタプリタと JVM のみ**です -- WASM バックエンド
に bfloat16 配列は存在せず、それを要求した呼び出しの位置で幅を名指しして拒否します
(`bfloat16 arrays are supported on the interpreter and the JVM only`)。

スカラは `double` のままです。要素を読むと `double` に拡張され(single-float 要素は
f32 -> f64 に拡張)、格納するときは配列の幅に丸められます(single-float 配列では
f64 -> f32)。bfloat16 のスカラも存在しないため、`#bf16` の要素を読むとその 16 ビット
が表す `double` がそのまま返り(bfloat16 パターンの拡張は何も失いません)、格納時は
最近接偶数丸めで丸められます -- [`rontolisp:bfloat16-bits`](functions/rontolisp-bfloat16-bits.md)
と同じ丸めです。非実数を格納すると型エラーです(一般配列は任意の値を保持します)。
それ以外のすべての操作 -- `aref`・`(setf (aref ...))`・`length`・`row-major-aref`・
`array-rank`・`array-dimensions`・`coerce` -- は同じ数値の一般配列と同じように機能し
ますが、印字だけは独自の `#d(...)` / `#f(...)` リーダ構文を用いるため、その印字結果を
読み戻すと(アンボックス表現を保ったまま)同じ幅のパックド配列になり、一般配列に劣化
しません。数値カーネルが用いる、アンボックスで浮動小数点に特化した表現に過ぎないため、
フィルポインタ・可変長(adjustable)・ずらし配列(displaced)は利用できません(それ
らには一般配列が必要です)。`double-float` の幅が既定で、`linalg` が生成するのもこの
幅です。パックド配列上の高速なベクトルカーネル(および任意のハードウェアアクセラレー
ション)については [`vec` パッケージ](../guides/simd-acceleration.md)を参照してくだ
さい。パックド配列はバイナリ I/O のバッファでもあります。[`read-sequence`](functions/read-sequence.md) /
[`write-sequence`](functions/write-sequence.md) はその要素を生のリトルエンディアン IEEE-754 として
一括転送します(任意ランク、行優先順)。重みファイルや numpy のダンプはこうして読み込みます。
`#bf16` 配列が転送するのは*格納されているパターン*そのもの、1 要素あたりリトルエンディアン
2 バイトです。これは BF16 の safetensors や GGUF のテンソルが保持しているものそのままなので、
そうしたテンソルは一切の変換なしに読み込め、書き戻せばファイルをバイト単位で再現します。

```lisp
(aref #d(1.0 2.0 3.0) 1)                   ; => 2.0
(array-element-type #d(1 2 3))             ; => DOUBLE-FLOAT
(array-element-type #f(1.0 2.0))           ; => SINGLE-FLOAT
(array-element-type #bf16(1.0 2.0))        ; => BFLOAT16
(aref #bf16(0.1) 0)                        ; => 0.10009765625
(print #d((1.0 2.0) (3.0 4.0)))            ; #d((1.0 2.0) (3.0 4.0))
(coerce #d(1 2 3) 'list)                   ; => (1.0 2.0 3.0)
(let ((v (make-array 3 :element-type 'single-float :initial-element 0.0)))
  (setf (aref v 0) 5)
  v)                                        ; => #f(5.0 0.0 0.0)
```

## ハッシュテーブル

`make-hash-table`、`gethash`、`(setf (gethash ...))`、`remhash`、`clrhash`、`hash-table-count`、`hash-table-p`、`maphash`
は3つのバックエンドすべてで機能します。どのキーを同じキーとみなすかはテーブルの `:test` で決まり、既定は ANSI Common Lisp と同じ `eql` です。`eql`・`eq`
テーブルは集約(コンス・ベクタ・文字列・インスタンス)を同一性で、それ以外の値を値でキーにします。数値・シンボル・文字はエントリを引けますが、同じ内容で新しく作ったリストや文字列では引けません。`:test 'equal`
のテーブルはキーを構造的に比較します。`(list r c)`
のようなリストキーは等しいリストにマッチし、数値・シンボル・文字・文字列は値でマッチします。構造体や CLOS インスタンスはそれ自身にだけマッチします。`:test 'equalp`
はこれを広げます。このテーブルはキーを配置する前に畳み込むため、`"CS"`・`"Cs"`・`"cs"` は1つのキーになり、`#\a` と
`#\A` も1つ、浮動小数点数とそれに等しい有理数も1つ(`1` と `1.0`、`1/2` と `0.5`)で、それらのリストは要素ごとに、構造体や CLOS インスタンスはスロットごとに畳み込まれます。配列は意図的に畳み込みません
(ベクタのキーは同一性で比較されるため、畳み込んだコピーは自分自身を見つけられません)。ハッシュテーブルも畳み込まないため、キーにしたテーブルと `equalp` な別のテーブルでは見つかりません。`:test` はシンボルか4つの関数のいずれか(`#'equalp`)で、
リテラルでも実行時に計算した値(`(apply #'make-hash-table initargs)`)でもかまいません。畳み込みはキーの配置にだけ使われ、`maphash`
は各キーを最初に格納したときの形で返します。`"cs"` で書き込んだ後に `"CS"` で書き込んだエントリでは `"cs"` が、`0.5`
で書き込んだエントリでは `0.5` が返ります。テーブルにすでにあるキーで格納すると、どのテストでも値だけが置き換わりキーはそのまま残ります。`maphash` はどのバックエンドでも挿入順にエントリをたどります(削除してから再び格納したキーは最後に来ます)。ANSI は順序を規定していないため、ポータブルなコードはこれに依存すべきではありません。テーブル自体はSBCLの印字形式から末尾の同一性ハッシュを除いた
`#<HASH-TABLE :TEST EQL :COUNT n>` として印字されます -- どのバックエンドでも同じテキストで、エントリの内容は含まれません。`:TEST`
は実際に検索が実装しているテストです(`hash-table-test`
が返す答えと同じです)。`:COUNT` は現在のエントリ数で、`hash-table-count` が返す値と同じです。`equal` テーブルはキーを深さ上限付きの構造ハッシュで配置し、その後
`equal` で判定するため、検索コストはキーの印字形の大きさに依存せず、構造が循環しているキーも使えます(同じオブジェクトで格納・取得する限り)。

```lisp
(let ((h (make-hash-table)))
  (setf (gethash 'a h) 1)
  (princ-to-string h))                      ; => "#<HASH-TABLE :TEST EQL :COUNT 1>"
```

```lisp
(let ((h (make-hash-table)) (q (make-hash-table :test 'equal)))
  (setf (gethash (list 1 2) h) 'a)
  (setf (gethash (list 1 2) q) 'a)
  (list (gethash (list 1 2) h) (gethash (list 1 2) q))) ; => (NIL A)
```

```lisp
(let ((h (make-hash-table :test 'equalp)))
  (setf (gethash "CS" h) 1)
  (list (gethash "Cs" h) (hash-table-count h)
        (hash-table-test h)))               ; => (1 1 EQUALP)
```

これらは3つのバックエンドすべてで第一級の関数値としても使用でき(`#'gethash`、`#'remhash`、`#'clrhash`、`#'hash-table-count`、`#'hash-table-p`、`#'maphash`、`#'make-hash-table`)、呼び出し位置と同じ引数を取ります。典型的な使い方 -- placeに対する `incf`
でのカウント:

```lisp
(let ((counts (make-hash-table :test 'equal)))
  (dolist (w '("a" "b" "a"))
    (incf (gethash w counts 0)))
  (gethash "a" counts)) ; => 2
```
