import java.util.ArrayList;
import java.util.List;

/**
 * The page where there is no host to be one -- under a JDK, on the interpreter and on
 * the JVM: the provider {@code META-INF/services/Page} names, which notes each call,
 * and a {@code main} that makes the calls {@code host.mjs} makes and checks the same
 * transcript. A WASM module holds nothing of it.
 */
public class JdkPage implements Page {

    private static final List<List<String>> SEEN = new ArrayList<>();

    @Override
    public void jsLog(String message) {
        SEEN.add(List.of("log", message));
    }

    @Override
    public void jsSetText(String elementId, String text) {
        SEEN.add(List.of("set_text", elementId, text));
    }

    @Override
    public void jsAppendText(String elementId, String text) {
        SEEN.add(List.of("append_text", elementId, text));
    }

    @Override
    public void jsSetBadgeColor(String elementId, String color) {
        SEEN.add(List.of("set_badge_color", elementId, color));
    }

    public static void main(String[] args) {
        DomReactor.initApp();
        int sum = DomReactor.addNumbers(1234, 5678);
        int fib20 = DomReactor.runComputation(20);
        for (int code = 1; code <= 3; code++) {
            DomReactor.appendLogMessage(code);
        }
        List<List<String>> expected = List.of(
                List.of("log", "Reactor core initialized and is ready to serve."),
                List.of("set_text", "status-panel", "Running (module live)"),
                List.of("set_badge_color", "status-panel", "#2f7f4f"),
                List.of("set_text", "main-output",
                        "The compiled reactor module is online and idle.\n"
                                + "Press a button to trigger native computation."),
                List.of("log", "Entering run-computation inside this module..."),
                List.of("append_text", "event-logbox",
                        "\n[event] Button A pressed: linear memory layout validated ok."),
                List.of("append_text", "event-logbox",
                        "\n[event] Button B pressed: slice buffer manipulation has completed fine."),
                List.of("append_text", "event-logbox",
                        "\n[event] Heartbeat tick received from the web page."));
        System.out.println(sum == 6912 && fib20 == 6765 && SEEN.equals(expected)
                ? "OK " + SEEN.size() + " host calls"
                : "FAIL " + sum + " " + fib20 + " " + SEEN);
    }
}
