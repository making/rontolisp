import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;

public class PollutedFunction {
    interface Op { int run(int a); }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static <T> List<T> polluted(Object... values) {
        List raw = new ArrayList();
        for (Object o : values) raw.add(o);
        return raw;
    }

    static void attempt(String what, Runnable r) {
        try {
            r.run();
            System.out.println(what + " ok");
        } catch (ClassCastException e) {
            System.out.println(what + " ClassCastException");
        } catch (RuntimeException e) {
            System.out.println(what + " " + e.getClass().getName());
        }
    }

    public static void main(String[] args) {
        attempt("string as function", () -> { List<Function<String, String>> l = polluted("x"); System.out.println(l.get(0).apply("a")); });
        attempt("integer as function", () -> { List<Function<String, String>> l = polluted(7); System.out.println(l.get(0).apply("a")); });
        attempt("list as function", () -> { List<Function<String, String>> l = polluted(List.of("a")); System.out.println(l.get(0).apply("a")); });
        attempt("string as supplier", () -> { List<Supplier<String>> l = polluted("x"); System.out.println(l.get(0).get()); });
        attempt("string as own interface", () -> { List<Op> l = polluted("x"); System.out.println(l.get(0).run(1)); });
        attempt("boolean as function", () -> { List<Function<String, String>> l = polluted(true); System.out.println(l.get(0).apply("a")); });
        attempt("false as function", () -> { List<Function<String, String>> l = polluted(false); System.out.println(l.get(0).apply("a")); });
        attempt("null as function", () -> { List<Function<String, String>> l = polluted((Object) null); System.out.println(l.get(0).apply("a")); });
        attempt("supplier as function", () -> { Supplier<String> s = () -> "s"; List<Function<String, String>> l = polluted(s); System.out.println(l.get(0).apply("a")); });
        attempt("bifunction as function", () -> { BiFunction<String, String, String> s = (a, b) -> a + b; List<Function<String, String>> l = polluted(s); System.out.println(l.get(0).apply("a")); });
        attempt("function as function", () -> { Function<String, String> s = a -> a + "!"; List<Function<String, String>> l = polluted(s); System.out.println(l.get(0).apply("a")); });
    }
}
