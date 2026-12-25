import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

public class Pollute {
    interface Shape { int area(); }
    record Square(int side) implements Shape { public int area() { return side * side; } }
    record Named(String name) { }

    static void attempt(String what, Runnable r) {
        try {
            r.run();
            System.out.println(what + " ok");
        } catch (ClassCastException e) {
            System.out.println(what + " CCE " + e.getMessage());
        } catch (RuntimeException e) {
            System.out.println(what + " " + e);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static <T> List<T> polluted(Object... values) {
        List raw = new ArrayList();
        for (Object o : values) raw.add(o);
        return raw;
    }

    public static void main(String[] args) {
        attempt("int", () -> { List<Integer> l = polluted("x"); int v = l.get(0) + 1; System.out.println(v); });
        attempt("length", () -> { List<String> l = polluted(1); System.out.println(l.get(0).length()); });
        attempt("concat", () -> { List<String> l = polluted(1); String s = l.get(0); System.out.println(s); });
        attempt("method", () -> { List<Shape> l = polluted("x"); System.out.println(l.get(0).area()); });
        attempt("record", () -> { List<Square> l = polluted(new Named("n")); System.out.println(l.get(0).side()); });
        attempt("double", () -> { List<Double> l = polluted("x"); double d = l.get(0); System.out.println(d); });
        attempt("compare", () -> { List<Integer> l = polluted("b", 1); l.sort(null); System.out.println(l); });
        attempt("function", () -> { List<Function<String, String>> l = polluted("x"); System.out.println(l.get(0).apply("a")); });
        attempt("array", () -> { Object[] a = new String[1]; a[0] = 1; System.out.println(a[0]); });
        attempt("cast", () -> { Object o = "x"; Integer i = (Integer) o; System.out.println(i); });
        attempt("div", () -> { int z = args.length; System.out.println(1 / z); });
        attempt("idx", () -> { int[] z = new int[2]; System.out.println(z[2 + args.length]); });
        attempt("npe", () -> { String s = args.length == 0 ? null : "x"; System.out.println(s.length()); });
        attempt("fnull", () -> { Function<String, String> f = args.length == 0 ? null : x -> x; System.out.println(f.apply("a")); });
    }
}
