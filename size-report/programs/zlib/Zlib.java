// zlib -- the Java edition: a gzip stream on the standard input, its data on the
// standard output, through an 8,192-byte buffer.
//
// Run:
//   rontolisp size-report/programs/zlib/Zlib.java -o zlib.wasm --optimize=size
//   wasmtime run zlib.wasm <data.gz >data
//   java size-report/programs/zlib/Zlib.java <data.gz >data    # the same octets from a JDK

void main() throws IOException {
    new GZIPInputStream(System.in, 8192).transferTo(System.out);
}
