// dom_reactor -- the Java edition: the four host DOM imports are the methods of
// a @WitImport interface (Page), the four exports the page calls the public
// static methods of this class. The literals are dom_reactor.lisp's, byte for
// byte.
//
// Run:
//   lib=rontolisp-java-wit/src/main/java
//   cd size-report/programs/dom_reactor
//   rontolisp DomReactor.java -o dom.wasm --no-wasi --optimize=size \
//     --java-source-path ../../../$lib
//   node host.mjs dom.wasm
//
// Under a JDK the page is JdkPage, which makes host.mjs's calls and checks:
//   javac -d classes -cp ../../../$lib *.java
//   java -cp classes:. JdkPage

import java.util.ServiceLoader;

public class DomReactor {

    private static final Page PAGE = ServiceLoader.load(Page.class).findFirst().orElseThrow();

    private static int fib(int n) {
        return n <= 1 ? n : fib(n - 1) + fib(n - 2);
    }

    public static void initApp() {
        PAGE.jsLog("Reactor core initialized and is ready to serve.");
        PAGE.jsSetText("status-panel", "Running (module live)");
        PAGE.jsSetBadgeColor("status-panel", "#2f7f4f");
        PAGE.jsSetText("main-output", """
                The compiled reactor module is online and idle.
                Press a button to trigger native computation.""");
    }

    public static int addNumbers(int a, int b) {
        return a + b;
    }

    public static int runComputation(int n) {
        PAGE.jsLog("Entering run-computation inside this module...");
        return fib(n);
    }

    public static void appendLogMessage(int code) {
        switch (code) {
            case 1 -> PAGE.jsAppendText("event-logbox",
                    "\n[event] Button A pressed: linear memory layout validated ok.");
            case 2 -> PAGE.jsAppendText("event-logbox",
                    "\n[event] Button B pressed: slice buffer manipulation has completed fine.");
            default -> PAGE.jsAppendText("event-logbox",
                    "\n[event] Heartbeat tick received from the web page.");
        }
    }
}
