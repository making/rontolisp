# Maven プラグイン（rontolisp-maven-plugin）

`rontolisp-maven-plugin` は、Maven プロジェクトの Lisp と Java を rontolisp でビルドします。
`src/main/lisp` を Java のクラスと同じプロジェクトの jar にコンパイルし、`src/main/java` の
プログラムを WebAssembly にコンパイルし、プロジェクトのテストを rontolisp が作るプログラムで
実行します。Lisp のプロジェクトにも Java のプロジェクトにも同じプラグインを使います。対象の
ソースツリーがないプロジェクトでは、ゴールは何もしません。

## ゴール

| ゴール | 既定のフェーズ | すること |
| --- | --- | --- |
| `compile` | `process-sources` | `src/main/lisp` を `target/classes` にコンパイルします。`rontolisp:jvm-export` を宣言するファイルがそれぞれクラスになります |
| `testCompile` | `process-test-sources` | 同じことを `src/test/lisp` から `target/test-classes` へ行います |
| `test` | `test` | `src/test/lisp` の rove スイートを `rontolisp test` で実行します。そのツリーがなければ `src/test/java` の JUnit Jupiter のテストを実行します |
| `process-aot` | `prepare-package` | メインクラスに Spring Framework の AOT エンジンを実行します。その出力を `wasm` がプログラムと一緒にコンパイルします |
| `wasm` | `package` | `src/main/java` のプログラムを `.wasm` モジュール、WASI 0.3 コンポーネント、ネイティブ実行ファイルのいずれかにコンパイルします |

どのゴールも `-Drontolisp.skip=true` で止まります。ゴールのプレフィックスは `rontolisp` です
（プラグインを宣言したプロジェクトで `mvn rontolisp:wasm`）。

## 準備

プラグインには Java 25 と Maven 3.9.9 以降が必要です。バージョンは、組み込んでいる rontolisp
のバージョンと同じです。以下の pom では
[Maven Central](https://central.sonatype.com/artifact/am.ik.rontolisp/rontolisp-maven-plugin)
にある最新のリリース `{{rontolisp-release}}` を指定しています。

バージョン `0.1.0-SNAPSHOT` は `develop` ブランチの内容です。Central のスナップショット
リポジトリにあるので、これを指定する pom では、そのリポジトリをプラグインリポジトリとして
宣言します。

```xml
<pluginRepositories>
	<pluginRepository>
		<id>central-snapshots</id>
		<url>https://central.sonatype.com/repository/maven-snapshots/</url>
		<releases>
			<enabled>false</enabled>
		</releases>
		<snapshots>
			<enabled>true</enabled>
		</snapshots>
	</pluginRepository>
</pluginRepositories>
```

チェックアウトからビルドしたプラグイン（`./mvnw install -DskipTests` の後に
`./mvnw -f rontolisp-maven-plugin/pom.xml install -DskipTests`）は、プラグインリポジトリなしで
ローカルリポジトリから見つかります。

## Lisp のプロジェクト

Lisp のカーネル、それを呼ぶ Java、rove のテストを 1 つの jar にビルドします。

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
		 xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
		 xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
	<modelVersion>4.0.0</modelVersion>

	<groupId>com.example</groupId>
	<artifactId>kernels</artifactId>
	<version>1.0.0-SNAPSHOT</version>

	<properties>
		<maven.compiler.release>25</maven.compiler.release>
		<project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
		<rontolisp.version>{{rontolisp-release}}</rontolisp.version>
	</properties>

	<build>
		<plugins>
			<plugin>
				<groupId>am.ik.rontolisp</groupId>
				<artifactId>rontolisp-maven-plugin</artifactId>
				<version>${rontolisp.version}</version>
				<executions>
					<execution>
						<goals>
							<goal>compile</goal>
							<goal>test</goal>
						</goals>
					</execution>
				</executions>
			</plugin>
		</plugins>
	</build>
</project>
```

```console
;; src/main/lisp/com/example/Kernels.lisp: a class, com.example.Kernels
(load "scale.lisp")

(defun scaled-sum (a b)
  (scale-by 2.0 (+ a b)))

(rontolisp:jvm-export 'scaled-sum :params '(:float :float) :returns :float)

;; src/main/lisp/com/example/scale.lisp: no export, so no class
(defun scale-by (scale x)
  (* scale x))

;; src/test/lisp/com/example/scale-test.lisp: a rove suite
(defpackage #:scale-test
  (:use #:cl #:rove))
(in-package #:scale-test)

(load "../../../../main/lisp/com/example/scale.lisp")

(deftest scale-by-doubles
  (ok (= (scale-by 2 3) 6)))
```

```java
// src/main/java/app/App.java
package app;

import com.example.Kernels;

public class App {
	public static void main(String[] args) {
		System.out.println(Kernels.scaledSum(2.5, 3.5));
	}
}
```

```console
$ mvn package
...
[INFO] --- rontolisp:{{rontolisp-release}}:compile (default) @ kernels ---
[INFO] Compiling 2 Lisp sources of .../src/main/lisp
[INFO]   options: --optimize=default --no-main
[INFO]   compiling com/example/Kernels.lisp: 2.0 s
[INFO] Compiled 1 of 2 Lisp sources to .../target/classes in 2.0 s
[INFO] 1 Lisp source declare no (rontolisp:jvm-export ...) and stay Lisp
...
[INFO] --- rontolisp:{{rontolisp-release}}:test (default) @ kernels ---
[INFO] rontolisp test on the interpreter: src/test/lisp/com/example/scale-test.lisp
[INFO]   (the default; -Drontolisp.backends=component, wasm or jvm runs them compiled)
...
[INFO]   All 1 test passed.
[INFO]   reading and running the tests: 2.9 s
...
$ java -cp target/kernels-1.0.0-SNAPSHOT.jar app.App
12.0
```

**ソースセットは Lisp であって、エクスポートの寄せ集めではありません。** ファイルがクラスに
なるのは、`rontolisp:jvm-export` を 1 つ以上宣言したときだけです。これが Java の呼び出し側が
使うエントリポイントです（[JVM ライブラリのエクスポート](../guides/jvm-library.md)）。
`src/main/lisp` のそれ以外のファイルは普通の Lisp のままです。エクスポートするファイルが
`(load ...)` する補助コードや、インタプリタで実行するプログラムです。コンパイルされず、
エラーにもならず、クラス名の規則に従う必要もありません。

**エクスポートするファイルでは、`src/main/lisp` 以下のパスがクラス名になります。** `.java`
ファイルのパスと同じで、`src/main/lisp/com/example/Kernels.lisp` は `com.example.Kernels` に
なります。出力は通常の場所にある通常のクラスなので、`mvn install`、`mvn deploy`、jar を使う
Gradle のプロジェクト、IDE のどれにも追加の設定は要りません。

- `compile` は javac より前の `process-sources` で動きます。`src/main/java` は、このゴールが
  書き出すもの（カーネルのクラスと、`:float-vector` のエクスポートが返す
  `am.ik.rontolisp.runtime` のハンドル型）に対してコンパイルされるからです。Maven はフェーズの
  既定のバインディングを宣言したプラグインより先に実行するので、`compile` に結び付けた
  ゴールは javac の後になります。
- `testCompile` はその双子で、`process-test-sources` で `src/test/lisp` を
  `target/test-classes` にコンパイルし、`src/test/java` がそれに対してコンパイルされます
  （execution に `<goal>testCompile</goal>` を加えます）。
- `noMain` は、コマンドラインの `--no-main` と違って既定でオンです。ソースセットは
  ライブラリであり、エクスポートしないファイルが Lisp のまま残るのもこのためです。
  `<noMain>false</noMain>` にすると、すべてのファイルが `main` を持ってコンパイルされます。
  `rontolisp prog.lisp -o Prog.class` がプログラムをコンパイルするのと同じです。
- コンパイルエラーは、rontolisp の診断をそのまま持つビルド失敗になります。
  `file:line:column:` の接頭辞も含むので、IDE から該当箇所に移動できます。
- 古いソースがなければ何もコンパイルせず、1 つでもあればソースセット全体をコンパイルします。
  `(load "...")` はファイルを別のファイルに差し込むので、ファイルごとのタイムスタンプだけでは
  判断できません。

### war プロジェクト

`<servlet>true</servlet>` と `<packaging>war</packaging>` にすると、`compile` は
`src/main/lisp` から [Servlet war](../guides/http-handler.md#compiled-to-a-servlet-war) を
ビルドします。上の pom のプラグインの execution は次のようになります。

```xml
<execution>
	<goals>
		<goal>compile</goal>
	</goals>
	<configuration>
		<servlet>true</servlet>
	</configuration>
</execution>
```

```console
pom.xml                 <- <packaging>war</packaging>, a provided jakarta.servlet-api
src/main/lisp/App.lisp  <- the rontolisp:http-handler directive
```

```bash
mvn package     # target/<finalName>.war, deployable with no further configuration
```

- `maven-war-plugin` には設定が要りません。`target/classes` を `WEB-INF/classes` に
  コピーします。war に必要なもう 1 つのファイル、`jakarta.servlet.ServletContainerInitializer`
  のサービス宣言はこのゴールが書き出すので、`web.xml`、プログラム名、初期化パラメータの
  どれも設定しません。
- `jakarta.servlet-api` の依存（`provided`、6.0.0 以降）はプロジェクト自身のものです。
  rontolisp がコンパイルするものには同梱しません。
- servlet モードは `noMain` を無視します。`src/main/lisp` 以下のすべてのファイルを
  コンパイルし、各ファイルは自分の `rontolisp:http-handler` ディレクティブ（または
  [Clack](../guides/clack.md) のアプリケーションが使う `%http-server-start`）を持つ必要が
  あります。`-o app.war` と同じ要件です。共有するコードはハンドラが `(load ...)` するファイルに
  置き、`src/main/lisp` 以下の別の `.lisp` ファイルにはしません。
- `servlet` とパッケージングは互いに照合します。`<packaging>war</packaging>` のない
  `<servlet>true</servlet>`、またはその逆は、どちらが足りないかを示してビルドを失敗させます。
  すべてのリクエストに 404 を返す war はビルドしません。

## Java のプロジェクト

[Java 言語のサブセット](../java/index.md)のプログラムを、これまでどおり javac でコンパイルし、
`package` で WebAssembly にもコンパイルします。次の pom は
[`examples/java/hello-java`](https://github.com/making/rontolisp/tree/develop/examples/java/hello-java)
のスナップショットをリリースに置き換え、固定しているライフサイクルプラグインのバージョンと、
JDK でプログラムを実行する `exec-maven-plugin` を除いたものです。

```xml
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
		 xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
		 xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 http://maven.apache.org/xsd/maven-4.0.0.xsd">
	<modelVersion>4.0.0</modelVersion>

	<groupId>com.example</groupId>
	<artifactId>hello-java</artifactId>
	<version>1.0.0-SNAPSHOT</version>

	<properties>
		<maven.compiler.release>25</maven.compiler.release>
		<project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
		<rontolisp.version>{{rontolisp-release}}</rontolisp.version>
		<rontolisp.mainClass>Hello</rontolisp.mainClass>
	</properties>

	<build>
		<finalName>${project.artifactId}</finalName>
		<plugins>
			<plugin>
				<groupId>am.ik.rontolisp</groupId>
				<artifactId>rontolisp-maven-plugin</artifactId>
				<version>${rontolisp.version}</version>
				<executions>
					<execution>
						<goals>
							<goal>wasm</goal>
						</goals>
					</execution>
				</executions>
			</plugin>
		</plugins>
	</build>
</project>
```

```java
// src/main/java/Hello.java
void main() {
    IO.println("Hello World!");
}
```

```console
$ mvn package
$ wasmtime run target/hello-java.wasm
Hello World!
```

大きなプログラムのコンパイルには数分かかるので、ゴールは進行状況をログに出します。最初に、
有効なオプション、コンパイルを実行するもの（Maven を実行する JVM か、後述のネイティブ
バイナリ）、同じ出力の前回のコンパイルの所要時間を示します。続いて段階ごとに所要時間を示し、
長い段階では 15 秒ごとに経過時間も示します。次は Spring Boot アプリケーションの例です。

```console
[INFO] Compiling com.example.demo.DemoApplication to target/demo.wasm
[INFO]   options: --component --optimize=closed --java-parameters startupImage=config
[INFO]   compiler: rontolisp {{rontolisp-release}} (...) in this JVM, Java 25.0.5
[INFO]   the last compile took 3 min 51 s in the JVM
[INFO]   reading the Java source ...
[INFO]   still reading the Java source, 15 s so far
...
[INFO]   reading the Java source: 48.2 s
[INFO]   expanding macros ...
[INFO]   expanding macros: 6.4 s
...
[INFO] Compiled com.example.demo.DemoApplication to target/demo.wasm: 3,066,244 bytes (1,837,345 gzipped) in 3 min 42 s
```

デバッグログには、さらに次の内容が出ます。

- ソースパスと、すべての設定値
- コンパイルし直す理由（`com/example/demo/DemoApplication.java changed`）
- ネイティブバイナリを使う、または使わない理由と、バイナリを起動するコマンドライン
- 各段階で読んだ量と作った量（`8937 classes read, 40280 methods reached, in 2 passes`）

`-X` では Maven 自身のデバッグログも一緒に出ます。このプラグインの分だけを見るには
`-Dorg.slf4j.simpleLogger.log.am.ik.rontolisp.maven=debug` を使います。ほかのゴールも同じ形で
進行状況を出します。

出力ごとに execution を 1 つ書きます。次の 2 つで Preview 1 モジュールとコンポーネントを
ビルドします。

```xml
<executions>
	<execution>
		<id>preview1</id>
		<goals>
			<goal>wasm</goal>
		</goals>
	</execution>
	<execution>
		<id>component</id>
		<goals>
			<goal>wasm</goal>
		</goals>
		<configuration>
			<component>true</component>
			<outputFile>${project.build.directory}/${project.artifactId}-component.wasm</outputFile>
		</configuration>
	</execution>
</executions>
```

- ビルドの中で `wasm` の execution が 2 つ続くと、後の execution は前の execution と同時に、
  それぞれ別のスレッドでコンパイルされます。2 つの出力にかかる時間は長いほうのコンパイルの
  時間になり、メモリは両方の分を使います。出力は、1 つずつコンパイルした場合とバイト単位で
  同じです。同時にコンパイルするのは、Maven を実行する JVM のヒープの上限（`-Xmx`。既定では
  マシンのメモリの 4 分の 1）が 6 GiB 以上のときです。2 つともネイティブバイナリ（次項）で
  コンパイルする場合は、マシンのメモリが 12 GiB 以上のときです。`<concurrent>` に `true` か
  `false` を書くと、メモリの量にかかわらずそのとおりになります
  （`-Drontolisp.concurrent=false`）。一方が書き出すファイルを他方が書き出すか読む 2 つの
  execution は、1 つずつコンパイルします。同時にコンパイルしている間は、両方の段階が
  ログに出ます。各行の先頭には execution の id が付きます
  （`[component] expanding macros: 10.5 s`）。
- プラグインが持つ rontolisp と同じビルドのネイティブバイナリがそのプラットフォームにあれば、
  プラグインは各 execution を、Maven を実行する JVM の中ではなく、そのバイナリのプロセスで
  コンパイルします。出力はバイト単位で同じで、プロセッサ時間はおよそ半分になります。JVM での
  コンパイルでは、プロセッサ時間の約半分を JIT コンパイラが使うからです。`<engine>` を
  書かなければ（`auto`）、Linux では、その出力の JVM でのコンパイルに 10 秒以上かかったあとの
  ビルドからバイナリを使います。そのビルドでプラグインは、自分のバージョンのリリースから
  バイナリ（`rontolisp-linux-amd64` か `rontolisp-linux-arm64`、約 220 MB）を一度だけ
  ダウンロードし、`~/.rontolisp/compiler`（`RONTOLISP_DIST_HOME` を設定すれば
  `~/.rontolisp` の代わりにそのディレクトリ）に保存します。以後のビルドは、オフライン（`-o`）
  でも保存済みのバイナリを使います。`<engine>binary</engine>` と書くと、コンパイルにかかった
  時間にかかわらずダウンロードし、macOS でもバイナリを使います。`embedded` と書くと、どの
  プラットフォームでも JVM でコンパイルします（`-Drontolisp.engine=embedded`）。`<binary>`
  には、リリースのバイナリの代わりに使うバイナリのパスを書きます。ダウンロードしたファイルは、
  その SHA-256 がプラグインの jar に入っている値と一致するときだけ保存し、実行します。
  プラグインを公開するデプロイが、リリースに置くバイナリのダイジェストを jar に書き込むので、
  リリースのサーバーを信用する必要はありません。GitHub に届かないビルドでは、
  `<binaryReleases>` にリポジトリマネージャーのリリースのプロキシを指定できます。
  プロジェクトのデプロイ以外でビルドしたプラグインはダイジェストを持たないので、何も
  ダウンロードしません。プラグインはバイナリにバージョン、コミット、ソースのダイジェストを尋ね（`rontolisp -v`）、プラグインの rontolisp と一致するときだけその
  バイナリでコンパイルします。`SNAPSHOT` のリリースは、別のビルドのバイナリに置き換わって
  いることがあります。一致するバイナリがないとき、出力がネイティブ実行ファイルのとき、
  `metadataRepository` を読むとき、バイナリがコンパイルの成功でも失敗でもない形で終了した
  とき（シグナルによる終了やメモリ不足）は、JVM でコンパイルします。バイナリを入手できない
  ことや実行できないことが理由で、ビルドが失敗することはありません。バイナリのヒープの上限は、
  マシンのメモリの 4 分の 1（2 GiB 以上 8 GiB 以下）です。
- プログラムは、`<mainClass>app.Main</mainClass>` なら
  `rontolisp src/main/java/app/Main.java -o target/app.wasm` がコンパイルするものと同じです。
  メインクラスのファイルと、それが名前を挙げるツリー内のファイルです
  （[複数ファイルのプログラム](../java/index.md#a-program-of-several-files)）。`mainClass` が
  なければ、プログラムは `@WitExport` が付いたクラスで、その world をエクスポートする
  コンポーネント（`<component>true</component>`）になります（[WIT のインタフェースと
  world](../java/wit.md)）。
- 出力は、`outputFile` で別の名前を指定しない限り `target/<finalName>.wasm` です。
  `<native>true</native>` はネイティブ実行ファイル `target/<finalName>` を書き出します。
  これにはネイティブのツールチェーンを持つ rontolisp が必要です
  （[ネイティブ実行ファイルへのコンパイル](native.md)）。
- フロントエンドが読むのはソースで、クラスファイルではありません
  （[サードパーティのライブラリを使う](../java/index.md#using-a-third-party-library)）。
  スコープが `compile`、`provided`、`system` の各依存について、その sources jar を
  プロジェクトのリポジトリから取得し、`<javaSourcePath>` の後に続けてソースパスに加えます。
  sources jar のない依存は警告になり、プログラムがそのクラスを名指しすると、ゴールはその名前と
  位置を示して失敗します: `.../app/Main.java:7:9: cannot find symbol: class Nullable`。
- コンパイラの警告は Maven の `[WARNING]` 行になり、プログラム自身の警告が先です。プログラムの
  クラスが 1 ステップで到達しないライブラリの文は件数にまとめ、完全な一覧は
  `target/rontolisp/<output>.warnings` に書き出します。
- プロジェクトの[リソース](../java/index.md#resources)は `target/classes`
  （`classesDirectory`）のもので、`process-resources` がコピー（フィルタ処理を含む）した
  ものです。クラスパスと同じ順で、`<javaSourcePath>` と依存より先に探します。
  [到達可能性メタデータ](../java/index.md#reflection-from-reachability-metadata)は、
  ここ（`src/main/resources/META-INF/native-image/`）と依存の jar から読みます。GraalVM の
  `native-image` がクラスパスから読むのと同じです。
- ツリーとソースパスのディレクトリのファイル（リソースを含む）の内容がどれも前回のビルドで読んだ
  ものと同じで、前回のビルドより新しい jar がなく、追加も削除もなく、パラメータとソースパスが同じで
  出力が存在するときは、何もコンパイルしません。そうでないとき、またはプラグインの rontolisp が
  変わったときは、プログラム全体をコンパイルします。同じ内容で書き直されたファイルは再コンパイルを
  起こしません。Spring Boot の `process-aot` のようにビルドのたびに動く生成処理があっても、
  2 回目のコンパイルは発生しません。Spring の AOT エンジンは CGLIB の `FastClass` を実行のたびに
  別のメソッド番号の順で書きますが、これも再コンパイルを起こしません。クラスファイルはプログラムが
  読む形、つまり番号をメソッドのシグネチャの順に振り直した形で比べます。
- `component` でビルドした [HTTP](../java/index.md#http) サーバーは、`target/` から
  `wasmtime serve` で動きます。

[`examples/java/`](https://github.com/making/rontolisp/tree/develop/examples/java) のうち
ライブラリを使うアプリケーションは、こうしたプロジェクトです。それぞれ親のない `pom.xml` を
持つので、リポジトリの外へコピーしたディレクトリでもそのままビルドできます。

## テスト

`test` は、`test` フェーズで surefire の後に、プロジェクトのテストを `rontolisp test` で
実行します。JDK で通っても、rontolisp が作るプログラムで通る保証にはならないからです。
`<backends>` が挙げるバックエンドごとに、プロジェクトのディレクトリで別プロセスとして
実行します。

- `interpreter`（既定。事前のコンパイルがないので最も速い）、`jvm`、`wasm`（WASI Preview 1）、
  `component`（WASI 0.3）です。最後の 2 つは `PATH` 上の `wasmtime` が必要です。
  インタプリタは [`--stack=64`](../getting-started/file-interpretation.md#recursion-depth) で
  実行します。
- `-Drontolisp.backends=interpreter,jvm,wasm,component` で 4 つすべてで実行します。
  コンパイルするバックエンドでは、テストの実行の前に、コンパイルの各段階と出力の大きさが
  ログに出ます。
- rontolisp のネイティブバイナリがあれば、JVM の代わりにそのバイナリを使います。使う
  バイナリは `wasm` ゴールと同じく `<engine>`、`<binary>`、`<binaryReleases>` で決まります
  （[Java のプロジェクト](#a-java-project)）。バイナリは、テストのコンパイルと、インタプリタ
  での Java のテストの実行を受け持ちます。JVM で数秒かかる実行は、4 分の 1 から 3 分の 1 の
  時間で終わります。`auto` では、プロジェクトの出力かテストのコンパイル、またはインタプリタ
  での Java のテストの実行に JVM で 10 秒以上かかったあとのビルドで、バイナリをダウンロード
  します。それまではすべて JVM で行います。
- `-Drontolisp.engine=embedded` を指定すると、コンパイルも実行もすべて JVM で行います。数十秒
  以上計算するテストのための指定です。JVM の JIT コンパイラがテストを機械語にするので、
  プロセッサに余裕があれば、所要時間が最大で 6 分の 1 ほど短くなります。
- インタプリタでの実行には、常に JVM を使うものが 2 つあります。1 つは rove のスイートで、
  `java:` からどのクラスでも呼べるようにするためです。もう 1 つは、環境変数が JVM の
  システムプロパティを設定しているとき（`JAVA_TOOL_OPTIONS=-Dhttps.proxyHost=...`）の、`auto`
  での Java のテストです。バイナリはこの設定を読みません。どちらを使っているかはログに出ます
  （`interpreter: ...`、`compiler: ...`）。テストの出力とビルドの結果は、どちらでも同じです。
- 失敗したテストは、バックエンドごとにその名前を示してビルドを失敗させます。`-DskipTests`、
  `-Dmaven.test.skip=true`、`-Drontolisp.skip=true` でゴールを飛ばします。

`src/test/lisp` ツリーを持つプロジェクトは Lisp のプロジェクトで、rove のスイートを実行します。
それ以外は Java のテストを実行します。

### rove のスイート（`src/test/lisp`）

`src/test/lisp` のファイルのうち `deftest` でテストを定義するものごとに、`rontolisp test` を
1 回ずつ実行します（[テスト (rove)](../guides/testing.md)）。システムパスには
`src/main/lisp`、`src/test/lisp`、`<systemPath>` が入るので、どちらのツリーにあるシステムの
`.asd` も見つかります。`<includes>` と `<excludes>` はツリー以下のパスでファイルを選び
（既定ではすべての `.lisp`）、`<dists>` は `ql:quickload` がダウンロードしてよい dist を
指定します。上の [Lisp のプロジェクト](#a-lisp-project)は、このゴールを `compile` と並べて
宣言しています。

### JUnit Jupiter のテスト（`src/test/java`）

`src/test/java` のテストを、プロジェクトのテスト依存の sources jar からコンパイルした
JUnit Jupiter に対して、1 つのプログラムとして実行します（[Java のプログラムを
テストする](../java/testing.md)）。[Java のプロジェクト](#a-java-project)では、スコープ
`test` の `junit-jupiter` の依存を加え、`wasm` と並べて次の execution を書きます。

```xml
<execution>
	<id>rontolisp-test</id>
	<goals>
		<goal>test</goal>
	</goals>
</execution>
```

```console
$ mvn test
...
[INFO] --- rontolisp:{{rontolisp-release}}:test (rontolisp-test) @ shop ---
[INFO] rontolisp test on the interpreter: 2 files of src/test/java
[INFO]   (the default; -Drontolisp.backends=component, wasm or jvm runs them compiled)
[INFO]   files: shop/CartTest.java, shop/PriceTest.java
[INFO]   interpreter: rontolisp {{rontolisp-release}} (...) in a JVM of its own, Java 25.0.5
[INFO] Running shop.CartTest
[INFO] Tests run: 4, Failures: 1, Errors: 0, Skipped: 0 <<< FAILURE! -- in shop.CartTest
...
[ERROR] Failed to execute goal am.ik.rontolisp:rontolisp-maven-plugin:{{rontolisp-release}}:test (rontolisp-test) on project shop: rontolisp test on the interpreter: failed: shop.CartTest.aLineCostsItsPriceTimesItsCount[2]
```

- 対象のファイルは surefire と同じです。`src/test/java` のファイルのうち、パスが
  `<includes>` のどれかに合い、`<excludes>` のどれにも合わないものです。指定がなければ
  surefire の既定値（`**/Test*.java`、`**/*Test.java`、`**/*Tests.java`、
  `**/*TestCase.java`、除外は `**/*$*`）を使います。サブセットがテストを拒否するファイルが
  あると実行が失敗するので、そのファイルは `<excludes>` で外します。
- ソースパスはプロジェクトのものです。テストリソースとリソース（`target/test-classes`、
  `target/classes`）、ソースルート（`src/main/java`）、`<javaSourcePath>`、そして javac が
  テストのコンパイルに使う各依存の sources jar（JUnit Jupiter のものを含む）の順です。
  sources jar のない依存は警告になります。
- `.wasm` は `/tmp` をプリオープンして実行します。`@TempDir` はそこに作られます。
- テストに Spring の TestContext フレームワーク（`spring-test`。`spring-boot-starter-test` に
  含まれます）を使うプロジェクトでは、最初に Spring の AOT エンジンが、テストクラスの求める
  アプリケーションコンテキストを生成します。ネイティブイメージのテストのための処理と同じもので、
  テストのクラスパスを持つ別の JVM で動きます。生成物は `target/rontolisp/test/spring-aot` に
  置かれ、ソースパスではプロジェクトのソースより前に入ります。このための execution は要りません。
  ビルドに `spring-boot-maven-plugin` の `process-test-aot` の execution があれば、代わりにその
  ゴールの生成物を読みます（[Spring Boot のテスト](../java/testing.md#spring-boot-tests)）。

## パラメータ

パラメータはプラグインまたは execution の `<configuration>` で設定します。ユーザー
プロパティを持つものはコマンドラインでも設定できます（`-Drontolisp.optimize=size`）。
コンパイラのフラグは、コマンドラインの名前をキャメルケースにした名前です:
`--warnings-as-errors` は `warningsAsErrors` です。

### `compile` と `testCompile`

| パラメータ | ユーザープロパティ | 既定値 | |
| --- | --- | --- | --- |
| `sourceDirectory`（`compile`） | | `${project.basedir}/src/main/lisp` | Lisp のツリー |
| `outputDirectory`（`compile`） | | `${project.build.outputDirectory}` | クラスの出力先 |
| `testSourceDirectory`（`testCompile`） | | `${project.basedir}/src/test/lisp` | テストの Lisp のツリー |
| `testOutputDirectory`（`testCompile`） | | `${project.build.testOutputDirectory}` | テストのクラスの出力先 |
| `noMain` | `rontolisp.noMain` | `true` | `--no-main`: `rontolisp:jvm-export` を持つファイルだけをコンパイルする |
| `servlet` | `rontolisp.servlet` | `false` | Servlet モード（`-o app.war` のモード）。`war` パッケージングが必要 |
| `outputTimestamp` | `project.build.outputTimestamp` | プロジェクトの値 | コンパイル時に実行する Java プログラムの起動処理が読む時刻（オフセット付きの ISO 8601 の日時、またはエポックからの秒数）。コマンドラインの [`SOURCE_DATE_EPOCH`](wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed) と同じ働きで、設定すると同じソースの 2 回のビルドは同じモジュールになります。未設定なら環境の `SOURCE_DATE_EPOCH`、それもなければマシンの時計 |
| `simd` | `rontolisp.simd` | `false` | [`--simd`](../guides/simd-acceleration.md): Vector API のカーネル |
| `blas` | `rontolisp.blas` | `false` | [`--blas`](../guides/blas-acceleration.md) |
| `gpu` | `rontolisp.gpu` | `false` | [`--gpu`](../guides/gpu-acceleration.md) |
| `parallel` | `rontolisp.parallel` | `false` | [`--parallel`](../guides/simd-acceleration.md#using-more-than-one-core---parallel)。`simd` が必要 |
| `dynamic` | `rontolisp.dynamic` | `false` | [`--dynamic`](dynamic.md) |
| `optimize` | `rontolisp.optimize` | `default` | [`--optimize`](jvm.md#optimize-dead-code-elimination): `default`、`size`、`closed`、`off` |
| `noPrune` | `rontolisp.noPrune` | `false` | `--no-prune`: 到達しないものも含め、定義をすべて残す |
| `warningsAsErrors` | `rontolisp.warningsAsErrors` | `false` | [`--warnings-as-errors`](warnings.md) |
| `systemPath` | | | `--system-path`: ASDF のローダーが探すディレクトリのリスト |
| `dists` | | | `--dist`: `ql:quickload` が読む Quicklisp 形式の dist のリスト |
| `skip` | `rontolisp.skip` | `false` | ゴールを飛ばす |

`simd` でコンパイルしたクラスを実行する JVM は、`--add-modules jdk.incubator.vector` を
付けたときだけベクトルのカーネルを使います。付けなければスカラーの参照実装で動きます。

### `test`

| パラメータ | ユーザープロパティ | 既定値 | |
| --- | --- | --- | --- |
| `backends` | `rontolisp.backends` | `interpreter` | `interpreter`、`jvm`、`wasm`、`component`。リストまたはカンマ区切り |
| `includes` | | Java は surefire のもの、Lisp はすべての `.lisp` | ツリー以下のテストファイルのパスの Ant 形式のパターン |
| `excludes` | | Java は `**/*$*`、Lisp はなし | 外すファイルの Ant 形式のパターン |
| `testSourceDirectory` | | `${project.build.testSourceDirectory}` | Java のテストのツリー |
| `lispTestSourceDirectory` | | `${project.basedir}/src/test/lisp` | Lisp のテストのツリー。これがあれば Lisp のプロジェクト |
| `lispSourceDirectory` | | `${project.basedir}/src/main/lisp` | テストのツリーと一緒にシステムを探す |
| `javaSourcePath` | | | `--java-source-path`: 依存の sources jar より先に探すディレクトリと sources jar |
| `systemPath` | | | `--system-path`: Lisp のテストのシステムを探す追加のディレクトリ |
| `dists` | | | `--dist`: `ql:quickload` がダウンロードしてよい dist |
| `assertjFromSourcePath` | `rontolisp.assertjFromSourcePath` | `false` | `--assertj-from-source-path`: Java のテストの AssertJ を、サブセットの一部で試さずに最初からプロジェクトの依存の sources jar から読む（[Java のプログラムをテストする](../java/testing.md)） |
| `engine` | `rontolisp.engine` | `auto` | テストのコンパイルと、インタプリタでの Java のテストの実行を受け持つもの。値の意味は [`wasm`](#wasm) と同じで、`embedded` ではテストの実行ごとに別の JVM を使う（[テスト](#tests)） |
| `binary` | `rontolisp.binary` | | リリースのバイナリの代わりに使うネイティブバイナリ。`wasm` と同じ |
| `binaryReleases` | `rontolisp.binaryReleases` | プロジェクトのリリース | バイナリのダウンロード元。`wasm` と同じ |
| `optimize` | `rontolisp.testOptimize` | `off` | コンパイルするバックエンドの成果物の [`--optimize`](wasm.md#optimize-tree-shaking)。成果物は 1 回しか実行しないので、既定はコンパイルが最も速い `off`。プログラムと同じ条件でコンパイルするなら `default` か `size` |
| `javaParameters` | `rontolisp.javaParameters` | `maven-compiler-plugin` が `src/test/java` をコンパイルする設定 | [`--java-parameters`](../java/index.md#parameter-names---java-parameters): パラメータの名前を残す。コンパイラプラグインの `<parameters>` が `true` か、`<compilerArgs>` に `-parameters` があれば有効 |
| `skip` | `rontolisp.skip` | `false` | ゴールを飛ばす |
| `skipTests` | `skipTests` | `false` | surefire と同じくゴールを飛ばす |
| `mavenTestSkip` | `maven.test.skip` | `false` | ゴールを飛ばす |

### `wasm`

| パラメータ | ユーザープロパティ | 既定値 | |
| --- | --- | --- | --- |
| `mainClass` | `rontolisp.mainClass` | | プログラムが始まるクラスのバイナリ名。なければ `@WitExport` のクラス |
| `sourceDirectory` | | `${project.build.sourceDirectory}` | プログラムを読むソースツリー |
| `classesDirectory` | | `${project.build.outputDirectory}` | リソース。ソースパスの先頭 |
| `outputFile` | `rontolisp.outputFile` | `${project.build.directory}/${project.build.finalName}.wasm` | 出力。`native` では `.wasm` なし |
| `component` | `rontolisp.component` | `false` | [`--component`](../guides/wasm-component.md): WASI 0.3 コンポーネント |
| `noWasi` | `rontolisp.noWasi` | `false` | [`--no-wasi`](wasm.md#host-boundaries): WASI をインポートしないリアクターモジュール |
| `hostBoundary` | `rontolisp.hostBoundary` | | [`--host-boundary`](wasm.md#host-boundaries): `noWasi` のモジュールの本文の境界 |
| `hostRandom` | `rontolisp.hostRandom` | `false` | `--host-random`: `random_get` をホストのインポートから得る |
| `hostOutput` | `rontolisp.hostOutput` | `false` | `--host-output`: 標準出力と標準エラーをホストのインポートへ |
| `hostFetch` | `rontolisp.hostFetch` | `false` | `--host-fetch`: fetch をホストのインポートで行う |
| `hostSockets` | `rontolisp.hostSockets` | `false` | [`--host-sockets`](../guides/wasm-gc-module.md#sockets-from-the-host---host-sockets): `--no-wasi` のモジュールのソケットをホストのソケットにする |
| `hostTimer` | `rontolisp.hostTimer` | `false` | `--host-timer`: モジュールの待機を JSPI を通じてホストに任せる |
| `wasiLogging` | `rontolisp.wasiLogging` | `false` | [`--wasi-logging`](../java/logging.md#the-hosts-log): Java のプログラムのログレコードをホストの `wasi:logging` へ |
| `reentrant` | `rontolisp.reentrant` | `false` | `--reentrant`: JSPI の呼び出しを重ねる |
| `emitWit` | `rontolisp.emitWit` | `false` | `--emit-wit`: コンポーネントの world を出力の隣に書く |
| `emitJsGlue` | `rontolisp.emitJsGlue` | `false` | `--emit-js-glue`: ホストのグルーを出力の隣に書く |
| `emitWorkerEntry` | `rontolisp.emitWorkerEntry` | `false` | [`--emit-worker-entry`](../guides/wasm-host-boundary.md#generating-the-host-glue---emit-js-glue): Cloudflare Worker の `index.js` をグルーの隣に書く。すでにあれば書かない。`emitJsGlue` を含意する |
| `optimize` | `rontolisp.optimize` | `default` | [`--optimize`](wasm.md#optimize-tree-shaking): `default`、`size`、`closed`、`off` |
| `startupImage` | `rontolisp.startupImage` | `auto` | この実行だけの [`-Drontolisp.startup-image`](wasm.md#the-start-up-run-where-the-program-is-compiled---optimizeclosed)。`closed` の `noWasi` モジュールか `component` が対象。`auto`、`config`、`all`、`off` のいずれか(`true` と `false` は `all` と `off` でもある)。レベルが、起動処理に答える環境変数・引数・ファイル・タイムゾーンを決める。時計に依存するイメージは、2 回目の実行で依存が開始時に読み直す値だけだと確かめられたときに残す(`all` ではどれも残す)。`config` と `all` では、起動処理がモジュールに残されると、ビルドが理由とともに警告する |
| `simd` | `rontolisp.simd` | `false` | [`--simd`](wasm.md#simd-acceleration---simd): v128 のカーネル |
| `reportLocations` | `rontolisp.reportLocations` | | [`--report-locations`](wasm.md#uncaught-condition-locations---report-locations) |
| `native` | `rontolisp.native` | `false` | [`--native`](native.md): ネイティブ実行ファイル |
| `nativeTarget` | `rontolisp.nativeTarget` | ホストのもの | [`--native-target`](native.md#flags)。`native` が必要 |
| `nativeCpu` | `rontolisp.nativeCpu` | `baseline` | [`--native-cpu`](native.md#flags)。`native` が必要 |
| `dynamic` | `rontolisp.dynamic` | `false` | [`--dynamic`](dynamic.md) |
| `noPrune` | `rontolisp.noPrune` | `false` | `--no-prune`: 到達しないものも含め、定義をすべて残す |
| `warningsAsErrors` | `rontolisp.warningsAsErrors` | `false` | [`--warnings-as-errors`](warnings.md) |
| `javaSourcePath` | | | `--java-source-path`: 依存の sources jar より先に探すディレクトリと sources jar |
| `metadataRepository` | `rontolisp.metadataRepository` | | [`--java-metadata-repository`](../java/index.md#reflection-from-reachability-metadata): 依存について読む GraalVM の到達可能性メタデータの共有リポジトリ。`org.graalvm.buildtools:graalvm-reachability-metadata` のバージョン（プロジェクトのリポジトリから取得）か、そのディレクトリか zip |
| `javaParameters` | `rontolisp.javaParameters` | `maven-compiler-plugin` が `src/main/java` をコンパイルする設定 | [`--java-parameters`](../java/index.md#parameter-names---java-parameters): パラメータの名前を残す。コンパイラプラグインの `<parameters>` が `true` か、`<compilerArgs>` に `-parameters` があれば有効（Spring Boot の親 POM の設定） |
| `reflectionReport` | `rontolisp.reflectionReport` | `false` | [`--java-reflection-report`](../java/index.md#reporting-unregistered-reflection---java-reflection-report): メンバーを保持しないクラスへのリフレクションの質問と、`Class.forName` がクラスを見つけられなかった計算された名前を、実行時に標準エラーへそれぞれ一度だけ報告する |
| `concurrent` | `rontolisp.concurrent` | Maven を実行する JVM のヒープの上限が 6 GiB 以上なら有効。2 つともネイティブバイナリでコンパイルする場合は、マシンのメモリが 12 GiB 以上なら有効 | ビルドでこの execution の直後に続く `wasm` の execution を、この execution と同時にコンパイルするかどうか。時間は長いほうのコンパイルの時間、メモリは両方の分になり、出力は変わらない。どちらかの execution で `false` にすると 1 つずつコンパイルする |
| `engine` | `rontolisp.engine` | `auto` | コンパイルを実行するもの。`embedded` は、プラグインが持つ rontolisp を Maven を実行する JVM の中で使う。`binary` は、プラグインと同じバージョン、コミット、ソースの rontolisp ネイティブバイナリを execution ごとに 1 プロセスとして使う。バイナリはそのバージョンのリリースから一度だけダウンロードし、`~/.rontolisp/compiler` に保存する。`auto` は、`binary` パラメータがバイナリを指すときにそれを使い、Linux では保存済みのバイナリを使う。保存済みのバイナリがなければ、その出力の JVM でのコンパイルに 10 秒以上かかったあとのビルドでダウンロードする。ダウンロードしたファイルは、SHA-256 がプラグインの jar に入っている値と一致するときだけ実行する。出力はどれでもバイト単位で同じで、一致するバイナリがなければ JVM でコンパイルする |
| `binary` | `rontolisp.binary` | | リリースのバイナリの代わりに使うネイティブバイナリ。プラグインのバージョン、コミット、ソースに一致するときに使う |
| `binaryReleases` | `rontolisp.binaryReleases` | プロジェクトのリリース | ダウンロードするバイナリが `<version>/rontolisp-<system>-<architecture>` として置かれている URL。リポジトリマネージャーのリリースのプロキシでもよい。どこから取得したファイルも、プラグインのダイジェストと照合する |
| `skip` | `rontolisp.skip` | `false` | ゴールを飛ばす |

### `process-aot`

Spring のアプリケーションのメインクラス（`@Configuration`、`@ComponentScan` の構成クラス）を
`GenericApplicationContext` に登録し、Spring Framework の AOT エンジンが Maven を動かす JDK でそれを
リフレッシュします。Spring Boot がネイティブイメージのために行う `process-aot` と同じく、プロジェクトの
クラスパスの上の別の JVM で実行します。スキャン、条件、bean 定義で決まったことは、Java のソース
（クラス名に `__ApplicationContextInitializer` を付けた名前の `ApplicationContextInitializer` と、
リフレクションを使わない bean 定義）として `target/spring-aot/main/sources` に、実行時ヒントは
到達可能性メタデータとして `target/spring-aot/main/resources` に書き出されます。同じビルドの `wasm`
ゴールは `classesDirectory` の次にこの 2 つを読み、プログラムはネイティブイメージの中と同じくそこから
起動します（[Spring の AOT エンジンによるコンポーネントスキャン](../java/spring-mvc.md#component-scanning-through-springs-aot-engine)）。
ソースは `target/classes` にもコンパイルされ、JDK は `-Dspring.aot.enabled=true` のときにそれを使います。
エンジンが書き出すクラスファイル（プロキシされる `@Configuration` の CGLIB のサブクラスと、そのメソッド
プロキシが引くクラス）もそこにコピーされ、`wasm` ゴールはソースが宣言しないクラスをクラスファイルから
読みます（[サードパーティのライブラリを使う](../java/index.md#using-a-third-party-library)）。
エンジンが前と同じ内容で書いたファイルは時刻が変わらないため、何も変えないビルドは何も再コンパイルしません。
エンジンは `FastClass` のメソッドにリフレクションが列挙する順で番号を振り、その順は実行ごとに変わります。
ゴールは番号をメソッドのシグネチャの順に振り直して書くので、同じソースからは同じクラスファイル、同じ jar、
同じモジュールができます。

Spring Boot のアプリケーションでは、代わりに Spring Boot 自身のゴール（`spring-boot-maven-plugin` の
`process-aot`）を実行します。このゴールは `SpringApplication` を通してエンジンを起動するので、
自動構成も評価されます。プロジェクトの `spring-boot-maven-plugin` にこのゴールの実行があれば、`wasm`
ゴールはそれが生成したソース（そのゴールの `generatedSources`、`target/spring-aot/main/sources`）を読みます。
メタデータは、そのゴールがコピーする先の `classesDirectory` から読みます
（[Spring Boot のアプリケーション](../java/spring-mvc.md#a-spring-boot-application)）。

| パラメータ | ユーザープロパティ | 既定値 | |
| --- | --- | --- | --- |
| `mainClass` | `rontolisp.mainClass` | | メインクラスのバイナリ名。コンテキストの構成クラスで、`wasm` ゴールのもの |
| `generatedSources` | | `${project.build.directory}/spring-aot/main/sources` | 生成した Java のソース |
| `generatedResources` | | `${project.build.directory}/spring-aot/main/resources` | 生成した到達可能性メタデータ |
| `generatedClasses` | | `${project.build.directory}/spring-aot/main/classes` | 生成したクラスファイル。`classesDirectory` にコピーする |
| `classesDirectory` | | `${project.build.outputDirectory}` | 生成したソースのコンパイル先 |
| `skip` | `rontolisp.skip` | `false` | ゴールを飛ばす |
