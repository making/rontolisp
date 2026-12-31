# Build & Install

## Download a prebuilt binary (recommended)

Prebuilt native-image binaries are published with each
[release](https://github.com/making/rontolisp/releases/latest), whose version is its
date (`YYYYMMDD`). They start instantly and need no JVM installed. The Linux binaries are
built with profile-guided optimization, recorded by compiling
`examples/java/rest-controller`'s Worker: they compile about 15% faster than a binary
built without a profile, and are about 45 MB smaller. The macOS binary is built without a
profile. Pick the asset for your platform, make it executable, and put it on your `PATH`
as `rontolisp`.

macOS (Apple Silicon):

```bash
wget https://github.com/making/rontolisp/releases/latest/download/rontolisp-darwin-arm64
chmod +x rontolisp-darwin-arm64
sudo mv rontolisp-darwin-arm64 /usr/local/bin/rontolisp
```

Linux (x86-64):

```bash
wget https://github.com/making/rontolisp/releases/latest/download/rontolisp-linux-amd64
chmod +x rontolisp-linux-amd64
sudo mv rontolisp-linux-amd64 /usr/local/bin/rontolisp
```

Linux (ARM64):

```bash
wget https://github.com/making/rontolisp/releases/latest/download/rontolisp-linux-arm64
chmod +x rontolisp-linux-arm64
sudo mv rontolisp-linux-arm64 /usr/local/bin/rontolisp
```

Verify the install:

```bash
rontolisp --version
```

The commands above download the latest release. This documentation describes the `develop`
branch, which may have what the release does not have yet: the prerelease
[`0.1.0-SNAPSHOT`](https://github.com/making/rontolisp/releases/tag/0.1.0-SNAPSHOT) has
the same files built from `develop`.

A prebuilt binary needs nothing else installed. To run `.wasm` output you also
need a wasm-GC capable runtime such as [wasmtime](https://wasmtime.dev/) 50+
(optional).

The rest of the documentation uses the `rontolisp` command. If you build from
source instead (below), substitute `java -jar target/rontolisp-0.1.0-SNAPSHOT-exec.jar`
for `rontolisp`.

## Download the executable JAR

Each release also has the self-contained executable JAR, `rontolisp-exec.jar`. It needs a
Java 25+ runtime but works on any platform, and it is the artifact to *interpret* the
JVM-only [`java:` interop package](../guides/java-interop.md) with — the native binaries
hold only a part of the JDK's classes and members for reflection, so interpreting a `java:`
form may fail there (both artifacts can still compile a `java:` program to a `.class` that
runs under `java`).

```bash
wget https://github.com/making/rontolisp/releases/latest/download/rontolisp-exec.jar
java -jar rontolisp-exec.jar --version
```

## Build from source

Requires **Java 25+**.

```bash
./mvnw clean package
```

This produces `target/rontolisp-0.1.0-SNAPSHOT-exec.jar`, an executable JAR with
all dependencies included. Run it with `java -jar target/rontolisp-0.1.0-SNAPSHOT-exec.jar`.

### Native Image (GraalVM)

Build a native executable yourself using GraalVM:

```bash
./mvnw -Pnative clean package
```

This produces `target/rontolisp`, a standalone native binary with instant startup.
On Linux its heap is collected by G1, elsewhere by the serial collector; either lets the
heap grow to 80% of the machine's memory, a compile's only
[for what it holds](command-line.md#the-native-binarys-heap). `'-P!native-g1'` builds the
serial one on Linux too.

**Requirements:**
- Oracle GraalVM 25+ (with `native-image` tool)
- For [`--native`](../compiling/native.md): Rust 1.97+ (`cargo` on `PATH` or in
  `~/.cargo/bin`), and on Linux the Rust target `<arch>-unknown-linux-musl`, which
  the build adds through `rustup` when it is missing. The build compiles the
  precompiler into the binary; without `cargo` it warns and the binary answers
  `--native is not available`. `-Drontolisp.native.build=true` does the same for
  the JAR build above. A precompiler built earlier is rebuilt by any build once a
  file it is built from (`rontolisp-native/`) has changed; without `cargo`, the
  build warns that it is out of date.

**Usage:**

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
