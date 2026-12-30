// hello_world -- the Java edition: one line to stdout.
//
// Run:
//   rontolisp size-report/programs/hello_world/HelloWorld.java -o hello.wasm --optimize=size
//   wasmtime run hello.wasm
//   java size-report/programs/hello_world/HelloWorld.java    # the same line from a JDK

void main() {
    IO.println("Hello, World!");
}
