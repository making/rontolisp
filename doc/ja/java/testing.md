# Java のプログラムをテストする

プログラムのテストが JDK で通っても、rontolisp がコンパイルしたプログラムは JDK のものでは
ありません。[サブセット](index.md)は言語を自前で処理し、クラスも自前のものを持つので、
surefire で通ったスイートは、コンパイルしたプログラムが正しく動くことの保証になりません。
`rontolisp test` は同じテストソースを、rontolisp が作るプログラムに対して実行します。

```console
$ cat src/test/java/shop/CartTest.java
package shop;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CartTest {

    @Test
    void anEmptyCartCostsNothing() {
        assertThat(new Cart().total()).isZero();
    }

    @ParameterizedTest
    @CsvSource({ "tea, 2, 900", "cup, 1, 1200" })
    void aLineCostsItsPriceTimesItsCount(String item, int count, int total) {
        assertThat(new Cart().add(item, count).total()).isEqualTo(total);
    }

    @Test
    void anUnknownItemIsRefused() {
        assertThatThrownBy(() -> new Cart().add("spoon", 1)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("spoon");
    }

}
$ rontolisp test --java-source-path src/main/java \
    --java-source-dep org.junit.jupiter:junit-jupiter-params:6.0.3 src/test/java/shop/CartTest.java
Running shop.CartTest
Tests run: 4, Failures: 1, Errors: 0, Skipped: 0 <<< FAILURE! -- in shop.CartTest
shop.CartTest.aLineCostsItsPriceTimesItsCount[2] <<< FAILURE!

expected: 1200
 but was: 1000
	at shop.CartTest.aLineCostsItsPriceTimesItsCount(CartTest.java:20)

Results:

Tests run: 4, Failures: 1, Errors: 0, Skipped: 0
$ echo $?
1
```

ターゲットはテストファイル 1 つ、または 1 つのソースツリーの複数のファイルで、1 つの
プログラムとして実行します。最初のファイルのクラスが先で、次のファイルのクラスが続きます。
コンパイルしたプログラムには走査するクラスファイルがないので、テストはファイルをコンパイル
するときに見つけます。対象は、各ファイルのクラスのうちテストを持つものすべてと、その中の
`@Nested` クラスです。2 つ目以降のファイルは、最初のファイルのツリーの、パッケージとクラス名が
示すパスに置きます。

```bash
rontolisp test --java-source-path src/main/java \
    --java-source-dep org.junit.jupiter:junit-jupiter-params:6.0.3 \
    src/test/java/shop/CartTest.java src/test/java/shop/stock/StockTest.java
```

ディレクトリを渡すと、その下の `.java` ファイルをパスの順に渡したのと同じになります。
`rontolisp test ... src/test/java` はツリーのテストをすべて実行します。どのクラスがテストを
持つかはファイルと同じ方法で調べます。自身にテストのアノテーションがないクラスも、テストを
継承していることがあるためです。

テスト対象のコードは
[ソースパス](index.md#using-a-third-party-library) (`--java-source-path`、
`--java-source-dep`) から読み、テストと一緒にコンパイルします。そのためテストは、javac のもとと
同じように、自分のパッケージのパッケージプライベートなメンバーを呼べます。

JUnit Jupiter は、プロジェクトの依存であるのと同じくプログラムの依存であり、ほかのライブラリと
同じようにソースからコンパイルします。`--java-source-dep
org.junit.jupiter:junit-jupiter-params:VERSION` にプロジェクトがテストに使うバージョンを書くと、
パラメータ化テスト、API、それらの依存がそろいます (パラメータ化テストのないファイルなら
`junit-jupiter-api` で足ります)。そのライセンス (EPL-2.0) に従うのは、JDK で実行するときと同じく
プログラムの側です ([コンパイルしたプログラムのライセンス](../compiling/licenses.md))。
JUnit Jupiter がないと、そのことを伝えて止まります。

```console
$ rontolisp test --java-source-path src/main/java src/test/java/shop/CartTest.java
error: src/test/java/shop/CartTest.java:12:5: the class org.junit.jupiter.api.Test is not on the source path: JUnit Jupiter is a dependency of the program, compiled from its sources (--java-source-dep org.junit.jupiter:junit-jupiter-params:VERSION)
```

サブセットは AssertJ の一部を、同じ名前で自前で持っています
（[AssertJ のうちあるもの](#what-there-is-of-assertj)）。AssertJ のソース jar がソースパスに
あっても（Maven プロジェクトではテスト依存がそこに置かれます）、テストの実行にはこの一部を
使います。テストがそこにないものを使うときは、代わりにプロジェクト自身の AssertJ をその jar から
JUnit Jupiter と同じように読み、opentest4j も一緒に読みます。何が足りなかったかは注記で
知らせます。jar がなければ、足りないものを拒否します。

プロジェクト自身の AssertJ を読むと、検査はすべて AssertJ のもので、文言も、失敗が投げるクラスも
AssertJ のものです。その分、実行は数倍大きく、コンパイルも数倍遅くなります（10 個の検査で、
`.wasm` は 0.33 MB に対して 3.0 MB、コンパイルは 8 秒に対して 43 秒）。
`--assertj-from-source-path` を付けると、最初からプロジェクト自身の AssertJ を読みます。

```bash
rontolisp test --assertj-from-source-path --java-source-path src/main/java \
  --java-source-dep org.junit.jupiter:junit-jupiter-params:6.0.3 \
  --java-source-dep org.assertj:assertj-core:3.27.7 src/test/java/shop/CartTest.java
```

このとき JDK 上の AssertJ と違う点: 例外の `getStackTrace()` はフレームを 1 つ、その例外を
作ったテスト自身のフレームだけを返すので、メッセージに出るトレース (`hasMessage` が検査する
例外のもの) にはフレームがありません。`Thread.currentThread().getStackTrace()` は
`Thread.getStackTrace` のフレームを 6 つ返します (AssertJ の検査が読む深さです。
`SpliteratorAssert` のメッセージは `spliterator characteristics` ではなく `spliterator` と
書きます)。ソフトアサーションは動きます: プログラムがソフトにするアサーションクラスの下の
クラスを、プログラムをコンパイルする場所で (AssertJ が実行時に Byte Buddy で作るのと
同じように) 書くので、それを使うプログラムのコンパイルはさらに遅く大きくなります。

終了ステータスは、全テストが通れば **0**、1 つでも失敗したとき・コンパイルが拒否されたとき・
テストが 1 つも実行されなかったときは **1**、コマンドラインが誤っていれば **2** です。
surefire の数え方と同じく、`AssertionError` を投げたテストは失敗、それ以外の例外はエラーです。
パラメータ化テストは 1 回の実行が 1 つのテストで、実行の中での順番が名前に付きます。
アサンプションが成り立たないテスト (`assumeTrue`、`abort`) はスキップです。`@BeforeAll` で
成り立たなければそのクラスのテストすべてをスキップし、surefire と同じく、テストと `@Nested`
クラスをそれぞれ 1 つと数えます。

失敗のメッセージの下には、その例外が作られた位置を 1 行で書きます。surefire のスタック
トレースのうち、テスト自身のソースツリーに属する最初のフレームの行で、クラスはバイナリ名、
メソッドは javac が付ける名前（ラムダは `lambda$aTest$0`、コンストラクタは `<init>`）、
ファイルと行は失敗した呼び出しのものです。プログラムのアサーションクラスが `failWithMessage` で
作る失敗には、その検査を呼んだコードの位置を書きます。AssertJ が、アサーション自身のクラスの
フレームをトレースから除くためです。エラーでは、例外の下と各原因の下にそれぞれ書きます。
実行そのものが作る例外（変換できない引数、時間を超えたテスト）には書きません。surefire の
トレースでも、そこにテストのフレームはないためです。トレースのほかの行は書きません。テスト
自身のコードが複数のスレッドで同時に動く場合は、別のスレッドが実行した行が書かれることが
あります。

## 4 つのバックエンドで

`-o` がなければテストはインタプリタで実行されます。`-o` を付けると実行そのものがコンパイル
され、成果物は同じレポートと同じ終了ステータスを持ちます。

```bash
T="rontolisp test --java-source-path src/main/java
   --java-source-dep org.junit.jupiter:junit-jupiter-params:6.0.3
   src/test/java/shop/CartTest.java"
$T                                                          # interpreter
$T -o CartTests.class && java CartTests                     # JVM
$T -o cart-tests.wasm && wasmtime run cart-tests.wasm       # WASM preview 1
$T -o cart-tests-comp.wasm --component && \
  wasmtime run cart-tests-comp.wasm                         # WASM component
```

`@TempDir` のディレクトリは `/tmp` に作ります。`.wasm` から使うには `/tmp` をプリオープン
します (`wasmtime run --dir /tmp cart-tests.wasm`)。

テストの中でサーバーを起動し、そのサーバーにリクエストを送ることができます。
`com.sun.net.httpserver.HttpServer` と `java.net.http` のほか、その上に作られたもの
(ランダムなポートで起動する Spring Boot のサーバーなど) も同じです。インタプリタと JVM では、
マシンのソケットで通信します。`.wasm` には待ち受けるポートがないため、サーバーにはプログラムの
中で届けます。`localhost`、`127.0.0.1`、`[::1]` 宛てで、実行中に起動したサーバーのポートを
指すリクエストは、そのサーバーに渡します。プログラムの外からそのサーバーにリクエストを送る
ことはできません。それ以外のアドレスへのリクエストを、コンポーネントは `wasi:http` で送ります。
送るかどうかにかかわらず `wasmtime run -S http=y` が必要です。Preview 1 のモジュールには送る
手段がなく、その旨を示す `IOException` で失敗します。

`@Timeout` は、待機しているテストにはどのバックエンドでも割り込みます。`.wasm` ではスレッドが
交代で実行されるため、待機しないテストには実行中に割り込みません。そのテストは終了した時点で
同じ `TimeoutException` で失敗します。

## Maven プロジェクト

[Maven プラグイン](../compiling/maven-plugin.md#junit-jupiter-tests-srctestjava)の `test`
ゴールは、`test` フェーズで surefire の後に、プロジェクトのテストをこの方法で
`<backends>` が挙げるバックエンドで実行し、失敗したテストの名前を示してビルドを失敗させます。

## JUnit Jupiter

| アノテーション | 実行されるもの |
| --- | --- |
| `@Test` | `@TempDir`、`TestInfo`、AssertJ のエクステンションが与える[ソフトアサーション](#soft-assertions)、および[エクステンション](#extensions)が解決するもの以外のパラメータのないメソッド |
| `@RepeatedTest` | メソッドを `value` 回実行します。各回には `RepetitionInfo` を与え、`name` (`{displayName}`、`{currentRepetition}`、`{totalRepetitions}`) で名前を付けます。失敗が `failureThreshold` 回に達すると残りはスキップします。JUnit と同じく、スキップする回にもインスタンスは作ります。`value` が正でない、しきい値が範囲外、名前が空白のときはテストのエラーです |
| `@ParameterizedTest` | ソースが与える行ごとに 1 回ずつメソッドを実行し、そのあと `AutoCloseable` である引数を最後のものから閉じます (`autoCloseArguments = false` なら閉じません)。ソースは `@ValueSource` (要素は 1 つ。`classes` も可)、`@CsvSource` (全要素。引用符で囲んだ値は複数行にわたってよく、`textBlock` の行で `commentCharacter` から始まるものはコメント)、`@CsvFileSource` (全要素。`resources` はファイルのコンパイル時に、クラスリテラルの `getResourceAsStream` と同じくテストのクラスから探し、`files` は実行する場所で読む)、`@MethodSource` (文字列リテラルで名前を書いたそのクラスの static メソッドか、`@TestInstance(PER_CLASS)` なら共有インスタンスのメソッド、名前を省いてテストと同名のもの、または `"pkg.Class#method"` と書いた別のクラスの static メソッド。戻り値は `Arguments`・配列・単一の引数の、`Stream`、`Iterable`、配列、`IntStream`、`LongStream`、`DoubleStream`)、`@FieldSource` (文字列リテラルで名前を書いたそのクラスのフィールドか、名前を省いてテストと同名のもの。static か、`@TestInstance(PER_CLASS)` なら共有インスタンスのもの。`"pkg.Class#field"` と書いた別のクラスの static フィールドも可。値は `Iterable`、配列、またはストリームかそのどちらかを返す `Supplier`)、`@EnumSource` (`value`、`names`、`mode`、`from`、`to`)、`@NullSource`、`@EmptySource`、`@NullAndEmptySource`、`@ArgumentsSource` (プログラムの `ArgumentsProvider`。順番が来たときに作り、`AnnotationConsumer` ならそれが受け取るアノテーションを 1 つずつ渡してから、テストの `ExtensionContext` と、JUnit 5.13 以降ではその `ParameterDeclarations` を与えて行を求めます) です。メソッド・フィールド・プロバイダが与える行は、次の行を求める前に実行します。そのため、ソースが出力するものや、いくつかの行の後で投げる例外は、それらの実行の間に現れます。引数は JUnit と同じように変換します。文字列はプリミティブ型とそのボックス (数値の `_` は除く)、enum、JUnit が変換する JDK の型 (`File`、`Path`、`URI`、`URL`、`UUID`、`BigDecimal`、`BigInteger`、`Charset`、言語タグによる `Locale`、`java.time` の型)、`String` を取る static ファクトリメソッドかコンストラクタを持つクラスに変換します。数値はプリミティブ型には拡大変換し、ボックスにはしません。JUnit が変換できない値は、JUnit と同じ文言でその実行のエラーになります。各回には JUnit と同じ名前を付け、その回の `TestInfo` と前後に実行するメソッドの `TestInfo` が示します。名前は `name` (既定は `[{index}] {argumentSetNameOrArgumentsWithNames}`) とそのプレースホルダで作り、文字列は `quoteTextArguments = false` でなければ引用符で囲み、`Named` の引数と引数セットはその名前、`useHeadersInDisplayName` の CSV ソースでは値の前にヘッダを書きます。javac を `-parameters` なしで使ったときと同じく、引数にパラメータの名前は付けません。空白だけの `name` や不正な `name` はテストのエラーです |
| `@TestFactory` | メソッドが作るテストを実行します。戻り値は `DynamicNode`、その配列、または `DynamicNode` の `Stream`・`Iterable`・`Iterator` です。`DynamicTest` はそれぞれ 1 つのテストとして数え、順番で名前を付け (`prices[2]`。`DynamicContainer` の中なら `prices[2][1]`)、表示名とともに報告します。`@BeforeEach` と `@AfterEach` は各テストの前後ではなく、ファクトリの前後で 1 回実行します。ストリームはテストの後で閉じます。テストを作る途中でファクトリやコンテナが投げた例外は、それ自身のエラーです。それまでに作られたテストは実行済みです |
| `@Timeout` | テスト、ファクトリ (ファクトリが作るテストは対象外)、テストの前後で実行するメソッドの制限時間です。クラスに付けると、そのクラスと `@Nested` クラスの各テストの制限時間になり、上位クラスとインタフェースから継承します。時間を過ぎるとテストのスレッドに 1 回割り込みます。待機は `InterruptedException` で終わり、メソッドはその後に何をしても何を投げても `TimeoutException` で失敗します。待機しないメソッドは最後まで実行されます。正でない値はエラーです。読む要素は `value`、`unit`、`threadMode` (`SEPARATE_THREAD` 以外) です |
| `@BeforeEach`、`@AfterEach` | 各テストの前後に、そのインスタンスで実行します。テストの `TestInfo` を与え、前後で実行するテストがすべて繰り返しテストなら `RepetitionInfo` も与えます。インタフェースと上位クラスのものはテストの前では先に、後では最後に実行し、`@Nested` クラスを囲むクラスのものは内側のクラスのものの外側で実行します |
| `@BeforeAll`、`@AfterAll` | static メソッド (`@TestInstance(PER_CLASS)` なら任意のメソッド) で、クラスの `TestInfo` を与え、そのクラスとその `@Nested` クラスのテスト全体の前後に実行します。例外を投げるとクラスのエラーになり、そのクラスのテストは実行されません |
| `@TestInstance` | `PER_CLASS` なら、クラスのテスト全体で 1 つのインスタンスを使います。`@BeforeAll` の前に作り、作れなければそのクラスは何も実行しません |
| `@TestMethodOrder`、`@Order` | クラスのテストを `MethodOrderer.OrderAnnotation` (`@Order` の順。付いていないテストは `Order.DEFAULT`)、`MethodName`、`DisplayName` (名前が同じならパラメータの型の順)、`Random`、またはプログラム自身の `MethodOrderer` の順序で実行します。プログラムの `MethodOrderer` には、テストがそのメソッド・表示名・アノテーションとともに渡されます。`MethodOrderer.Default` は宣言順です |
| `@TestClassOrder` | クラスの `@Nested` クラスと、その中の `@Nested` クラスを、`ClassOrderer.OrderAnnotation`、`ClassName`、`DisplayName`、`Random`、またはプログラム自身の `ClassOrderer` の順序で実行します |
| `@Tag`、`@Tags` | `TestInfo.getTags()` が返すタグ。テストのもの、次にクラスのもの (上位クラス、各インタフェース、自身の順)、次に囲むクラスのもので、前後の空白を除き、不正なタグは除きます。タグでテストを選ぶ実行はありません |
| `@Nested` | 内部クラスのテスト。テストごとに、囲むクラスのインスタンスの中に作ったインスタンスで実行します |
| `@Disabled` | テストをスキップとして数えます。クラスなら、そのテストと `@Nested` クラスをそれぞれ数えます |
| `@TempDir` | 型が `Path` か `File` のフィールドまたはパラメータ (コンストラクタのものも含む)。それぞれに専用のディレクトリを `/tmp` に作ります。static フィールドと共有インスタンスのものはそのクラスのテスト全体の前後、ほかは各テストの前後で、終わると中身ごと削除します。`cleanup = NEVER` なら削除せず、`ON_SUCCESS` ならそのテストやクラスで失敗も中断もなかったときだけ削除します。`factory` は JUnit の `TempDirFactory.Standard`、またはプログラムの `TempDirFactory` です。後者はディレクトリごとに 1 つ作り、フィールドかパラメータ (`AnnotatedElementContext`) と、テストかクラスの `ExtensionContext` を与え、ディレクトリを削除した (または残した) 後で閉じます。例外を投げたものやディレクトリを作らなかったものは、JUnit と同じ文言でテストのエラーになり、閉じません |
| `@DisplayName` | テストに付けたものは、失敗したときにテスト名の後ろに書かれます。テストやクラスに付けたものは `TestInfo` の表示名になります。JUnit と同じく前後の空白を除き、改行は `<CR>` か `<LF>`、ほかの制御文字は U+FFFD と表示します |
| `@ExtendWith` | クラス、インタフェース、テストメソッド、アノテーション型に付けます。プログラムとライブラリの[エクステンション](#extensions)と、AssertJ の `SoftAssertionsExtension` を扱います。後者は、クラスに付けるとそのクラス、その下位クラス、その `@Nested` クラスの各テストに、テストメソッドに付けるとそのテストに[ソフトアサーション](#soft-assertions)を与えます |

同じソースを複数回書いたときは、JUnit と同じ順で行を与えます。同じ種類のソースをまとめて、
そのうち最初のものを書いた位置で使います。`Named` の引数は、その中身を渡します。

プログラムのアノテーション型に付けた JUnit のアノテーション (合成アノテーション) は、JUnit と
同じく、その型を付けた宣言にあるものとして、何段重なっていても見つけます。繰り返せない
アノテーションは、宣言に直接書いたもの、なければ宣言に書いたアノテーションを書いた順にたどって
最初に見つかったものです。タグとソースは、その順で見つかるものすべてです。ソースは種類ごとに
まとめ、種類は最初に見つかった位置で使います。一度たどったアノテーション型からは何も見つけず、
プログラムのアノテーションを繰り返して書いたもの (コンテナに入ります) に付いたものは、JUnit と
同じく `@Test` や `@DisplayName` としては見つかりません。

プロバイダやファクトリに与える `ExtensionContext` は JUnit と同じ値を返します。テスト、テンプレートの
各回、またはクラスの表示名と一意な ID、そのクラス・メソッド・要素・タグ・ライフサイクル・
インスタンス、囲むクラス、エンジンまでの上位のコンテキストです。設定パラメータと実行時の例外は
ありません。`getStore`、`publishReportEntry`、`publishFile`、`publishDirectory`、
`getExecutableInvoker`、`getTestInstances` は、[エクステンション](#extensions)を実行するクラスの
ものを除き、メソッド名を示す `UnsupportedOperationException` を投げます。

アサーションとアサンプションをはじめ JUnit Jupiter の API は、ソースからコンパイルした JUnit
自身のものです。そのため、失敗したアサーションはそのバージョンの JUnit と同じメッセージを
出します。JUnit Jupiter 6.0.3 のうち、テストが呼んだ箇所でサブセットが拒否するのは
`assertTimeoutPreemptively` (スレッドのスタックを読みます) です。

クラスは、プログラムの上位クラスと実装するインタフェースのテストを継承します (インタフェースの
default メソッドと、static の `@BeforeAll`・`@AfterAll`)。アノテーションなしでオーバーライド
したメソッドはテストではありません。`@TestInstance` と `@TestMethodOrder` は、クラス、その
インタフェース、上位クラスの順に探し、`@Nested` クラスは囲むクラスの順序付けを引き継ぎます。
順序付けがなければクラスのテストは宣言順に実行されます。JUnit は独自の順序で実行します。
プログラム自身の順序付けは、クラスを実行するときにそのクラスのテストを並べます。JUnit は
最初のテストより前にすべてのクラスを並べます。順序付けがリストから外したテストも、ほかの
テストの後で実行されます。実行に構成パラメータはないので、ランダムな順序を再現するシードは
指定できません。

## エクステンション

`@ExtendWith` が挙げるエクステンションは、プログラムのものもライブラリのもの (Spring の
`SpringExtension` など) も、JUnit と同じ時点で作り、同じ時点で呼び出します。登録の順は、上位
クラスとインタフェースのものがクラス自身のものより先、囲むクラスのものが `@Nested` クラスの
ものより先、テストメソッドのものが最後で、同じ型は 1 回だけ登録します。

| インタフェース | 呼び出す時点 |
| --- | --- |
| `ExecutionCondition` | クラス、各テスト、テンプレートの各回の前。無効とされたものはスキップとして数えます |
| `BeforeAllCallback`、`AfterAllCallback` | `@BeforeAll` メソッドの前と `@AfterAll` メソッドの後 |
| `TestInstancePreConstructCallback`、`TestInstancePostProcessor`、`TestInstancePreDestroyCallback` | インスタンスを作る前と作った後、使い終わったとき |
| `ParameterResolver` | コンストラクタ、テスト、テストの前後に実行するメソッドの各パラメータ。パラメータ化テストの行が与えるものは除きます |
| `BeforeEachCallback`、`AfterEachCallback` | `@BeforeEach` メソッドの前と `@AfterEach` メソッドの後 |
| `BeforeTestExecutionCallback`、`AfterTestExecutionCallback` | テストの直前と直後 |
| `TestExecutionExceptionHandler`、`LifecycleMethodExecutionExceptionHandler` | テストや、その前後に実行するメソッドが例外を投げたとき |
| `TestWatcher` | 各テストの結果が決まったとき |

どれかが例外を投げた後に何を実行するか、テストがどの例外で終わるか、実行そのものが作る例外の
文言は、JUnit と同じです。エクステンションに渡す `ExtensionContext` は、ストア (テスト、クラス、
実行全体の終わりに、保持しているものを閉じます)、テストのインスタンス、`ExecutableInvoker` を
返します。`publishReportEntry` は何も書かず、`publishFile` と `publishDirectory` は
`UnsupportedOperationException` を投げます。

エクステンションのすることの一部でも実行できないときは、ファイルをコンパイルするときに拒否
します。JUnit のほかのインタフェース (`InvocationInterceptor`、`TestInstanceFactory`、
`TestTemplateInvocationContextProvider`) を実装するもの、インスタンスを作れないもの (抽象クラス、
内部クラス、パラメータのないコンストラクタを持たないクラス)、フィールドで登録するもの
(`@RegisterExtension`)、フィールド、パラメータ、テストでないメソッドに付けた `@ExtendWith`、
`TestReporter` のパラメータです。

JUnit との違いは次のとおりです。ほかのエクステンションもあるクラスのソフトアサーションは、テストの
直後、すべての `AfterTestExecutionCallback` より前に検査します。`ExtensionContextException` には
原因がありません。例外を投げた `TestWatcher` と、ストアが閉じるものについての警告は、それぞれ
1 行です。実行全体にわたって保持するもの (ルートのコンテキストのストアに入れたもの) を閉じられ
なかったときは、その例外で実行が終わります。

## Mockito

Mockito も JUnit Jupiter と同じくプログラムの依存で、ソースからコンパイルします。
`--java-source-dep org.mockito:mockito-junit-jupiter:VERSION` を付けると (`MockitoExtension` を
使わないファイルなら `mockito-core` で足ります)、スタブ、検証、引数マッチャ、キャプター、厳密な
スタブ、メッセージのどれもそのバージョンの Mockito のものになります。

```console
$ cat src/test/java/shop/CheckoutTest.java
package shop;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class CheckoutTest {

    @Mock
    Prices prices;

    @InjectMocks
    Checkout checkout;

    @Test
    void theTotalIsMadeOfThePrices() {
        given(this.prices.of("tea")).willReturn(450);
        assertThat(this.checkout.total("tea", 2)).isEqualTo(900);
        verify(this.prices).of("cup");
    }

}
$ rontolisp test --java-source-path src/main/java \
    --java-source-dep org.junit.jupiter:junit-jupiter-params:6.0.3 \
    --java-source-dep org.mockito:mockito-junit-jupiter:5.24.0 src/test/java/shop/CheckoutTest.java
Running shop.CheckoutTest
Tests run: 1, Failures: 1, Errors: 0, Skipped: 0 <<< FAILURE! -- in shop.CheckoutTest
shop.CheckoutTest.theTotalIsMadeOfThePrices <<< FAILURE!

Wanted but not invoked:
prices.of("cup");
-> at shop.CheckoutTest.theTotalIsMadeOfThePrices(CheckoutTest.java:26)

However, there was exactly 1 interaction with this mock:
prices.of("tea");
-> at shop.Checkout.total(Checkout.java:12)


	at shop.CheckoutTest.theTotalIsMadeOfThePrices(CheckoutTest.java:26)

Results:

Tests run: 1, Failures: 1, Errors: 0, Skipped: 0
```

JDK では、Mockito がテストの実行中にモックのクラスを作ります。コンパイルしたプログラムには
それができないので、テストをコンパイルするときに、モックを求めている箇所を探して、その型ごとに
モックのクラスを作っておきます。探すのは、`@Mock`、`@Spy`、`@MockitoBean`、`@MockitoSpyBean` を
付けたフィールドとパラメータの型、これらのアノテーションが示す型 (`types = Repo.class`)、
`mock(Repo.class)` や `spy(Repo.class)` に渡す型 (自分の `Class<T>` パラメータをそのまま渡す
メソッドがあれば、その呼び出しに渡す型も)、`mock()` を代入する変数の型、`spy` に渡す
オブジェクトのクラスです。`mockStatic` と `mockConstruction` の対象も同じように探し、
`@Mock MockedStatic<Prices>` のフィールドなら型引数を見ます。テストやビルドに書き足すものは
ありません。

| | |
| --- | --- |
| モックにできるもの | インタフェース、抽象クラス、具象クラス (いずれも JDK のものを含む)、`final` のクラスとメソッド、レコード。`native` メソッドを持つクラス (モックに対するその呼び出しは Mockito のハンドラが答えます: `Scanner`、`DateTimeFormatter` とそのビルダー、`Field`、`Method`、`Constructor`、`ClassLoader`)。クラスとインタフェースの static メソッド (`mockStatic`)。クラスのコンストラクタで作るオブジェクト (`mockConstruction`)。内部クラスのものも含み、その context の引数とコンストラクタのパラメータには、JDK と同じく外側のインスタンスが最初に並びます |
| 実行した時点で、名前を挙げた `UnsupportedOperationException` になるもの | `extraInterfaces` を付けたモック、enum、ローカルクラスと匿名クラス、実行するまで決まらない型。ローカルクラスの `mockStatic`、ローカルクラスの `mockConstruction`、`String`、`StringBuilder`、`Math`、ラッパークラスの `mockStatic` と `mockConstruction`。シールされたインタフェースと抽象クラスは、JDK でも Mockito が拒否します (JDK では `MethodHandle` がそれに当たります) |

JDK との違いは次のとおりです。

- 具象クラスのモック (`mock`、`spy`、コンストラクタで作ったもの、コピー、`mockConstruction` が
  作ったもの) の `getClass()` は、JDK と同じくモックの対象のクラスを返します。`spy` の場合は
  オブジェクトのクラスです。インタフェースや抽象クラスのモックの `getClass()` は、モックのために
  作ったクラス (`Repo$MockitoMock$0`) を返します。JDK が作るクラスは、名前の末尾が毎回変わります。
- クラスのモックや static メソッドのモックに対する `verify` が失敗したとき、
  `Wanted but not invoked:` や `Never wanted here:` の下の `-> at` は、インタフェースのモックと
  同じく `verify` の行を示します。JDK では、元のクラスのそのメソッドの最初の行を示します。
- JDK のクラスを `mockStatic` でモックにしている間に、その static メソッドを本来の実装で
  実行すると、JDK の実装とは別の static メソッドを呼ぶことがあります。JDK の
  `ZonedDateTime.parse` は、モックになった `ZonedDateTime.from` の値を返します。

## Spring Boot のテスト

Spring Boot アプリケーションのテストは、書かれたまま実行できます。Spring の TestContext
フレームワークは、アプリケーションと同じく sources jar からコンパイルします。

| テスト | |
| --- | --- |
| `@SpringBootTest(webEnvironment = RANDOM_PORT)` | `RestTestClient` (`@AutoConfigureRestTestClient`) か `TestRestTemplate` でサーバーにリクエストを送ります。WebAssembly ではプログラムの中で届けます ([上](#on-the-four-backends)) |
| `@SpringBootTest` (モック環境) | `MockMvc` (`@AutoConfigureMockMvc`)、`MockMvcTester`、`RestTestClient` を使えます。`jsonPath` や `content().json(..)` による検証もできます |
| `@SpringBootTest(webEnvironment = NONE)` | Bean を直接呼び出します |
| `@WebMvcTest` | コントローラだけのコンテキストです。使えるものはモック環境と同じです |
| `@JsonTest`、`@RestClientTest` | `JacksonTester` と、クライアントがリクエストを送るサーバーの代わりの `MockRestServiceServer` を使えます |
| `@SpringJUnitConfig` | Spring だけのコンテキストです |
| `@TestBean` | コンテキストの Bean を、テストが作るものに置き換えます |
| `@MockitoBean`、`@MockitoSpyBean` | コンテキストの Bean を、モックまたはその Bean のスパイに置き換えます ([Mockito](#mockito)) |

`@Nested` クラス、コンストラクタの `@Autowired`、`@LocalServerPort`、`@TestConfiguration`、
`@Import`、`@ActiveProfiles`、`@TestPropertySource`、`@DynamicPropertySource`、
`@DirtiesContext`、`@RecordApplicationEvents`、`OutputCaptureExtension` は JDK と同じように
動きます。`MockMvcTester` にはサブセットの AssertJ では足りないので、それを使うテストの実行では
プロジェクト自身の AssertJ を読みます。

コンパイルしたプログラムは、クラスパスをスキャンできず、クラスも作れません。そのため
コンテキストには、ネイティブイメージのテストと同じく、Spring の AOT エンジンがテストクラスから
生成したものを使います。Maven プラグインの
[`test`](../compiling/maven-plugin.md#junit-jupiter-tests-srctestjava) ゴールは、エンジンを自分で
実行します。コマンドラインでは、`spring-boot-maven-plugin` の `process-test-aot` でエンジンを
実行し、`target/test-classes` と生成されたソース (`target/spring-aot/test/sources`) をソースパスの
先頭に置きます。`@RecordApplicationEvents` のテストが受け取る `ApplicationEvents` はプロキシで、
プラグインのゴールはこれを登録しますが、`process-test-aot` は登録しません。その場合は
プログラムの `RuntimeHintsRegistrar` で登録します。

[`examples/java/spring-boot-test`](https://github.com/making/rontolisp/tree/develop/examples/java/spring-boot-test)
は、このようなテストを持つプロジェクトです。テストの実行では、Spring もアプリケーションと一緒に
コンパイルします。プラグインのゴールは、可能なら rontolisp のネイティブバイナリを使います
([テスト](../compiling/maven-plugin.md#tests))。その場合、インタプリタでの実行は 2 分ほどです。
コンポーネントのコンパイルには 3 分ほどと 3 GB のメモリが必要で、できたコンポーネントの実行は
30 秒ほどです。JVM では 4 GB のメモリが必要で、プロセッサの少ないマシンでは最大で 2 倍ほどの
時間がかかります。

## AssertJ のうちあるもの

`org.assertj.core.api.Assertions` には、下の表の種類の `assertThat`、`assertThatThrownBy`、
`assertThatCode`、`assertThatExceptionOfType` (と `assertThatIllegalArgumentException`、
`assertThatIllegalStateException`、`assertThatNullPointerException`、
`assertThatIOException`)、`assertThatNoException`、`catchThrowable`、`fail`、`entry`、
`tuple`、許容差の `within`、`offset`、`withPrecision`、`byLessThan` (`double`、`float`、
`int`、`long`)、`asInstanceOf` に渡す `InstanceOfAssertFactories` のファクトリ (下の表の種類
ごとのものと `type`、`list`、`iterable`、`map`、`optional`、`throwable`、`array`、
`comparable`、`future`、`completableFuture`) があります。

| `assertThat` の対象 | 検査 |
| --- | --- |
| 任意の値 | `isEqualTo` (配列どうしは要素で比較)、`isNotEqualTo`、`isNull`、`isNotNull`、`isSameAs`、`isNotSameAs`、`isInstanceOf`、`isNotInstanceOf`、`isExactlyInstanceOf`、`isInstanceOfSatisfying`、`isIn`、`isNotIn` (値の並びか `Iterable`)、`hasToString`、`doesNotHaveToString`、`matches`、`satisfies` (渡した要件をすべて実行し、失敗をまとめて投げます)、`asInstanceOf`、および `as`、`describedAs`、`withFailMessage`、`overridingErrorMessage` |
| オブジェクト | 関数を取る `extracting` とプロパティかフィールドの名前を取る `extracting` (複数の名前ならリスト)、`hasFieldOrProperty`、`hasFieldOrPropertyWithValue`、`usingRecursiveComparison` (`Map`、`Iterable`、オブジェクトの配列、`Optional` にもあります) とその `isEqualTo`、`isNotEqualTo`、`ignoringFields`、`comparingOnlyFields`、`ignoringActualNullFields`、`ignoringExpectedNullFields`、`ignoringCollectionOrder`、`withStrictTypeChecking` |
| プログラムの `Comparable` (列挙型を含む) | `isGreaterThan`、`isGreaterThanOrEqualTo`、`isLessThan`、`isLessThanOrEqualTo`、`isBetween`、`isStrictlyBetween`、`isEqualByComparingTo`、`isNotEqualByComparingTo` |
| `String` とほかの `CharSequence` | `isEmpty`、`isNotEmpty`、`isNullOrEmpty`、`isBlank`、`isNotBlank`、`hasSize` とその 4 つの比較、`contains`、`doesNotContain`、`containsIgnoringCase`、`containsSubsequence`、`startsWith`、`doesNotStartWith`、`endsWith`、`doesNotEndWith`、`isEqualToIgnoringCase`、`matches`、`doesNotMatch` |
| `int`、`long`、`float`、`double` とそのボックス | `isZero`、`isNotZero`、`isOne`、`isPositive`、`isNegative`、`isNotNegative`、`isNotPositive`、`isGreaterThan`、`isGreaterThanOrEqualTo`、`isLessThan`、`isLessThanOrEqualTo`、`isBetween`、`isStrictlyBetween`、`isEqualByComparingTo`、`isCloseTo`、`isNotCloseTo`。`double` と `float` には許容差を取る `isEqualTo`。`double` には `isNaN`、`isNotNaN` |
| `char`、`boolean` | `isGreaterThan`、`isLessThan`。`isTrue`、`isFalse` |
| `Iterable`、`List`、`Stream` | `isEmpty`、`isNotEmpty`、`isNullOrEmpty`、`hasSize` とその 4 つの比較、`contains`、`containsAll`、`doesNotContain`、`containsExactly`、`containsExactlyElementsOf`、`containsExactlyInAnyOrder`、`containsExactlyInAnyOrderElementsOf`、`containsOnly`、`containsSequence`、`containsSubsequence`、`anyMatch`、`allMatch`、`noneMatch`、`allSatisfy`、`anySatisfy`、`extracting` (名前を取るものは要素ごとに `Tuple`)、`map`、述語か名前と値を取る `filteredOn`、`first`、`last`、`element`、`singleElement` |
| オブジェクトの配列と、`byte`、`int`、`long`、`char`、`double` の配列 | `isEmpty`、`isNotEmpty`、`isNullOrEmpty`、`hasSize`、`contains`、`doesNotContain`、`containsExactly`、`containsExactlyInAnyOrder`。オブジェクトの配列には `containsOnly`、プリミティブ型の配列には `startsWith` |
| `Map` | `isEmpty`、`isNotEmpty`、`isNullOrEmpty`、`hasSize`、`containsKey`、`containsKeys`、`doesNotContainKey`、`doesNotContainKeys`、`containsValue`、`doesNotContainValue`、`containsEntry`、`doesNotContainEntry`、`contains`、`containsAllEntriesOf`、`containsOnly`、`containsOnlyKeys`、`containsExactly` |
| `Optional` | `isPresent`、`isNotEmpty`、`isEmpty`、`isNotPresent`、`contains`、`hasValue`、`hasValueSatisfying`、`get` |
| `Class` | `isInterface`、`isNotInterface`、`isAnnotation`、`isNotAnnotation`、`isRecord`、`isNotRecord`、`isAbstract`、`isFinal`、`isNotFinal`、`isPublic`、`isProtected`、`isPrivate`、`isPackagePrivate`、`isStatic`、`isNotStatic`、`isAssignableFrom`、`isAssignableTo`、`hasSuperclass`、`hasNoSuperclass`、`isPrimitive`、`isNotPrimitive`、`hasPackage` |
| `Path` | `exists`、`doesNotExist`、`isRegularFile`、`isDirectory`、`isAbsolute`、`isRelative`、`hasFileName`、`hasExtension`、`hasNoExtension`、`hasContent`、`hasBinaryContent`、`hasSize`、`isEmptyFile`、`isNotEmptyFile`、`isEmptyDirectory`、`isNotEmptyDirectory`、`content`、`binaryContent`、および `Comparable` の検査 |
| `File` | `exists`、`doesNotExist`、`isFile`、`isDirectory`、`isAbsolute`、`isRelative`、`canRead`、`hasName`、`hasFileName`、`hasParent`、`hasNoParent`、`hasExtension`、`hasNoExtension`、`hasContent`、`hasBinaryContent`、`hasSize`、`isEmpty`、`isNotEmpty`、`isEmptyDirectory`、`isNotEmptyDirectory`、`content`、`binaryContent` |
| `LocalDate`、`LocalDateTime`、`LocalTime`、`Instant` | `isBefore`、`isBeforeOrEqualTo`、`isAfter`、`isAfterOrEqualTo`、`isBetween`、`isStrictlyBetween`、そのクラスが解析する文字列を取る `isEqualTo`、`isNotEqualTo`、`isIn`、`isNotIn`、各フィールドの検査 (`hasYear`、`hasMonth`、`hasMonthValue`、`hasDayOfMonth`、`hasHour`、`hasMinute`、`hasSecond`、`hasNano`) |
| `Duration` | `isZero`、`isPositive`、`isNegative`、`hasNanos`、`hasMillis`、`hasSeconds`、`hasMinutes`、`hasHours`、`hasDays`、`isCloseTo`、および `Comparable` の検査 |
| `Future`、`CompletableFuture` | `isDone`、`isNotDone`、`isCancelled`、`isNotCancelled`、`succeedsWithin`。`CompletableFuture` には `isCompleted`、`isNotCompleted`、`isCompletedWithValue`、`isCompletedWithValueMatching`、`isCompletedExceptionally`、`isNotCompletedExceptionally`、`hasFailed` |
| `Throwable` | `hasMessage`、`hasMessageContaining`、`hasMessageNotContaining`、`hasMessageStartingWith`、`hasMessageEndingWith`、`hasMessageMatching`、`hasNoCause`、`hasCauseInstanceOf`、`hasRootCauseInstanceOf`、`hasRootCauseMessage`、`cause`、`rootCause`、`doesNotThrowAnyException`。`isThrownBy` の後では、同じ検査を `withMessage` .. `withRootCauseInstanceOf`、`havingCause`、`havingRootCause` の名前で使えます |

失敗した検査は AssertJ と同じ文言を出し、JUnit と併用したときに AssertJ が投げるのと同じ
クラスを投げます (2 つの値を比べる検査は `AssertionFailedError`、それ以外は
`AssertionError`)。AssertJ がスタックトレースのフレームや JDK 内部のクラス名を足す箇所では、
メッセージにそれらが入りません。

プロパティは AssertJ と同じ順で読みます。ゲッター (`getName`、なければ `isName`) を使い、
なければクラスかその上位クラスのフィールドを読みます。再帰比較はプログラムのクラスのフィールドを
たどり、JDK の型は `equals` で比べ (`double` と `float` は AssertJ の精度の範囲で)、
コレクション・配列・マップ・`Optional` は中身で比べます。プログラムがメンバーを保持しない
ライブラリのクラスをフィールドごとに比べようとすると拒否します。

## ソフトアサーション

`SoftAssertions`、`AutoCloseableSoftAssertions`、`SoftAssertions.assertSoftly`、これらの `then..` 版である
`BDDSoftAssertions`、`AutoCloseableBDDSoftAssertions`、`BDDSoftAssertions.thenSoftly`、クラスを受け取る
`SoftAssertionsProvider.assertSoftly(Class, ..)` は、
`Assertions` なら最初の失敗で投げるところを、失敗を集めて先へ進みます。

```console
$ cat src/test/java/shop/TotalsTest.java
package shop;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

class TotalsTest {

    @Test
    void everyCheckRuns() {
        SoftAssertions softly = new SoftAssertions();
        softly.assertThat(1200 + 2 * 450).isEqualTo(2000);
        softly.assertThat("cup").startsWith("t").endsWith("p").hasSize(4);
        softly.assertAll();
    }

}
$ rontolisp test --java-source-dep org.junit.jupiter:junit-jupiter-api:6.0.3 src/test/java/shop/TotalsTest.java
Running shop.TotalsTest
Tests run: 1, Failures: 1, Errors: 0, Skipped: 0 <<< FAILURE! -- in shop.TotalsTest
shop.TotalsTest.everyCheckRuns <<< FAILURE!

Multiple Failures (3 failures)
-- failure 1 --
expected: 2000
 but was: 2100
at TotalsTest.everyCheckRuns(TotalsTest.java:11)
-- failure 2 --
Expecting actual:
  "cup"
to start with:
  "t"
at TotalsTest.everyCheckRuns(TotalsTest.java:12)
-- failure 3 --
Expected size: 4 but was: 3 in:
"cup"
at TotalsTest.everyCheckRuns(TotalsTest.java:12)
	at shop.TotalsTest.everyCheckRuns(TotalsTest.java:13)

Results:

Tests run: 1, Failures: 1, Errors: 0, Skipped: 0
```

プロバイダには、上の表の種類の `assertThat`、`assertThatThrownBy`、`assertThatCode`、
`assertThatObject`、`assertThatExceptionOfType` と例外の種類ごとの同種のメソッド、`fail`、
`shouldHaveThrown`、`failBecauseExceptionWasNotThrown`、`check`、`assertAlso`、
`collectAssertionError`、`errorsCollected`、`assertionErrorsCollected`、`wasSuccess`、
`succeeded`、`setAfterAssertionErrorCollected`、`addAfterAssertionErrorCollected`、
`setDelegate`、`getDelegate`、`proxy`、`assertAll` があります。`assertAll` は、集めた失敗を
AssertJ の `AssertJMultipleFailuresError` (`MultipleFailuresError` の下位クラス) にまとめて
投げます。次の点は AssertJ と同じです。

- 失敗した検査は失敗をプロバイダに渡し、メソッドチェーンは先へ進みます。検査が別の検査を
  呼んだ場合、呼ばれた側は呼んだ側の一部です。アサーションクラスが AssertJ のものでも
  プログラムのものでも同じです。
- `softly.proxy(PersonAssert.class, Person.class, person)` は、プログラムのアサーション
  クラスを、値を受け取るコンストラクタで作り、ソフトにします。`private` でも `final` でも
  ないメソッドが検査になります。失敗した検査は、戻り値の型に合えばアサーション自身を、
  合わなければ `null`、`0`、`false` を返します。
- アサーションが返す別のアサーション (`extracting`、`asInstanceOf`、`first`、`cause`、
  `usingRecursiveComparison` など) もソフトで、説明は元のアサーションのものを引き継ぎます。
  プログラムのアサーションクラスのメソッドが返すアサーションはソフトになりません。
- `AssertionError` でない例外はそのまま投げます。
- 集めた各失敗のメッセージは、その失敗が作られた位置を示す行で終わります
  (`at TotalsTest.everyCheckRuns(TotalsTest.java:11)`。クラスはパッケージを除いたバイナリ名で、
  ファイル名はクラス名から作ります)。メッセージが改行で終わる場合は、その改行の代わりに
  この行が入ります。`errorsCollected` は、この行を足した各失敗のコピーを原因付きで返し、
  呼ぶたびに新しいコピーを作ります。`setAfterAssertionErrorCollected` に渡される失敗には
  この行がありません。要件のグループ (`satisfies`) の失敗も、そのメッセージの中で同じく
  この行で終わります。

テストクラスに `@ExtendWith(SoftAssertionsExtension.class)` を付けると、各テストに
ソフトアサーションを与えます。対象は、型がプロバイダのクラス (`SoftAssertions`、
`AutoCloseableSoftAssertions`、`BDDSoftAssertions`、`AutoCloseableBDDSoftAssertions`、それらの下位にある
プログラムのクラス) であるテストメソッドの
パラメータと、`@InjectSoftAssertions` を付けたインスタンスフィールドです。どれも失敗を
そのテストの 1 つのコレクタに渡します。テストメソッドに付けた場合は、そのテストだけに、パラメータと
そのクラスのフィールドを与えます。テストが例外を投げずに終わると、`@AfterEach` の前に、
集めた失敗をまとめて投げます。

サブセットの AssertJ の一部が答える場合、次の点が AssertJ と違います。

- この行が示すのは、テスト自身のソースツリーのうち最も内側のフレームです。AssertJ は、
  AssertJ と JDK の外にある最初のフレームを示すので、検査をメインコードが呼んだ場合は
  メインコードの位置になります。行が付くのは `AssertionError` と `AssertionFailedError`
  だけです。AssertJ は、メッセージと原因を受け取る public コンストラクタを持つプログラムの
  クラスにも、コピーを作って行を付けます。メッセージのない失敗には行を付けません。AssertJ の
  `errorsCollected` はこの場合 `NullPointerException` を投げます。`rontolisp test` の外で
  実行するプログラムは行を書きません。
- 別のアサーションを返すメソッドが失敗すると (別の型の値への `asInstanceOf`、原因のない例外の
  `cause`、`null` への `extracting`)、失敗をそのまま投げます。AssertJ も多くの場合そうしますが、
  `extracting`、`map`、`Optional` の `get` では失敗を集めたうえで別の例外を投げます。`first`、
  `last`、`element`、`singleElement` は、AssertJ と同じく失敗を集めて `null` を返します。
- ソフトアサーションの検査は、それを作ったスレッドで行ってください。2 つのスレッドが同時に
  行う検査は区別しません。

プログラム自身の AssertJ を読む場合 (`--assertj-from-source-path`、またはサブセットの一部
では足りない実行)、ソフトアサーションは AssertJ 自身のもので、失敗も AssertJ のものとして
読まれます。残る違いは、上のスレッドの制限だけです。

## ないもの

JUnit のアノテーションのうちテストの実行が扱わないもの、扱うアノテーションの要素のうち読まない
もの、AssertJ のクラスや検査のうちサブセットにもソースパスにもないものは、ファイルを
コンパイルするときに名前を挙げて拒否します。黙って飛ばすことはありません。

```console
$ rontolisp test --java-source-dep org.junit.jupiter:junit-jupiter-api:6.0.3 \
    src/test/java/shop/PrinterTest.java
error: src/test/java/shop/PrinterTest.java:13:5: the annotation org.junit.jupiter.api.condition.EnabledOnOs is not supported by the experimental Java subset yet
```

ないものの例は次のとおりです。条件 (`@EnabledOnOs`、`@EnabledIf`)、`@TestTemplate`、
実行が呼び出さない[エクステンション](#extensions)、テストの前後に実行するメソッドや
コンストラクタに与える
ソフトアサーション、`static` や `final` の `@InjectSoftAssertions` フィールド、
別スレッドで実行する `@Timeout` (`threadMode = SEPARATE_THREAD`)、
実行がインスタンスを作れない `ArgumentsProvider` や
`TempDirFactory` (抽象クラス、内部クラス、パラメータのないコンストラクタを持たないクラス)、
アノテーション型を明示しない `AnnotationConsumer`、パラメータ化テストの `name` の書式型 (`{0,number}`)、`Class` のパラメータに与える文字列、`@TempDir`
でも `TestInfo` でもエクステンションのソフトアサーションでもない `@Test` メソッドや
`@TestFactory` メソッドのパラメータ (ほかのエクステンションのないクラスで)、戻り値の型が
`DynamicNode` を示さない `@TestFactory` メソッド (`Object`、型引数のない `Stream`)、型が JUnit のもの (`ArgumentsAccessor`) か、
JUnit が与えるパラメータの後ろで行が与えるパラメータ化テストのパラメータ、繰り返しでないテストの
前後で与える `RepetitionInfo`。AssertJ では、上の表にない検査 (`Path` の
`hasParent`、再帰比較の独自のコンパレータとイントロスペクション戦略、`ZonedDateTime`・`URI`・
`BigDecimal` に固有の検査。これらの値は `Comparable` として扱います)。テストクラスのコンストラクタは 1 つで、
パラメータは `TestInfo`、`@TempDir` のディレクトリ、エクステンションが解決するものにできます。テストクラスの中の `static` クラスは、ファイル直下のクラスとして
書いたときだけ実行されます。アノテーションの文字列を含む JUnit のメッセージ (読めない CSV、
不明な `encoding`) は要素を宣言順に書きます。JDK は独自の順で書きます。

`rontolisp format` は `.java` ファイルを拒否します。このコマンドが整形するのは S 式です。
