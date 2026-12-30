// hello_world -- the Java edition for --no-gc, which compiles a class of public
// static methods, a reactor called by name, and no main.
//
// Run:
//   rontolisp size-report/programs/hello_world/HelloWorldNogc.java \
//     -o hello-nogc.wasm --no-gc --optimize=size
//   wasmtime run --invoke sayHello hello-nogc.wasm

public class HelloWorldNogc {

    public static void sayHello() {
        System.out.println("Hello, World!");
    }
}
