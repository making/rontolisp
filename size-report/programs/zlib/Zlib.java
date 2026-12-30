// zlib -- the Java edition: gunzip standard input to standard output with
// java.util.zip.GZIPInputStream, the same program as zlib.lisp and the C and Zig
// versions.
//
// Run:
//   rontolisp size-report/programs/zlib/Zlib.java -o zlib-java.wasm --optimize=size
//   wasmtime run zlib-java.wasm <input.gz >output
//   java size-report/programs/zlib/Zlib.java <input.gz >output    # the same octets

import java.util.zip.GZIPInputStream;

void main() throws Exception {
    new GZIPInputStream(System.in, 8192).transferTo(System.out);
}
