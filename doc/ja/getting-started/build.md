# ビルドとインストール

## ビルド済みバイナリのダウンロード（推奨）

ビルド済みの native-image バイナリは
[リリース](https://github.com/making/rontolisp/releases/latest)ごとに公開しています。
リリースのバージョンはその日付（`YYYYMMDD`）です。バイナリは即座に起動でき、JVM の
インストールも不要です。Linux 向けのバイナリは `examples/java/rest-controller` の Worker を
コンパイルしたときのプロファイルによる最適化（PGO）付きでビルドされており、プロファイルなしの
バイナリよりコンパイルが約 15% 速く、サイズは約 45 MB 小さくなっています。macOS 向けの
バイナリはプロファイルなしでビルドされています。お使いのプラットフォーム向けのアセットを選び、
実行権限を付与して、`rontolisp` という名前で `PATH` に配置してください。

macOS（Apple Silicon）:

```bash
wget https://github.com/making/rontolisp/releases/latest/download/rontolisp-darwin-arm64
chmod +x rontolisp-darwin-arm64
sudo mv rontolisp-darwin-arm64 /usr/local/bin/rontolisp
```

Linux（x86-64）:

```bash
wget https://github.com/making/rontolisp/releases/latest/download/rontolisp-linux-amd64
chmod +x rontolisp-linux-amd64
sudo mv rontolisp-linux-amd64 /usr/local/bin/rontolisp
```

Linux（ARM64）:

```bash
wget https://github.com/making/rontolisp/releases/latest/download/rontolisp-linux-arm64
chmod +x rontolisp-linux-arm64
sudo mv rontolisp-linux-arm64 /usr/local/bin/rontolisp
```

インストールを確認します。

```bash
rontolisp --version
```

上のコマンドは最新のリリースをダウンロードします。このドキュメントは `develop` ブランチの
内容を説明しているため、最新のリリースにまだない機能を含むことがあります。`develop` から
ビルドした同じ名前のファイルは、プレリリース
[`0.1.0-SNAPSHOT`](https://github.com/making/rontolisp/releases/tag/0.1.0-SNAPSHOT)
にあります。

ビルド済みバイナリは他に何もインストールする必要はありません。`.wasm` 出力を実行するには、
[wasmtime](https://wasmtime.dev/) 50 以降のような wasm-GC 対応ランタイムが追加で必要です
（オプション）。

このドキュメントの残りの部分では `rontolisp` コマンドを使用します。代わりにソースから
ビルドする場合（以下参照）は、`rontolisp` を
`java -jar target/rontolisp-0.1.0-SNAPSHOT-exec.jar` に置き換えてください。

## 実行可能 JAR のダウンロード

どのリリースにも、すべての依存関係を含む実行可能 JAR（`rontolisp-exec.jar`）があります。
Java 25 以降のランタイムが必要ですが、どのプラットフォームでも動作します。JVM 専用の
[`java:` 連携パッケージ](../guides/java-interop.md)を*インタプリタ実行*するときは、この JAR を
使ってください。ネイティブバイナリがリフレクションで扱えるのは JDK の一部のクラスとメンバー
だけなので、`java:` フォームのインタプリタ実行は失敗することがあります (どちらの成果物でも
`java:` プログラムを `.class` にコンパイルして `java` で実行することは可能です)。

```bash
wget https://github.com/making/rontolisp/releases/latest/download/rontolisp-exec.jar
java -jar rontolisp-exec.jar --version
```

## ソースからのビルド

**Java 25 以降**が必要です。

```bash
./mvnw clean package
```

これにより、すべての依存関係を含む実行可能 JAR である
`target/rontolisp-0.1.0-SNAPSHOT-exec.jar` が生成されます。
`java -jar target/rontolisp-0.1.0-SNAPSHOT-exec.jar` で実行します。

### ネイティブイメージ（GraalVM）

GraalVM を使ってネイティブ実行ファイルを自分でビルドします。

```bash
./mvnw -Pnative clean package
```

これにより、即座に起動するスタンドアロンのネイティブバイナリ `target/rontolisp` が生成されます。
そのヒープを回収するのは Linux では G1、それ以外ではシリアルコレクタで、どちらもヒープは
マシンのメモリの 80% まで伸びます。コンパイルのヒープは
[保持するデータに必要なだけ](command-line.md#the-native-binarys-heap)伸びます。Linux でも
シリアルのものを作るには `'-P!native-g1'` を付けます。

**要件:**
- Oracle GraalVM 25 以降（`native-image` ツールを含む）
- [`--native`](../compiling/native.md) には Rust 1.97 以降(`PATH` 上か `~/.cargo/bin` の
  `cargo`)と、Linux では Rust のターゲット `<arch>-unknown-linux-musl`(なければビルドが
  `rustup` で追加します)。ビルドがプリコンパイラをバイナリに組み込みます。
  `cargo` がなければ警告が出て、バイナリは `--native is not available` と答えます。
  上の JAR のビルドでは `-Drontolisp.native.build=true` で同じことをします。
  一度ビルドしたプリコンパイラは、その元になるファイル(`rontolisp-native/`)が変わると
  どのビルドでも作り直されます。`cargo` がなければ、古いままだという警告が出ます。

**使い方:**

```bash
# REPL
rontolisp

# File interpretation
rontolisp program.lisp

# Compile to JVM bytecode
rontolisp hello.lisp -o Hello.class

# Compile to WASM
rontolisp hello.lisp -o hello.wasm
```
